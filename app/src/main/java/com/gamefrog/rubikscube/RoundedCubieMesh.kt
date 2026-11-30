package com.gamefrog.rubikscube

import kotlin.math.abs
import kotlin.math.pow

internal object RoundedCubieMesh {
    private data class GridPoint(val x: Int, val y: Int, val z: Int)

    fun create(
        halfSize: Float,
        exponent: Float,
        segments: Int,
        edgeBunching: Float = 2f
    ): Pair<FloatArray, ShortArray> {
        require(halfSize > 0f)
        require(exponent > 0f)
        require(segments > 0)
        require(edgeBunching > 0f)

        val grid = segments + 1
        val vertices = ArrayList<Float>()
        val vertexIndices = HashMap<GridPoint, Short>()
        val indices = ArrayList<Short>(6 * segments * segments * 6)

        fun vertexIndex(point: GridPoint): Short = vertexIndices.getOrPut(point) {
            val x = bunchCoordinate(point.x.toFloat() / segments, edgeBunching)
            val y = bunchCoordinate(point.y.toFloat() / segments, edgeBunching)
            val z = bunchCoordinate(point.z.toFloat() / segments, edgeBunching)
            val norm = (
                abs(x).pow(exponent) +
                    abs(y).pow(exponent) +
                    abs(z).pow(exponent)
                ).pow(1f / exponent)
            val index = (vertices.size / 3).toShort()
            vertices += halfSize * x / norm
            vertices += halfSize * y / norm
            vertices += halfSize * z / norm
            index
        }

        for (face in 0 until 6) {
            val faceIndices = ShortArray(grid * grid)
            for (row in 0..segments) {
                for (column in 0..segments) {
                    val u = 2 * row - segments
                    val v = 2 * column - segments
                    val point = when (face) {
                        0 -> GridPoint(segments, u, v)
                        1 -> GridPoint(-segments, u, v)
                        2 -> GridPoint(u, segments, v)
                        3 -> GridPoint(u, -segments, v)
                        4 -> GridPoint(u, v, segments)
                        else -> GridPoint(u, v, -segments)
                    }
                    faceIndices[row * grid + column] = vertexIndex(point)
                }
            }

            for (row in 0 until segments) {
                for (column in 0 until segments) {
                    val a = faceIndices[row * grid + column]
                    val b = faceIndices[row * grid + column + 1]
                    val c = faceIndices[(row + 1) * grid + column + 1]
                    val d = faceIndices[(row + 1) * grid + column]
                    indices += a
                    indices += b
                    indices += c
                    indices += a
                    indices += c
                    indices += d
                }
            }
        }

        return vertices.toFloatArray() to indices.toShortArray()
    }

    internal fun bunchCoordinate(value: Float, exponent: Float): Float =
        kotlin.math.sign(value) * (1f - (1f - abs(value)).pow(exponent))
}
