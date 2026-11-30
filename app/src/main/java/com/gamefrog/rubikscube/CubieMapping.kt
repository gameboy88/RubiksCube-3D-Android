package com.gamefrog.rubikscube

/**
 * Pure-Kotlin cubie mapping between each cube's stickers and its 3D cubies.
 * No Android imports, so this file is unit-testable with plain JUnit.
 *
 * Coordinate system (right-handed):
 *   x: +R (right), -L    y: +U (up), -D    z: +F (front, towards viewer), -B
 * Coordinates are doubled so even-sized cubes rotate around the origin with
 * integer arithmetic: an n-cube uses coordinates -(n-1)..(n-1) in steps of 2.
 * The renderer converts these coordinates to world units (cubies are spaced 1.0 apart).
 *
 * How a face's stickers map to cubies — "as seen looking directly at
 * that face from outside", which is exactly how CubeState stores them
 * (row-major, row 0 at the top of that view):
 *
 * For an n×n face, x/y/z coordinates range from -(n-1) to n-1 in steps of
 * 2. The following 3×3 examples describe row/column orientation:
 *
 *   U (y=+2, looking down, back edge at the top of the view):
 *       row 0 = back (z=-2), row 2 = front (z=+2); col 0 = left (x=-2)
 *   D (y=-2, looking up from below, front edge at the top of the view):
 *       row 0 = front (z=+2), row 2 = back (z=-2); col 0 = left is -x
 *       (camera looking +Y with up +Z has right +X, so the left of the
 *       view is -x) — this is the orientation CubeState's cycles use:
 *       the L move sends the F left column to D indices 0,3,6, i.e.
 *       to cubies (-2,-2,+2), (-2,-2,0), (-2,-2,-2).
 *   F (z=+2, looking from the front): row 0 = top (y=+2), col 0 = left (x=-2)
 *   B (z=-2, looking from the back): row 0 = top (y=+2), col 0 = left is +x
 *       (viewer's right is -x, so the left of the view is +x)
 *   R (x=+2, looking from the right): row 0 = top (y=+2), col 0 = left is +z
 *       (viewer's right is -z, so the left of the view is the front, +z)
 *   L (x=-2, looking from the left): row 0 = top (y=+2), col 0 = left is -z
 *       (viewer's right is +z, so the left of the view is the back, -z)
 *
 * A clockwise move, as seen from outside its face, is a -90 degree
 * rotation around the face's outward normal (right-hand rule: +90 around
 * an axis looks counter-clockwise from the tip of that axis). A prime
 * move is +90 around the same normal. This is the convention
 * CubeState.apply() already uses, so rotating cubies this way must
 * reproduce CubeState exactly — the tests in CubeMappingTest check that.
 */

data class Vec3i(val x: Int, val y: Int, val z: Int) {
    operator fun plus(o: Vec3i) = Vec3i(x + o.x, y + o.y, z + o.z)
    operator fun times(s: Int) = Vec3i(x * s, y * s, z * s)
    fun dot(o: Vec3i): Int = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec3i): Vec3i = Vec3i(
        y * o.z - z * o.y,
        z * o.x - x * o.z,
        x * o.y - y * o.x
    )
}

data class Vec3f(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3f) = Vec3f(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3f) = Vec3f(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3f(x * s, y * s, z * s)
    fun dot(o: Vec3f): Float = x * o.x + y * o.y + z * o.z
    fun dot(o: Vec3i): Float = x * o.x + y * o.y + z * o.z
    fun length(): Float = kotlin.math.sqrt(dot(this))
    fun normalized(): Vec3f {
        val l = length()
        return if (l > 0f) this * (1f / l) else this
    }
}

/** One coloured sticker on one cubie. */
data class CubieSticker(
    val cubie: Vec3i,
    val normal: Vec3i,
    val face: Face,
    val index: Int,
    val color: CubeColor
)

/** Outward normal of a face. */
fun Face.normal(): Vec3i = when (this) {
    Face.U -> Vec3i(0, 1, 0)
    Face.D -> Vec3i(0, -1, 0)
    Face.F -> Vec3i(0, 0, 1)
    Face.B -> Vec3i(0, 0, -1)
    Face.R -> Vec3i(1, 0, 0)
    Face.L -> Vec3i(-1, 0, 0)
}

fun faceFromNormal(n: Vec3i): Face = when (n) {
    Vec3i(0, 1, 0) -> Face.U
    Vec3i(0, -1, 0) -> Face.D
    Vec3i(0, 0, 1) -> Face.F
    Vec3i(0, 0, -1) -> Face.B
    Vec3i(1, 0, 0) -> Face.R
    Vec3i(-1, 0, 0) -> Face.L
    else -> throw IllegalArgumentException("not a face normal: $n")
}

/**
 * Cubie position + outward normal of sticker [index] on [face].
 * See the header comment for the orientation of every face.
 */
fun faceIndexToCubie(face: Face, index: Int, size: Int = 3): Pair<Vec3i, Vec3i> {
    require(size in 2..10)
    val row = index / size
    val col = index % size
    require(index in 0 until size * size)
    val edge = size - 1
    val normal = face.normal()
    val cubie = when (face) {
        Face.U -> Vec3i(2 * col - edge, edge, 2 * row - edge)
        Face.D -> Vec3i(2 * col - edge, -edge, edge - 2 * row)
        Face.F -> Vec3i(2 * col - edge, edge - 2 * row, edge)
        Face.B -> Vec3i(edge - 2 * col, edge - 2 * row, -edge)
        Face.R -> Vec3i(edge, edge - 2 * row, edge - 2 * col)
        Face.L -> Vec3i(-edge, edge - 2 * row, 2 * col - edge)
    }
    return cubie to normal
}

/** Inverse of [faceIndexToCubie]: (face, index) of a sticker on [cubie] whose outward normal is [normal], or null. */
fun cubieNormalToSticker(cubie: Vec3i, normal: Vec3i, size: Int = 3): Pair<Face, Int>? {
    require(size in 2..10)
    val edge = size - 1
    if (cubie.dot(normal) != edge) return null
    val face = faceFromNormal(normal)
    val index = when (face) {
        Face.U -> ((cubie.z + edge) / 2) * size + (cubie.x + edge) / 2
        Face.D -> ((edge - cubie.z) / 2) * size + (cubie.x + edge) / 2
        Face.F -> ((edge - cubie.y) / 2) * size + (cubie.x + edge) / 2
        Face.B -> ((edge - cubie.y) / 2) * size + (edge - cubie.x) / 2
        Face.R -> ((edge - cubie.y) / 2) * size + (edge - cubie.z) / 2
        Face.L -> ((edge - cubie.y) / 2) * size + (cubie.z + edge) / 2
    }
    if (index !in 0 until size * size) return null
    return face to index
}

/** Every sticker of [state], as a cubie + outward normal + colour. */
fun stickersFor(state: CubeState): List<CubieSticker> {
    val out = ArrayList<CubieSticker>(state.size * state.size * 6)
    for (face in Face.entries) {
        for (index in 0 until state.size * state.size) {
            val (cubie, normal) = faceIndexToCubie(face, index, state.size)
            out += CubieSticker(cubie, normal, face, index, state.color(face, index))
        }
    }
    return out
}

/** Rotate [v] by +90 degrees (right-hand rule) around a unit axis. */
fun rotate90Positive(v: Vec3i, axis: Vec3i): Vec3i = when (axis) {
    Vec3i(1, 0, 0) -> Vec3i(v.x, -v.z, v.y)   // +90 around +X: y -> z, z -> -y
    Vec3i(-1, 0, 0) -> Vec3i(v.x, v.z, -v.y)  // +90 around -X == -90 around +X
    Vec3i(0, 1, 0) -> Vec3i(v.z, v.y, -v.x)   // +90 around +Y: z -> x, x -> -z
    Vec3i(0, -1, 0) -> Vec3i(-v.z, v.y, v.x)
    Vec3i(0, 0, 1) -> Vec3i(-v.y, v.x, v.z)   // +90 around +Z: x -> y, y -> -x
    Vec3i(0, 0, -1) -> Vec3i(v.y, -v.x, v.z)
    else -> throw IllegalArgumentException("not a unit axis: $axis")
}

/**
 * Rotate a cubie position / sticker normal by [move].
 * Clockwise (non-prime) is -90 around the face normal; prime is +90.
 */
fun rotateByMove(v: Vec3i, move: Move): Vec3i {
    val axis = move.face.normal()
    return if (move.prime) rotate90Positive(v, axis) else rotate90Positive(v, axis * -1)
}

/** The cubies in the layer or layers selected by [move]. */
fun layerCubies(move: Move, size: Int = 3): List<Vec3i> {
    val edge = size - 1
    val out = ArrayList<Vec3i>(size * size)
    for (x in -edge..edge step 2) for (y in -edge..edge step 2) for (z in -edge..edge step 2) {
        val c = Vec3i(x, y, z)
        if (isCubieInLayer(c, move, size)) out += c
    }
    return out
}

fun isCubieInLayer(cubie: Vec3i, move: Move, size: Int): Boolean {
    val coordinate = cubie.dot(move.face.normal())
    if (move.isOuter) return coordinate == size - 1
    if (move.legacyInner) {
        val target = if (size == 4) 1 else 2
        return coordinate == target * if (move.layer >= 0) 1 else -1
    }
    return when (move.layer) {
        0 -> size % 2 == 1 && coordinate == 0
        else -> coordinate == move.layer
    }
}

/**
 * Derive the Move for a swipe that starts on the cubie [pickedCubie] on
 * the face with outward normal [pickedNormal], dragging by [dragWorld]
 * (a world-space vector on that face's plane, from intersecting the
 * touch ray with the face plane at finger-down and at the current point).
 *
 * General rule, no face is special-cased: the drag direction d and the
 * face normal n give the rotation axis a = n x d (the layer turns around
 * a). The picked cubie's coordinate on a selects its outer, inner, or
 * central slice. The rotation is +90 around a, converted to the
 * appropriate outer-face or M/E/S move notation.
 * Returns null when the drag is too small. For diagonal drags, the dominant
 * in-plane component wins; a central slice selects an M/E/S move.
 */
fun deriveMove(pickedCubie: Vec3i, pickedNormal: Vec3i, dragWorld: Vec3f, size: Int = 3): Move? {
    // The two in-plane cube axes.
    val axes = listOf(Vec3i(1, 0, 0), Vec3i(0, 1, 0), Vec3i(0, 0, 1))
        .filter { it.dot(pickedNormal) == 0 }
    if (axes.size != 2) return null
    val d0 = dragWorld.dot(axes[0])
    val d1 = dragWorld.dot(axes[1])
    val a0 = kotlin.math.abs(d0)
    val a1 = kotlin.math.abs(d1)
    val largest = maxOf(a0, a1)
    if (largest < 0.25f) return null            // not far enough yet
    val (axis, comp) = if (a0 >= a1) axes[0] to d0 else axes[1] to d1
    val dragDir = axis * if (comp >= 0f) 1 else -1
    val rotationAxis = pickedNormal.cross(dragDir)
    val layerCoord = pickedCubie.dot(rotationAxis)
    if (size % 2 == 1 && layerCoord == 0) return Move.middleForRotationAxis(rotationAxis)
    val edge = size - 1
    if (kotlin.math.abs(layerCoord) != edge) {
        return Move.innerForRotationAxis(rotationAxis, layerCoord, size)
    }
    val faceNormal = rotationAxis * if (layerCoord > 0) 1 else -1
    val face = faceFromNormal(faceNormal)
    // Rotation is +90 around rotationAxis. Prime == +90 around the face
    // normal, which is the case exactly when faceNormal == rotationAxis.
    val prime = faceNormal == rotationAxis
    return Move.of(face, prime)
}

/** RGB floats (0..1) for a sticker colour — same hues as the old 2D view. */
fun CubeColor.rgb(): FloatArray = when (this) {
    CubeColor.WHITE -> floatArrayOf(0.96f, 0.96f, 0.96f)   // #F5F5F5
    CubeColor.YELLOW -> floatArrayOf(1.0f, 0.84f, 0.0f)    // #FFD500
    CubeColor.GREEN -> floatArrayOf(0.0f, 0.61f, 0.28f)    // #009B48
    CubeColor.BLUE -> floatArrayOf(0.0f, 0.27f, 0.68f)     // #0046AD
    CubeColor.RED -> floatArrayOf(0.72f, 0.07f, 0.20f)     // #B71234
    CubeColor.ORANGE -> floatArrayOf(1.0f, 0.35f, 0.0f)    // #FF5800
}

/** Per-face shading so the 3D shape reads: top brightest, bottom darkest. */
fun Face.shade(): Float = when (this) {
    Face.U -> 1.00f
    Face.F -> 0.85f
    Face.R -> 0.75f
    Face.L -> 0.65f
    Face.B -> 0.60f
    Face.D -> 0.55f
}
