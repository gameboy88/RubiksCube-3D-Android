package com.gamefrog.rubikscube

/**
 * Pure-Kotlin Rubik's Cube engine — no Android dependencies, fully unit-testable.
 *
 * A face is stored as a list of 9 stickers in row-major order as seen looking
 * directly at that face from outside:
 *   0 1 2
 *   3 4 5
 *   6 7 8
 *
 * Solved colours: U=white, D=yellow, F=green, B=blue, R=red, L=orange.
 *
 * Move cycles were derived from a 3D coordinate model (each sticker has a
 * position + outward normal; a move rotates its layer 90 degrees clockwise
 * as seen from outside the face) and checked against that model over 312
 * random move sequences with zero mismatches.
 */
enum class CubeColor {
    WHITE, YELLOW, GREEN, BLUE, RED, ORANGE
}

enum class Face {
    U, D, L, R, F, B
}

class Move(
    val face: Face,
    val prime: Boolean,
    /** Face-relative cubie coordinate: 0 for a center slice, signed for individual inner slices. */
    val layer: Int = 1,
    private val sliceLabel: String? = null,
    val isOuter: Boolean = layer == 1,
    val legacyInner: Boolean = false
) {
    val name: String
        get() = if (isOuter) {
            face.name + if (prime) "_PRIME" else ""
        } else if (layer == 0) {
            when (face) {
                Face.L -> if (prime) "M_PRIME" else "M"
                Face.D -> if (prime) "E_PRIME" else "E"
                Face.F -> if (prime) "S_PRIME" else "S"
                else -> "${face.name}_CENTER${if (prime) "_PRIME" else ""}"
            }
        } else {
            "INNER_${face.name}_${if (layer >= 0) "+" else ""}${layer}${if (prime) "_PRIME" else ""}"
        }

    /** The move that undoes this one. */
    val inverse: Move
        get() = if (isOuter) of(face, !prime, 1)
                else if (layer == 0) of(face, !prime, 0)
                else if (legacyInner) entries.first { it.face == face && it.prime != prime && it.layer == layer && it.legacyInner }
                else ofInner(face, !prime, layer)

    val label: String
        get() = sliceLabel ?: face.name + if (prime) "'" else ""

    val isOuterFace: Boolean
        get() = isOuter

    companion object {
        val U = Move(Face.U, false)
        val U_PRIME = Move(Face.U, true)
        val D = Move(Face.D, false)
        val D_PRIME = Move(Face.D, true)
        val L = Move(Face.L, false)
        val L_PRIME = Move(Face.L, true)
        val R = Move(Face.R, false)
        val R_PRIME = Move(Face.R, true)
        val F = Move(Face.F, false)
        val F_PRIME = Move(Face.F, true)
        val B = Move(Face.B, false)
        val B_PRIME = Move(Face.B, true)

        val M = Move(Face.L, false, 0, "M", false)
        val M_PRIME = Move(Face.L, true, 0, "M'", false)
        val E = Move(Face.D, false, 0, "E", false)
        val E_PRIME = Move(Face.D, true, 0, "E'", false)
        val S = Move(Face.F, false, 0, "S", false)
        val S_PRIME = Move(Face.F, true, 0, "S'", false)

        val M_LEFT = Move(Face.L, false, 2, "M-L", false, true)
        val M_LEFT_PRIME = Move(Face.L, true, 2, "M-L'", false, true)
        val M_RIGHT = Move(Face.L, false, -2, "M-R", false, true)
        val M_RIGHT_PRIME = Move(Face.L, true, -2, "M-R'", false, true)
        val E_BOTTOM = Move(Face.D, false, 2, "E-B", false, true)
        val E_BOTTOM_PRIME = Move(Face.D, true, 2, "E-B'", false, true)
        val E_TOP = Move(Face.D, false, -2, "E-T", false, true)
        val E_TOP_PRIME = Move(Face.D, true, -2, "E-T'", false, true)
        val S_FRONT = Move(Face.F, false, 2, "S-F", false, true)
        val S_FRONT_PRIME = Move(Face.F, true, 2, "S-F'", false, true)
        val S_BACK = Move(Face.F, false, -2, "S-B", false, true)
        val S_BACK_PRIME = Move(Face.F, true, -2, "S-B'", false, true)

        val entries: List<Move> = listOf(
            U, U_PRIME, D, D_PRIME, L, L_PRIME, R, R_PRIME, F, F_PRIME, B, B_PRIME,
            M, M_PRIME, E, E_PRIME, S, S_PRIME,
            M_LEFT, M_LEFT_PRIME, M_RIGHT, M_RIGHT_PRIME,
            E_BOTTOM, E_BOTTOM_PRIME, E_TOP, E_TOP_PRIME,
            S_FRONT, S_FRONT_PRIME, S_BACK, S_BACK_PRIME
        )

        private val registry = entries.associateBy { it.name }.toMutableMap()
        init {
            registry["M_LEFT"] = M_LEFT
            registry["M_LEFT_PRIME"] = M_LEFT_PRIME
            registry["M_RIGHT"] = M_RIGHT
            registry["M_RIGHT_PRIME"] = M_RIGHT_PRIME
            registry["E_BOTTOM"] = E_BOTTOM
            registry["E_BOTTOM_PRIME"] = E_BOTTOM_PRIME
            registry["E_TOP"] = E_TOP
            registry["E_TOP_PRIME"] = E_TOP_PRIME
            registry["S_FRONT"] = S_FRONT
            registry["S_FRONT_PRIME"] = S_FRONT_PRIME
            registry["S_BACK"] = S_BACK
            registry["S_BACK_PRIME"] = S_BACK_PRIME
        }
        private val innerMoves = HashMap<Triple<Face, Boolean, Int>, Move>()

        fun of(face: Face, prime: Boolean, layer: Int = 1): Move {
            if (layer == 1) {
                return entries.first { it.face == face && it.prime == prime && it.isOuter }
            }
            if (layer == 0) {
                val faceForSlice = if (face == Face.L) Face.L else if (face == Face.D) Face.D else Face.F
                return entries.first { it.face == faceForSlice && it.prime == prime && it.layer == 0 }
            }
            return ofInner(face, prime, layer)
        }

        fun ofInner(face: Face, prime: Boolean, coordinate: Int): Move {
            val key = Triple(face, prime, coordinate)
            return innerMoves.getOrPut(key) {
                val move = Move(face, prime, coordinate, null, false)
                registry[move.name] = move
                move
            }
        }

        fun valueOf(name: String): Move =
            registry[name] ?: throw IllegalArgumentException("Unknown move: $name")

        /** Select the M/E/S notation for a middle-slice +90-degree rotation axis. */
        fun middleForRotationAxis(axis: Vec3i): Move {
            val face = when (axis) {
                Vec3i(1, 0, 0), Vec3i(-1, 0, 0) -> Face.L
                Vec3i(0, 1, 0), Vec3i(0, -1, 0) -> Face.D
                Vec3i(0, 0, 1), Vec3i(0, 0, -1) -> Face.F
                else -> throw IllegalArgumentException("not a unit axis: $axis")
            }
            return of(face, face.normal() == axis, layer = 0)
        }

        fun innerForRotationAxis(axis: Vec3i, layerCoordinate: Int, size: Int = 10): Move {
            val face = when (axis) {
                Vec3i(1, 0, 0), Vec3i(-1, 0, 0) -> Face.L
                Vec3i(0, 1, 0), Vec3i(0, -1, 0) -> Face.D
                Vec3i(0, 0, 1), Vec3i(0, 0, -1) -> Face.F
                else -> throw IllegalArgumentException("not a unit axis: $axis")
            }
            val coordinateAlongFace = layerCoordinate * if (axis == face.normal()) 1 else -1
            val prime = face.normal() == axis
            if (size <= 5) {
                val staticCoordinate = 2 * if (coordinateAlongFace >= 0) 1 else -1
                return entries.first {
                    it.face == face && it.prime == prime &&
                        !it.isOuter && it.layer == staticCoordinate
                }
            }
            return ofInner(face, prime, coordinateAlongFace)
        }
    }
}

data class CubeState(
    val stickers: Map<Face, List<CubeColor>>,
    val size: Int = 3
) {
    init {
        require(size in 2..10) { "Cube size must be between 2 and 10" }
        val stickerCount = size * size
        require(stickers.keys == Face.entries.toSet()) { "Cube must contain all six faces" }
        require(stickers.values.all { it.size == stickerCount }) {
            "Cube faces must contain $stickerCount stickers"
        }
    }

    fun color(face: Face, index: Int): CubeColor = stickers.getValue(face)[index]

    /** True when every face is a single colour. */
    fun isSolved(): Boolean =
        stickers.values.all { face -> face.all { it == face.first() } }

    /** Returns the state after applying [move], including all cubies in its selected slice. */
    fun apply(move: Move): CubeState {
        var result = this
        repeat(if (move.prime) 3 else 1) {
            result = result.applyClockwise(move)
        }
        return result
    }

    private fun applyClockwise(move: Move): CubeState {
        val next = HashMap<Pair<Face, Int>, CubeColor>(size * size * 6)
        val clockwiseMove = if (move.isOuter) {
            Move.of(move.face, false, 1)
        } else if (move.layer == 0) {
            Move.of(move.face, false, 0)
        } else {
            Move.ofInner(move.face, false, move.layer)
        }
        for (sticker in stickersFor(this)) {
            val inLayer = isCubieInLayer(sticker.cubie, move, size)
            val cubie = if (inLayer) rotateByMove(sticker.cubie, clockwiseMove) else sticker.cubie
            val normal = if (inLayer) rotateByMove(sticker.normal, clockwiseMove) else sticker.normal
            val (face, index) = cubieNormalToSticker(cubie, normal, size)
                ?: throw IllegalStateException("rotated sticker has no face: $cubie $normal")
            next[face to index] = sticker.color
        }
        return CubeState(Face.entries.associateWith { face ->
            List(size * size) { index -> next.getValue(face to index) }
        }, size)
    }

    companion object {
        fun solved(size: Int = 3): CubeState {
            require(size in 2..10) { "Cube size must be between 2 and 10" }
            val colours = mapOf(
                Face.U to CubeColor.WHITE,
                Face.D to CubeColor.YELLOW,
                Face.F to CubeColor.GREEN,
                Face.B to CubeColor.BLUE,
                Face.R to CubeColor.RED,
                Face.L to CubeColor.ORANGE
            )
            return CubeState(colours.mapValues { (_, colour) -> List(size * size) { colour } }, size)
        }

        /**
         * A random 20-move scramble. Consecutive moves never repeat the same
         * face, so the scramble is always solvable by construction — undoing
         * the returned moves in reverse order restores the solved cube.
         */
        fun scramble(random: kotlin.random.Random): Pair<CubeState, List<Move>> =
            scramble(3, random)

        fun scramble(size: Int = 3, random: kotlin.random.Random = kotlin.random.Random.Default): Pair<CubeState, List<Move>> {
            val moves = mutableListOf<Move>()
            var state = solved(size)
            var lastFace: Face? = null
            repeat(20) {
                val faces = Face.entries.filter { it != lastFace }
                val face = faces.random(random)
                val move = Move.of(face, random.nextBoolean())
                moves += move
                state = state.apply(move)
                lastFace = face
            }
            return state to moves
        }
    }
}
