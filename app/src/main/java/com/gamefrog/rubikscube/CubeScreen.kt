package com.gamefrog.rubikscube

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.booleanResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Game screen: the cube is now a real 3D object (OpenGL ES 2.0,
 * [CubeGLView] / [CubeRenderer]) instead of the old 2D three-face grid.
 * Everything else is unchanged from v1: stats, Solved message,
 * Scramble / Reset / Undo, and the outer/middle turn buttons still drive the
 * same GameViewModel, so the game is fully playable from the buttons
 * even if touch picking is ever off.
 *
 * The GL view is fed the current CubeState on every recomposition;
 * [CubeRenderer.setState] is idempotent, so the 100 ms timer ticks do
 * not restart the turn animation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CubeScreen(viewModel: GameViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val inputEnabled = !state.isCheckingSavedGame && !state.restorePrompt
    if (state.restorePrompt) {
        AlertDialog(
            onDismissRequest = {},
            title = {
                Text(if (state.savedGameInvalid) "Saved game unavailable" else "Load previous game?")
            },
            text = {
                Text(
                    if (state.savedGameInvalid) {
                        "The saved game could not be read. You can start a new game."
                    } else {
                        "A previous cube state is saved. Would you like to continue that game?"
                    }
                )
            },
            confirmButton = {
                if (!state.savedGameInvalid) {
                    Button(onClick = viewModel::restoreSavedGame) {
                        Text("Load saved game")
                    }
                }
            },
            dismissButton = {
                OutlinedButton(onClick = viewModel::startNewGameInstead) {
                    Text("Start new game")
                }
            }
        )
    }
    Scaffold(
        topBar = { TopAppBar(title = { Text("Rubik's Cube") }) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // Stats: moves, timer, best time.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                Stat(label = "Moves", value = state.moves.toString())
                Stat(label = "Time", value = formatTime(state.elapsedMs))
                Stat(label = "Best", value = state.bestMs?.let { formatTime(it) } ?: "--:--.-")
            }

            Spacer(modifier = Modifier.height(8.dp))
            var sizeMenuExpanded by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(
                    onClick = { sizeMenuExpanded = true },
                    enabled = inputEnabled && !state.isAnimating
                ) {
                    Text("Size: ${state.cube.size}×${state.cube.size}×${state.cube.size}")
                }
                DropdownMenu(
                    expanded = sizeMenuExpanded,
                    onDismissRequest = { sizeMenuExpanded = false }
                ) {
                    for (size in 2..10) {
                        DropdownMenuItem(
                            text = { Text("${size}×${size}×${size}") },
                            onClick = {
                                sizeMenuExpanded = false
                                viewModel.onCubeSizeSelected(size)
                            }
                        )
                    }
                }
            }

            if (state.isSolved && state.moves > 0) {
                Text(
                    text = "Solved! Time: ${formatTime(state.elapsedMs)}",
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 8.dp)
                )
            } else if (state.isSolved) {
                Text(
                    text = "Scramble the cube to start",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 3D cube.
            AndroidView(
                factory = { context -> CubeGLView(context, viewModel) },
                update = { view -> view.renderer.setState(state.cube, state.lastMove) },
                onRelease = { view -> view.onPause() },
                onReset = { view -> view.onResume() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
            )

            Spacer(modifier = Modifier.height(20.dp))

            // Scramble / Reset / Undo.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { viewModel.onScramble() },
                    enabled = inputEnabled,
                    modifier = Modifier.weight(1f).height(48.dp)
                ) { Text("Scramble") }
                OutlinedButton(
                    onClick = { viewModel.onReset() },
                    enabled = inputEnabled,
                    modifier = Modifier.weight(1f).height(48.dp)
                ) { Text("Reset") }
                OutlinedButton(
                    onClick = { viewModel.onUndo() },
                    enabled = inputEnabled && state.moves > 0 && !state.isAnimating,
                    modifier = Modifier.weight(1f).height(48.dp)
                ) { Text("Undo") }
            }

            if (booleanResource(R.bool.show_layer_rotation_buttons)) {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "Turn",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(8.dp))

                // Outer-face turns.
                val moves = Move.entries.filter { it.isOuterFace }
                for (row in moves.chunked(4)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        for (move in row) {
                            Button(
                                onClick = { viewModel.onMove(move) },
                                enabled = inputEnabled && !state.isAnimating,
                                modifier = Modifier.weight(1f).height(48.dp)
                            ) { Text(move.label, fontSize = 18.sp) }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }

                if (state.cube.size >= 3) {
                    Text(
                        text = "Middle slices",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    for (row in Move.entries.filter { it.layer == 0 }.chunked(2)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (move in row) {
                                Button(
                                    onClick = { viewModel.onMove(move) },
                                    enabled = inputEnabled && !state.isAnimating,
                                    modifier = Modifier.weight(1f).height(48.dp)
                                ) { Text(move.label, fontSize = 18.sp) }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }

                if (state.cube.size == 4) {
                    Text(
                        text = "Individual inner layers",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    for (row in Move.entries.filter { it.layer == 2 || it.layer == -2 }.chunked(2)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (move in row) {
                                Button(
                                    onClick = { viewModel.onMove(move) },
                                    enabled = inputEnabled && !state.isAnimating,
                                    modifier = Modifier.weight(1f).height(48.dp)
                                ) { Text(move.label, fontSize = 18.sp) }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Drag the background to rotate the cube, drag a cubie to turn " +
                    "that layer, or pinch to zoom. " +
                    (if (booleanResource(R.bool.show_layer_rotation_buttons)) {
                        "The buttons turn the same moves. "
                    } else {
                        ""
                    }) +
                    "The timer starts on your first move and stops when the cube is solved. " +
                    "Your cube is saved on this phone; you can choose to restore it next launch. " +
                    "Your best time is saved too.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Left,
                modifier = Modifier.padding(bottom = 16.dp)
            )
        }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(text = label, style = MaterialTheme.typography.labelMedium)
    }
}
