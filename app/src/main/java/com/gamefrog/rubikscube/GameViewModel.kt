package com.gamefrog.rubikscube

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Immutable snapshot of everything the game screen renders. */
data class GameUiState(
    val cube: CubeState = CubeState.solved(),
    val moves: Int = 0,
    val elapsedMs: Long = 0,
    val isSolved: Boolean = true,
    /** True once a scramble has been dealt: the timer is armed. */
    val timerArmed: Boolean = false,
    val timerRunning: Boolean = false,
    val bestMs: Long? = null,
    /** True while a turn animation is playing; input is locked then. */
    val isAnimating: Boolean = false,
    val lastMove: Move? = null,
    /** Number of moves made in the current solve (for the best-time record). */
    val solveMoves: Int = 0,
    val isCheckingSavedGame: Boolean = false,
    val restorePrompt: Boolean = false,
    val savedGameInvalid: Boolean = false
)

/**
 * Single source of truth for the game (UDF: the UI sends events up,
 * this ViewModel sends one immutable [GameUiState] down). Survives rotation
 * because the ViewModel outlives configuration changes.
 */
class GameViewModel(
    private val bestTimeRepository: BestTimeRepository? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        GameUiState(isCheckingSavedGame = bestTimeRepository != null)
    )
    val uiState: StateFlow<GameUiState> = _uiState.asStateFlow()

    private var timerJob: Job? = null
    private var timerStartMs: Long = 0L
    private var history: List<Move> = emptyList()
    private var pendingSavedGame: SavedGame? = null
    private var lastPersistedElapsedSecond = Long.MIN_VALUE

    init {
        if (bestTimeRepository != null) {
            viewModelScope.launch {
                bestTimeRepository.bestMs.collect { best ->
                    _uiState.update { it.copy(bestMs = best) }
                }
            }
            viewModelScope.launch {
                when (val result = bestTimeRepository.loadSavedGame()) {
                    SavedGameLoadResult.Empty -> _uiState.update {
                        it.copy(isCheckingSavedGame = false)
                    }
                    is SavedGameLoadResult.Available -> {
                        pendingSavedGame = result.game
                        _uiState.update {
                            it.copy(isCheckingSavedGame = false, restorePrompt = true)
                        }
                    }
                    SavedGameLoadResult.Invalid -> _uiState.update {
                        it.copy(
                            isCheckingSavedGame = false,
                            restorePrompt = true,
                            savedGameInvalid = true
                        )
                    }
                }
            }
        }
    }

    fun restoreSavedGame() {
        val saved = pendingSavedGame ?: return
        pendingSavedGame = null
        history = saved.history
        lastPersistedElapsedSecond = saved.elapsedMs / 1_000L
        val solved = saved.cube.isSolved()
        _uiState.update {
            it.copy(
                cube = saved.cube,
                moves = saved.moves,
                solveMoves = saved.moves,
                elapsedMs = saved.elapsedMs,
                isSolved = solved,
                timerArmed = saved.timerArmed,
                timerRunning = false,
                isAnimating = false,
                lastMove = null,
                restorePrompt = false,
                savedGameInvalid = false
            )
        }
        if (saved.timerArmed && saved.moves > 0 && !solved) {
            startTimer(saved.elapsedMs)
        }
        persistCurrentGame()
    }

    fun onCubeSizeSelected(size: Int) {
        val current = _uiState.value
        if (size !in 2..10 || !canPlay() || current.cube.size == size) return
        stopTimer()
        history = emptyList()
        _uiState.update {
            GameUiState(cube = CubeState.solved(size), bestMs = it.bestMs)
        }
        lastPersistedElapsedSecond = Long.MIN_VALUE
        viewModelScope.launch { bestTimeRepository?.clearSavedGame() }
    }

    fun startNewGameInstead() {
        val current = _uiState.value
        if (current.isCheckingSavedGame) return
        pendingSavedGame = null
        history = emptyList()
        stopTimer()
        _uiState.update {
            GameUiState(cube = CubeState.solved(it.cube.size), bestMs = it.bestMs)
        }
        viewModelScope.launch { bestTimeRepository?.clearSavedGame() }
    }

    /** Deals a fresh 20-move scramble and arms the timer. */
    fun onScramble() {
        if (!canPlay()) return
        stopTimer()
        val (scrambled, _) = CubeState.scramble(_uiState.value.cube.size)
        history = emptyList()
        _uiState.update {
            it.copy(
                cube = scrambled, moves = 0, solveMoves = 0, elapsedMs = 0,
                isSolved = false, timerArmed = true, timerRunning = false,
                lastMove = null
            )
        }
        lastPersistedElapsedSecond = Long.MIN_VALUE
        persistCurrentGame()
    }

    /** Back to a solved cube; keeps the saved best time. */
    fun onReset() {
        if (!canPlay()) return
        stopTimer()
        history = emptyList()
        _uiState.update {
            GameUiState(cube = CubeState.solved(it.cube.size), bestMs = it.bestMs)
        }
        lastPersistedElapsedSecond = Long.MIN_VALUE
        viewModelScope.launch { bestTimeRepository?.clearSavedGame() }
    }

    /** Applies [move], unless an animation is still playing. */
    fun onMove(move: Move) {
        if (!canPlay()) return
        val current = _uiState.value
        if (current.isAnimating) return
        val nextCube = current.cube.apply(move)
        val nextMoves = current.moves + 1
        history = history + move
        val solved = nextCube.isSolved()
        _uiState.update {
            it.copy(
                cube = nextCube, moves = nextMoves, solveMoves = nextMoves,
                isSolved = solved, isAnimating = true, lastMove = move
            )
        }
        // First move after a scramble starts the clock.
        if (current.timerArmed && !current.timerRunning && !solved) startTimer()
        if (solved) onSolved()
        persistCurrentGame()
        // Input lock: released after the ~180 ms turn animation.
        viewModelScope.launch {
            delay(180)
            _uiState.update { it.copy(isAnimating = false) }
        }
    }

    /** Undoes the last player move, if any. */
    fun onUndo() {
        if (!canPlay()) return
        val current = _uiState.value
        if (current.isAnimating || history.isEmpty()) return
        val last = history.last()
        history = history.dropLast(1)
        val nextCube = current.cube.apply(last.inverse)
        val nextMoves = (current.moves - 1).coerceAtLeast(0)
        val solved = nextCube.isSolved()
        _uiState.update {
            it.copy(
                cube = nextCube, moves = nextMoves, solveMoves = nextMoves,
                isSolved = solved, isAnimating = true, lastMove = last.inverse
            )
        }
        if (solved) onSolved()
        if (nextMoves == 0) {
            stopTimer()
            _uiState.update { it.copy(elapsedMs = 0, timerRunning = false) }
        }
        persistCurrentGame()
        viewModelScope.launch {
            delay(180)
            _uiState.update { it.copy(isAnimating = false) }
        }
    }

    private fun startTimer(initialElapsedMs: Long = 0L) {
        timerStartMs = System.currentTimeMillis() - initialElapsedMs
        _uiState.update { it.copy(timerRunning = true) }
        timerJob = viewModelScope.launch {
            while (true) {
                delay(100)
                val elapsed = System.currentTimeMillis() - timerStartMs
                _uiState.update { it.copy(elapsedMs = elapsed) }
                val elapsedSecond = elapsed / 1_000L
                if (elapsedSecond != lastPersistedElapsedSecond) persistCurrentGame()
            }
        }
    }

    private fun canPlay(): Boolean {
        val state = _uiState.value
        return !state.isCheckingSavedGame && !state.restorePrompt
    }

    private fun persistCurrentGame() {
        val repository = bestTimeRepository ?: return
        val state = _uiState.value
        if (state.isCheckingSavedGame || state.restorePrompt) return
        if (state.moves == 0 && state.isSolved && !state.timerArmed) return
        lastPersistedElapsedSecond = state.elapsedMs / 1_000L
        val saved = SavedGame(
            cube = state.cube,
            moves = state.moves,
            elapsedMs = state.elapsedMs,
            timerArmed = state.timerArmed,
            history = history
        )
        viewModelScope.launch { repository.saveGame(saved) }
    }

    private fun stopTimer() {
        timerJob?.cancel()
        timerJob = null
    }

    private fun onSolved() {
        val state = _uiState.value
        stopTimer()
        _uiState.update { it.copy(timerRunning = false, timerArmed = false) }
        // Only a timed solve (timer was running) counts for the best time.
        if (state.timerRunning && state.elapsedMs > 0) {
            val elapsed = state.elapsedMs
            viewModelScope.launch { bestTimeRepository?.recordIfBest(elapsed) }
        }
    }

    override fun onCleared() {
        stopTimer()
        super.onCleared()
    }
}

/** Formats milliseconds as m:ss.t for display only; never stored. */
fun formatTime(ms: Long): String {
    val totalTenths = ms / 100
    val minutes = totalTenths / 600
    val seconds = (totalTenths / 10) % 60
    val tenths = totalTenths % 10
    return "%d:%02d.%d".format(minutes, seconds, tenths)
}
