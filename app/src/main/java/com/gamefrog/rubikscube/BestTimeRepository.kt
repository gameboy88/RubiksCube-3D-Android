package com.gamefrog.rubikscube

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Persists the best time and an optional game snapshot in DataStore Preferences.
 */
private val Context.bestTimeDataStore: DataStore<Preferences> by preferencesDataStore(name = "rubiks_cube")

class BestTimeRepository(context: Context) {
    private val dataStore = context.bestTimeDataStore

    val bestMs: Flow<Long?> = dataStore.data.map { it[BEST_MS_KEY] }

    /** Keeps the smallest recorded solve time; no-op when [timeMs] is not better. */
    suspend fun recordIfBest(timeMs: Long) {
        dataStore.edit { prefs ->
            val current = prefs[BEST_MS_KEY]
            if (current == null || timeMs < current) prefs[BEST_MS_KEY] = timeMs
        }
    }

    suspend fun loadSavedGame(): SavedGameLoadResult {
        val encoded = dataStore.data.first()[SAVED_GAME_KEY] ?: return SavedGameLoadResult.Empty
        return try {
            SavedGameLoadResult.Available(decodeSavedGame(encoded))
        } catch (_: IllegalArgumentException) {
            SavedGameLoadResult.Invalid
        } catch (_: IndexOutOfBoundsException) {
            SavedGameLoadResult.Invalid
        }
    }

    suspend fun saveGame(game: SavedGame) {
        dataStore.edit { it[SAVED_GAME_KEY] = encodeSavedGame(game) }
    }

    suspend fun clearSavedGame() {
        dataStore.edit { it.remove(SAVED_GAME_KEY) }
    }

    companion object {
        private val BEST_MS_KEY = longPreferencesKey("best_time_ms")
        private val SAVED_GAME_KEY = stringPreferencesKey("saved_game")
    }
}
