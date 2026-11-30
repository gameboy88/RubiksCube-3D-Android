package com.gamefrog.rubikscube

data class SavedGame(
    val cube: CubeState,
    val moves: Int,
    val elapsedMs: Long,
    val timerArmed: Boolean,
    val history: List<Move>
)

sealed interface SavedGameLoadResult {
    data object Empty : SavedGameLoadResult
    data class Available(val game: SavedGame) : SavedGameLoadResult
    data object Invalid : SavedGameLoadResult
}

internal fun encodeSavedGame(game: SavedGame): String {
    val size = game.cube.size
    val colors = buildString(size * size * 6) {
        for (face in Face.entries) {
            for (color in game.cube.stickers.getValue(face)) append(color.ordinal)
        }
    }
    val history = game.history.joinToString(",") { it.name }
    return listOf(
        "2",
        size.toString(),
        colors,
        game.moves.toString(),
        game.elapsedMs.toString(),
        if (game.timerArmed) "1" else "0",
        history
    ).joinToString("|")
}

internal fun decodeSavedGame(encoded: String): SavedGame {
    val parts = encoded.split('|')
    require(parts.isNotEmpty()) { "Unsupported saved game format" }

    if (parts[0] == "1") {
        require(parts.size == 6) { "Unsupported saved game format" }
        val colors = parts[1]
        require(colors.length == Face.entries.size * 9) { "Invalid saved cube size" }
        val stickers = Face.entries.mapIndexed { faceIndex, face ->
            face to List(9) { index ->
                val colorIndex = colors[faceIndex * 9 + index].digitToIntOrNull()
                    ?: throw IllegalArgumentException("Invalid saved cube color")
                CubeColor.entries.getOrNull(colorIndex)
                    ?: throw IllegalArgumentException("Invalid saved cube color")
            }
        }.toMap()
        val moves = parts[2].toInt()
        val elapsedMs = parts[3].toLong()
        require(moves >= 0 && elapsedMs >= 0) { "Invalid saved game counters" }
        val history = if (parts[5].isEmpty()) emptyList() else {
            parts[5].split(',').map { Move.valueOf(it) }
        }
        require(history.size <= moves) { "Invalid saved move history" }
        require(parts[4] == "0" || parts[4] == "1") { "Invalid saved timer state" }
        return SavedGame(CubeState(stickers, 3), moves, elapsedMs, parts[4] == "1", history)
    }

    require(parts.size == 7 && parts[0] == "2") { "Unsupported saved game format" }
    val size = parts[1].toIntOrNull() ?: throw IllegalArgumentException("Invalid saved cube size")
    require(size in 2..10) { "Invalid saved cube size" }
    val colors = parts[2]
    val stickerCount = size * size
    require(colors.length == Face.entries.size * stickerCount) { "Invalid saved cube size" }
    val stickers = Face.entries.mapIndexed { faceIndex, face ->
        face to List(stickerCount) { index ->
            val colorIndex = colors[faceIndex * stickerCount + index].digitToIntOrNull()
                ?: throw IllegalArgumentException("Invalid saved cube color")
            CubeColor.entries.getOrNull(colorIndex)
                ?: throw IllegalArgumentException("Invalid saved cube color")
        }
    }.toMap()
    val moves = parts[3].toInt()
    val elapsedMs = parts[4].toLong()
    require(moves >= 0 && elapsedMs >= 0) { "Invalid saved game counters" }
    require(parts[5] == "0" || parts[5] == "1") { "Invalid saved timer state" }
    val history = if (parts[6].isEmpty()) emptyList() else {
        parts[6].split(',').map { Move.valueOf(it) }
    }
    require(history.size <= moves) { "Invalid saved move history" }

    return SavedGame(CubeState(stickers, size), moves, elapsedMs, parts[5] == "1", history)
}
