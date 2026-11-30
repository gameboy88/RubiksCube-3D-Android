package com.gamefrog.rubikscube

import android.content.Context
import android.opengl.GLSurfaceView
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * GLSurfaceView hosting the 3D cube, plus all touch input.
 *
 * Touch rules (so orbit and turn never fight):
 *  1. Finger down on the BACKGROUND (the touch ray hits no cubie):
 *     one-finger drag orbits the whole cube — yaw += dx * 0.5 degrees,
 *     pitch += dy * 0.5 degrees, pitch clamped to -80..+80.
 *  2. Finger down ON a cubie: drag turns that layer (swipe-to-turn).
 *     Once the finger has moved ~24 px, the drag is projected onto the
 *     picked face's plane (intersect the finger-down ray and the current
 *     ray with that plane), and [deriveMove] turns the dominant in-plane
 *     direction into exactly ONE Move for that row/column. The gesture
 *     then locks until finger-up, so one swipe is one move.
 *     The turn buttons provide matching outer- and middle-slice moves.
 *     playable even if picking is ever off.
 *  3. Two-finger pinch zooms the camera (distance 6..16). Starting a
 *     second finger cancels any orbit/swipe in progress.
 *
 * Picking is a raycast: the touch point is unprojected with the
 * renderer's inverse view-projection matrix, and the ray is tested
 * against the cubie AABBs (centre +- 0.49). The nearest hit wins.
 */
class CubeGLView(context: Context, private val viewModel: GameViewModel) : GLSurfaceView(context) {

    val renderer = CubeRenderer()

    private enum class Mode { NONE, ORBIT, SWIPE, PINCH }
    private companion object {
        const val SWIPE_START_DISTANCE_PX = 24f
    }

    private var mode = Mode.NONE
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var downCubie: Vec3i? = null
    private var downNormal: Vec3i? = null
    private var downRayOrigin = Vec3f(0f, 0f, 0f)
    private var downRayDir = Vec3f(0f, 0f, -1f)
    private var swipeCommitted = false
    private var pinchStartDist = 0f
    private var pinchStartCamDist = 0f

    init {
        setEGLContextClientVersion(2)
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    // ---- ray picking ----

    private data class Pick(val cubie: Vec3i, val normal: Vec3i, val t: Float)

    /** Ray (origin + direction) through screen point (x, y). */
    private fun rayFor(x: Float, y: Float): Pair<Vec3f, Vec3f> {
        val inv = FloatArray(16)
        renderer.getInvViewProj(inv)
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val ndcX = (x / w) * 2f - 1f
        val ndcY = 1f - (y / h) * 2f
        fun unproject(ndcZ: Float): Vec3f {
            val v = floatArrayOf(ndcX, ndcY, ndcZ, 1f)
            val out = FloatArray(4)
            for (r in 0 until 4) {
                out[r] = inv[r] * v[0] + inv[4 + r] * v[1] + inv[8 + r] * v[2] + inv[12 + r] * v[3]
            }
            val iw = 1f / out[3]
            return Vec3f(out[0] * iw, out[1] * iw, out[2] * iw)
        }
        val near = unproject(-1f)
        val far = unproject(1f)
        return near to (far - near).normalized()
    }

    /** Nearest cubie the ray hits, with the face normal it entered through, or null. */
    private fun pick(origin: Vec3f, dir: Vec3f): Pick? {
        var best: Pick? = null
        val half = 0.49f
        val size = renderer.cubeSize
        val edge = size - 1
        for (cx in -edge..edge step 2) for (cy in -edge..edge step 2) for (cz in -edge..edge step 2) {
            val centreX = cx / 2f
            val centreY = cy / 2f
            val centreZ = cz / 2f
            val min = Vec3f(centreX - half, centreY - half, centreZ - half)
            val max = Vec3f(centreX + half, centreY + half, centreZ + half)
            // Slab test, tracking which axis gave tMin (the entry face).
            var tMin = 0f
            var tMax = Float.MAX_VALUE
            var axis = 0 // 0=x, 1=y, 2=z
            var ok = true
            val o = floatArrayOf(origin.x, origin.y, origin.z)
            val d = floatArrayOf(dir.x, dir.y, dir.z)
            val mn = floatArrayOf(min.x, min.y, min.z)
            val mx = floatArrayOf(max.x, max.y, max.z)
            for (i in 0..2) {
                if (abs(d[i]) < 1e-6f) {
                    if (o[i] < mn[i] || o[i] > mx[i]) { ok = false; break }
                } else {
                    var t1 = (mn[i] - o[i]) / d[i]
                    var t2 = (mx[i] - o[i]) / d[i]
                    if (t1 > t2) { val t = t1; t1 = t2; t2 = t }
                    if (t1 > tMin) { tMin = t1; axis = i }
                    if (t2 < tMax) tMax = t2
                    if (tMin > tMax) { ok = false; break }
                }
            }
            if (!ok || tMax < 0f) continue
            val t = if (tMin > 0f) tMin else 0f
            if (best == null || t < best.t) {
                val normal = when (axis) {
                    0 -> Vec3i(if (d[0] > 0) -1 else 1, 0, 0)
                    1 -> Vec3i(0, if (d[1] > 0) -1 else 1, 0)
                    else -> Vec3i(0, 0, if (d[2] > 0) -1 else 1)
                }
                best = Pick(Vec3i(cx, cy, cz), normal, t)
            }
        }
        return best
    }

    /** Intersection of [ray] with the plane through [point] with normal [normal], or null. */
    private fun rayPlane(origin: Vec3f, dir: Vec3f, point: Vec3f, normal: Vec3i): Vec3f? {
        val n = Vec3f(normal.x.toFloat(), normal.y.toFloat(), normal.z.toFloat())
        val denom = dir.dot(n)
        if (abs(denom) < 1e-6f) return null
        val t = (point - origin).dot(n) / denom
        if (t < 0f) return null
        return origin + dir * t
    }

    private fun pointerDistance(e: MotionEvent): Float {
        if (e.pointerCount < 2) return 0f
        val dx = e.getX(0) - e.getX(1)
        val dy = e.getY(0) - e.getY(1)
        return sqrt(dx * dx + dy * dy)
    }

    // ---- touch ----

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = e.x; downY = e.y
                lastX = e.x; lastY = e.y
                swipeCommitted = false
                val (origin, dir) = rayFor(e.x, e.y)
                downRayOrigin = origin; downRayDir = dir
                val hit = pick(origin, dir)
                if (hit != null) {
                    mode = Mode.SWIPE
                    downCubie = hit.cubie
                    downNormal = hit.normal
                } else {
                    mode = Mode.ORBIT
                    downCubie = null
                    downNormal = null
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (e.pointerCount == 2) {
                    mode = Mode.PINCH
                    pinchStartDist = pointerDistance(e)
                    pinchStartCamDist = renderer.distance
                }
            }
            MotionEvent.ACTION_MOVE -> {
                when (mode) {
                    Mode.ORBIT -> {
                        val dx = e.x - lastX
                        val dy = e.y - lastY
                        renderer.addOrbit(-dx * 0.5f, dy * 0.5f)
                        lastX = e.x; lastY = e.y
                    }
                    Mode.SWIPE -> {
                        if (!swipeCommitted) {
                            val movedPx = sqrt((e.x - downX) * (e.x - downX) + (e.y - downY) * (e.y - downY))
                            if (movedPx >= SWIPE_START_DISTANCE_PX) {
                                val cubie = downCubie
                                val normal = downNormal
                                if (cubie != null && normal != null) {
                                    val centre = Vec3f(
                                        cubie.x / 2f,
                                        cubie.y / 2f,
                                        cubie.z / 2f
                                    )
                                    val p0 = rayPlane(downRayOrigin, downRayDir, centre, normal)
                                    val (origin, dir) = rayFor(e.x, e.y)
                                    val p1 = rayPlane(origin, dir, centre, normal)
                                    if (p0 != null && p1 != null) {
                                        val move = deriveMove(cubie, normal, p1 - p0, renderer.cubeSize)
                                        if (move != null) {
                                            swipeCommitted = true
                                            viewModel.onMove(move)
                                        }
                                        // deriveMove == null (too small): keep waiting for a clearer
                                        // drag instead of turning the wrong layer.
                                    }
                                }
                            }
                        }
                        lastX = e.x; lastY = e.y
                    }
                    Mode.PINCH -> {
                        val dist = pointerDistance(e)
                        if (pinchStartDist > 0f && dist > 0f) {
                            renderer.setCameraDistance(pinchStartCamDist * pinchStartDist / dist)
                        }
                    }
                    Mode.NONE -> Unit
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (mode == Mode.PINCH) {
                    // Back to one finger: resume as an orbit from here so the
                    // remaining finger does not suddenly start a swipe.
                    mode = Mode.ORBIT
                    lastX = e.x; lastY = e.y
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                mode = Mode.NONE
                downCubie = null
                downNormal = null
                swipeCommitted = false
            }
        }
        return true
    }
}
