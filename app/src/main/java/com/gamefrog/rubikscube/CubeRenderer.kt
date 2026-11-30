package com.gamefrog.rubikscube

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * OpenGL ES 2.0 renderer for the cube (VoxelCraft style: one small shader,
 * android.opengl.Matrix, FloatBuffers; no third-party 3D library).
 *
 * The cube contains size^3 cubies, each a black body cube (size 0.98, so the 0.02
 * gap reads as a thin black line between cubies) with opaque, rounded
 * black sticker borders and coloured sticker insets on its outward faces
 * only. Cubie bodies and sticker outlines use rounded edges for a physical,
 * manufactured-cube appearance.
 * Sticker colours come from [stickersFor] on a CubeState, so the picture
 * can never disagree with the engine about which sticker is where.
 *
 * Animation: GameViewModel commits a move instantly and locks input for
 * ~180 ms. This renderer keeps the *displayed* state one step behind:
 * when a new state arrives with a non-null lastMove it animates the 9
 * cubies of that layer rotating 90 degrees around the face axis over
 * 180 ms, and only at the end does the displayed state become the new
 * state. A scramble/reset arrives with lastMove == null and snaps
 * instantly (no per-move animation). The picture therefore never
 * desyncs from the engine.
 */
class CubeRenderer : GLSurfaceView.Renderer {

    // ---- camera (written by the touch view on the UI thread, read here) ----
    @Volatile var yawDeg: Float = 35f
    @Volatile var pitchDeg: Float = 25f
    @Volatile var distance: Float = 10f

    fun addOrbit(dxDeg: Float, dyDeg: Float) {
        yawDeg += dxDeg
        pitchDeg = (pitchDeg + dyDeg).coerceIn(-80f, 80f)
    }

    fun setCameraDistance(d: Float) {
        distance = d.coerceIn(6f, 16f)
    }

    // ---- state from Compose (UI thread writes, GL thread reads) ----
    private val lock = Any()
    private var displayedState: CubeState = CubeState.solved()
    private var pendingState: CubeState? = null
    private var pendingMove: Move? = null
    @Volatile var cubeSize: Int = 3

    // Animation in progress, or null.
    private var animMove: Move? = null
    private var animTo: CubeState? = null
    private var animStartNanos: Long = 0L

    /** Latest inverse view-projection matrix + viewport, for ray picking. */
    @Volatile var viewWidth: Int = 1
    @Volatile var viewHeight: Int = 1
    private val invViewProj = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    fun getInvViewProj(out: FloatArray) {
        synchronized(invViewProj) { System.arraycopy(invViewProj, 0, out, 0, 16) }
    }

    /** Called from Compose whenever the game state changes. Idempotent: a timer tick that does not change the cube is ignored. */
    fun setState(state: CubeState, lastMove: Move?) {
        synchronized(lock) {
            val sizeChanged = cubeSize != state.size
            cubeSize = state.size
            if (sizeChanged) {
                distance = when {
                    state.size >= 6 -> 14f
                    state.size == 5 -> 12f
                    else -> 10f
                }
            }
            if (state == displayedState && animMove == null) return
            pendingState = state
            pendingMove = lastMove
        }
    }

    // ---- GL objects ----
    private var program = 0
    private var aPos = 0
    private var aUV = 0
    private var uMVP = 0
    private var uColor = 0
    private var uShade = 0
    private var uTexture = 0
    private var uTextured = 0
    private var uBorder = 0
    private var stickerTexture = 0
    private lateinit var cubeVerts: FloatBuffer
    private lateinit var cubeIdx: ShortBuffer
    private var cubeIndexCount = 0
    private lateinit var stickerBorderVerts: FloatBuffer
    private lateinit var stickerBorderUVs: FloatBuffer
    private lateinit var stickerBorderIdx: ShortBuffer
    private var stickerBorderIndexCount = 0
    private lateinit var stickerVerts: FloatBuffer
    private lateinit var stickerUVs: FloatBuffer
    private lateinit var stickerIdx: ShortBuffer

    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val viewProj = FloatArray(16)
    private val model = FloatArray(16)
    private val mvp = FloatArray(16)
    private val rot = FloatArray(16)
    private val tmp = FloatArray(16)
    private val tmpVec = FloatArray(4)

    companion object {
        const val ANIM_MS = 180L
        private const val HALF = 0.49f   // body cube half-size (0.98 cube, 0.02 gap)
        private const val STICKER_BORDER_HALF = 0.445f
        private const val STICKER_HALF = 0.395f
        private const val STICKER_OUT = 0.52f   // keep stickers clear of the body depth buffer
        private const val STICKER_BORDER_RAISED = 0.515f
        private const val BORDER_CORNER_SEGMENTS = 6
        private const val CUBIE_CORNER_ROUNDING = 4.5f
        private const val MESH_SEGMENTS = 4

        private const val VERT =
            "attribute vec3 aPos;\n" +
            "attribute vec2 aUV;\n" +
            "uniform mat4 uMVP;\n" +
            "uniform vec3 uColor;\n" +
            "uniform float uShade;\n" +
            "varying vec3 vColor;\n" +
            "varying vec2 vUV;\n" +
            "void main(){\n" +
            "  vColor = uColor * uShade;\n" +
            "  vUV = aUV;\n" +
            "  gl_Position = uMVP * vec4(aPos, 1.0);\n" +
            "}\n"
        private const val FRAG =
            "precision mediump float;\n" +
            "varying vec3 vColor;\n" +
            "varying vec2 vUV;\n" +
            "uniform sampler2D uTexture;\n" +
            "uniform float uTextured;\n" +
            "uniform float uBorder;\n" +
            "void main(){\n" +
            "  vec3 surface = mix(vec3(1.0), texture2D(uTexture, vUV).rgb, uTextured);\n" +
            "  float edge = min(min(vUV.x, 1.0 - vUV.x), min(vUV.y, 1.0 - vUV.y));\n" +
            "  float rim = mix(0.84, 1.0, smoothstep(0.0, 0.035, edge));\n" +
            "  vec2 stickerPoint = abs(vUV * 2.0 - 1.0);\n" +
            "  vec2 stickerCorner = max(stickerPoint - vec2(0.82), 0.0);\n" +
            "  if (uTextured > 0.5 && length(stickerCorner) > 0.18) discard;\n" +
            "  float borderEdge = max(abs(vUV.x - 0.5), abs(vUV.y - 0.5));\n" +
            "  float outerBevel = 1.0 - smoothstep(0.47, 0.50, borderEdge);\n" +
            "  float innerBevel = 1.0 - smoothstep(0.004, 0.024, abs(borderEdge - 0.444));\n" +
            "  float bevel = max(outerBevel, innerBevel);\n" +
            "  vec3 borderColor = mix(vec3(0.018), vec3(0.07), bevel * 0.3);\n" +
            "  vec3 color = mix(vColor * surface * mix(1.0, rim, uTextured), borderColor, uBorder);\n" +
            "  gl_FragColor = vec4(color, 1.0);\n" +
            "}\n"

        // Rotation that maps a sticker quad's local +Z onto a face normal.
        fun faceOrientation(face: Face, out: FloatArray) {
            when (face) {
                Face.F -> Matrix.setIdentityM(out, 0)
                Face.B -> Matrix.setRotateM(out, 0, 180f, 0f, 1f, 0f)
                Face.R -> Matrix.setRotateM(out, 0, 90f, 0f, 1f, 0f)
                Face.L -> Matrix.setRotateM(out, 0, -90f, 0f, 1f, 0f)
                Face.U -> Matrix.setRotateM(out, 0, -90f, 1f, 0f, 0f)
                Face.D -> Matrix.setRotateM(out, 0, 90f, 1f, 0f, 0f)
            }
        }
    }

    private fun compileShader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val status = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) throw RuntimeException("shader compile failed: " + GLES20.glGetShaderInfoLog(s))
        return s
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.07f, 0.08f, 0.11f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDisable(GLES20.GL_CULL_FACE)

        val vs = compileShader(GLES20.GL_VERTEX_SHADER, VERT)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAG)
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) throw RuntimeException("program link failed: " + GLES20.glGetProgramInfoLog(program))
        aPos = GLES20.glGetAttribLocation(program, "aPos")
        aUV = GLES20.glGetAttribLocation(program, "aUV")
        uMVP = GLES20.glGetUniformLocation(program, "uMVP")
        uColor = GLES20.glGetUniformLocation(program, "uColor")
        uShade = GLES20.glGetUniformLocation(program, "uShade")
        uTexture = GLES20.glGetUniformLocation(program, "uTexture")
        uTextured = GLES20.glGetUniformLocation(program, "uTextured")
        uBorder = GLES20.glGetUniformLocation(program, "uBorder")
        stickerTexture = createStickerTexture()

        // Shared edge vertices keep the superellipsoid watertight; edge bunching
        // concentrates the low-resolution mesh where its rounded profile bends.
        val (verts, idx) = RoundedCubieMesh.create(HALF, CUBIE_CORNER_ROUNDING, MESH_SEGMENTS)
        cubeVerts = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(verts); position(0) }
        cubeIdx = ByteBuffer.allocateDirect(idx.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply { put(idx); position(0) }
        cubeIndexCount = idx.size

        // Sticker inset in the local XY plane, facing +Z.
        val s = STICKER_HALF
        val o = STICKER_OUT
        val sverts = floatArrayOf(-s, -s, o, s, -s, o, s, s, o, -s, s, o)
        val (borderVertices, borderUvs, borderIndices) = createStickerBorderMesh()
        val uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        val sidx = shortArrayOf(0, 1, 2, 0, 2, 3)
        stickerBorderVerts = ByteBuffer.allocateDirect(borderVertices.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(borderVertices); position(0) }
        stickerBorderUVs = ByteBuffer.allocateDirect(borderUvs.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(borderUvs); position(0) }
        stickerBorderIdx = ByteBuffer.allocateDirect(borderIndices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply { put(borderIndices); position(0) }
        stickerBorderIndexCount = borderIndices.size
        stickerVerts = ByteBuffer.allocateDirect(sverts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(sverts); position(0) }
        stickerUVs = ByteBuffer.allocateDirect(uvs.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(uvs); position(0) }
        stickerIdx = ByteBuffer.allocateDirect(sidx.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply { put(sidx); position(0) }
    }

    private fun createStickerBorderMesh(): Triple<FloatArray, FloatArray, ShortArray> {
        val profile = arrayOf(
            floatArrayOf(STICKER_BORDER_HALF, 0.075f, 0.49f),
            floatArrayOf(0.425f, 0.07f, STICKER_BORDER_RAISED),
            floatArrayOf(0.405f, 0.055f, STICKER_BORDER_RAISED),
            floatArrayOf(STICKER_HALF, 0.05f, 0.505f)
        )
        val vertices = ArrayList<Float>()
        val uvs = ArrayList<Float>()
        val indices = ArrayList<Short>()
        val pointsPerRing = 4 * (BORDER_CORNER_SEGMENTS + 1)

        for ((half, radius, depth) in profile) {
            for (corner in 0..3) {
                val (signX, signY, startAngle) = when (corner) {
                    0 -> Triple(1f, -1f, -90f)
                    1 -> Triple(1f, 1f, 0f)
                    2 -> Triple(-1f, 1f, 90f)
                    else -> Triple(-1f, -1f, 180f)
                }
                val centerX = signX * (half - radius)
                val centerY = signY * (half - radius)
                for (segment in 0..BORDER_CORNER_SEGMENTS) {
                    val angle = Math.toRadians(
                        (startAngle + 90f * segment / BORDER_CORNER_SEGMENTS).toDouble()
                    )
                    val x = centerX + radius * kotlin.math.cos(angle).toFloat()
                    val y = centerY + radius * kotlin.math.sin(angle).toFloat()
                    vertices += x
                    vertices += y
                    vertices += depth
                    uvs += (x / STICKER_BORDER_HALF + 1f) / 2f
                    uvs += (y / STICKER_BORDER_HALF + 1f) / 2f
                }
            }
        }

        for (ring in 0 until profile.lastIndex) {
            for (point in 0 until pointsPerRing) {
                val next = (point + 1) % pointsPerRing
                val a = (ring * pointsPerRing + point).toShort()
                val b = (ring * pointsPerRing + next).toShort()
                val c = ((ring + 1) * pointsPerRing + next).toShort()
                val d = ((ring + 1) * pointsPerRing + point).toShort()
                indices += a
                indices += b
                indices += c
                indices += a
                indices += c
                indices += d
            }
        }

        return Triple(vertices.toFloatArray(), uvs.toFloatArray(), indices.toShortArray())
    }

    private fun createStickerTexture(): Int {
        val texture = IntArray(1)
        GLES20.glGenTextures(1, texture, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        val side = 64
        val pixels = ByteBuffer.allocateDirect(side * side * 3)
        for (y in 0 until side) for (x in 0 until side) {
            val satin = 0.975f + 0.018f * (0.5f + 0.5f * kotlin.math.sin((x + y * 0.35f) * 0.22f))
            val grain = ((x * 17 + y * 31 + x * y * 7) % 11) * 0.0007f
            val value = ((satin + grain).coerceIn(0f, 1f) * 255f).toInt().toByte()
            pixels.put(value).put(value).put(value)
        }
        pixels.position(0)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGB, side, side, 0,
            GLES20.GL_RGB, GLES20.GL_UNSIGNED_BYTE, pixels
        )
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        return texture[0]
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        viewWidth = width
        viewHeight = height
        Matrix.perspectiveM(proj, 0, 45f, width.toFloat() / height.toFloat(), 0.1f, 100f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()

        // Consume a pending state change: animate a move, snap a scramble/reset.
        synchronized(lock) {
            val pending = pendingState
            if (pending != null && pending != displayedState && animMove == null) {
                val move = pendingMove
                if (move != null) {
                    animMove = move
                    animTo = pending
                    animStartNanos = now
                } else {
                    displayedState = pending
                }
                pendingState = null
                pendingMove = null
            }
        }
        // Finish a running animation.
        var animProgress = 0f
        val move = animMove
        if (move != null) {
            val elapsedMs = (now - animStartNanos) / 1_000_000L
            if (elapsedMs >= ANIM_MS) {
                displayedState = animTo ?: displayedState
                animMove = null
                animTo = null
                animProgress = 1f
            } else {
                animProgress = elapsedMs.toFloat() / ANIM_MS
            }
        }

        // Camera: orbit around the origin.
        val yaw = Math.toRadians(yawDeg.toDouble()).toFloat()
        val pitch = Math.toRadians(pitchDeg.toDouble()).toFloat()
        val d = distance
        val ex = d * kotlin.math.sin(yaw) * kotlin.math.cos(pitch)
        val ey = d * kotlin.math.sin(pitch)
        val ez = d * kotlin.math.cos(yaw) * kotlin.math.cos(pitch)
        Matrix.setLookAtM(view, 0, ex, ey, ez, 0f, 0f, 0f, 0f, 1f, 0f)
        Matrix.multiplyMM(viewProj, 0, proj, 0, view, 0)
        val inv = FloatArray(16)
        if (Matrix.invertM(inv, 0, viewProj, 0)) {
            synchronized(invViewProj) { System.arraycopy(inv, 0, invViewProj, 0, 16) }
        }

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glUseProgram(program)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glUniform1i(uTexture, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, stickerTexture)

        // Stickers of the displayed state, grouped by cubie.
        val byCubie = stickersFor(displayedState).groupBy { it.cubie }
        val size = displayedState.size
        val animLayer = if (move != null) layerCubies(move, size).toSet() else emptySet()
        // Rotate the selected outer or middle layer around its face axis.
        var hasAnimRot = false
        if (move != null && animProgress < 1f) {
            val n = move.face.normal()
            val angle = animProgress * if (move.prime) 90f else -90f
            Matrix.setRotateM(rot, 0, angle, n.x.toFloat(), n.y.toFloat(), n.z.toFloat())
            hasAnimRot = true
        }

        val faceRot = FloatArray(16)
        val edge = size - 1
        for (x in -edge..edge step 2) for (y in -edge..edge step 2) for (z in -edge..edge step 2) {
            val cubie = Vec3i(x, y, z)
            val inLayer = cubie in animLayer
            // Model matrix: translate(rotated centre) * rot, or just translate.
            if (inLayer && hasAnimRot) {
                tmpVec[0] = x.toFloat(); tmpVec[1] = y.toFloat(); tmpVec[2] = z.toFloat(); tmpVec[3] = 1f
                val rotated = FloatArray(4)
                Matrix.multiplyMV(rotated, 0, rot, 0, tmpVec, 0)
                Matrix.setIdentityM(model, 0)
                Matrix.translateM(model, 0, rotated[0] / 2f, rotated[1] / 2f, rotated[2] / 2f)
                Matrix.multiplyMM(tmp, 0, model, 0, rot, 0)
                System.arraycopy(tmp, 0, model, 0, 16)
            } else {
                Matrix.setIdentityM(model, 0)
                Matrix.translateM(model, 0, x / 2f, y / 2f, z / 2f)
            }
            Matrix.multiplyMM(mvp, 0, viewProj, 0, model, 0)
            GLES20.glUniformMatrix4fv(uMVP, 1, false, mvp, 0)
            // Black body.
            GLES20.glUniform3f(uColor, 0.05f, 0.05f, 0.05f)
            GLES20.glUniform1f(uShade, 1f)
            GLES20.glUniform1f(uTextured, 0f)
            GLES20.glUniform1f(uBorder, 0f)
            GLES20.glDisableVertexAttribArray(aUV)
            GLES20.glVertexAttrib2f(aUV, 0f, 0f)
            cubeVerts.position(0)
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, cubeVerts)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, cubeIndexCount, GLES20.GL_UNSIGNED_SHORT, cubeIdx)

            // Stickers on this cubie's outward faces.
            val stickers = byCubie[cubie] ?: continue
            for (sticker in stickers) {
                faceOrientation(sticker.face, faceRot)
                // Sticker model = cubie model * face orientation.
                Matrix.multiplyMM(tmp, 0, model, 0, faceRot, 0)
                Matrix.multiplyMM(mvp, 0, viewProj, 0, tmp, 0)
                GLES20.glUniformMatrix4fv(uMVP, 1, false, mvp, 0)

                // Raised, rounded black frame beneath every coloured sticker.
                GLES20.glUniform3f(uColor, 0.025f, 0.025f, 0.025f)
                GLES20.glUniform1f(uShade, 1f)
                GLES20.glUniform1f(uTextured, 0f)
                GLES20.glUniform1f(uBorder, 1f)
                stickerBorderVerts.position(0)
                GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, stickerBorderVerts)
                GLES20.glEnableVertexAttribArray(aUV)
                stickerBorderUVs.position(0)
                GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, 0, stickerBorderUVs)
                GLES20.glDrawElements(
                    GLES20.GL_TRIANGLES,
                    stickerBorderIndexCount,
                    GLES20.GL_UNSIGNED_SHORT,
                    stickerBorderIdx
                )

                // Coloured sticker sits inside the black rounded border.
                val rgb = sticker.color.rgb()
                GLES20.glUniform3f(uColor, rgb[0], rgb[1], rgb[2])
                GLES20.glUniform1f(uShade, sticker.face.shade())
                GLES20.glUniform1f(uTextured, 1f)
                GLES20.glUniform1f(uBorder, 0f)
                stickerVerts.position(0)
                GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, stickerVerts)
                GLES20.glEnableVertexAttribArray(aUV)
                stickerUVs.position(0)
                GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, 0, stickerUVs)
                GLES20.glDrawElements(GLES20.GL_TRIANGLES, 6, GLES20.GL_UNSIGNED_SHORT, stickerIdx)
            }
        }
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aUV)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }
}
