## Rubik's Cube — Android (Kotlin + Jetpack Compose + OpenGL ES 2.0)

![Rubik's Cube app UI](docs/ui.gif)

A playable 3D Rubik's Cube game for Android phones. The app supports cubes
from 2x2x2 through 10x10x10 and includes saved-game restoration.

## What it does

- 3D cube rendered with OpenGL ES 2.0: rounded cubie bodies, subtly textured
  coloured stickers, opaque rounded black sticker borders, black gaps,
  and per-face shading
- Real cube engine for sizes 2 through 10, with outer-face moves and
  middle-slice support
- 2x2, 3x3, 4x4...10x10 selection in the Compose UI
- Scramble (20 random moves, never the same face twice in a row), Reset, Undo
- Timer: starts on the first move after a scramble, stops when solved
- Best time saved on the device with DataStore Preferences — survives restarts
- In-progress game saved on the device; the next launch offers to restore it
- Turns animate (~180 ms, input locked during the animation); the selected
  cubies of the turning layer rotate 90 degrees in 3D, then the new state commits
- Touch: drag the background to orbit the cube, drag a cubie to turn that
  layer, pinch to zoom. The 12 turn buttons do the same moves, so the game
  is fully playable from the buttons too.
- Architecture: ViewModel + `StateFlow<GameUiState>`, unidirectional data flow;
  the game survives screen rotation

## Recent code changes

- Migrated the application package and namespace to `com.gamefrog.rubikscube`.
- Expanded the engine and renderer from 3x3-only to configurable cubes sized
  2x2x2 through 10x10x10.
- Added saved-game encoding, restoration prompts, and format compatibility
  for both the original 3x3 save format and the new cube-size format.
- Added a procedural sticker texture and a shared superellipsoid cubie mesh
  for smoother, rounded cubie bodies and sticker borders.
- Added middle-slice moves and 4x4 individual inner-layer moves; layer
  controls are currently disabled in resources for the UI by default.

## How the 3D renderer works

- `CubeRenderer.kt` — `GLSurfaceView.Renderer`, a small shader with a
  procedurally generated satin texture for stickers, opaque rounded black
  sticker borders, `android.opengl.Matrix` for the camera. Rounded cubie
  bodies use a shared, edge-bunched superellipsoid mesh to keep rounded
  edges smooth without open seams.
  Camera orbits the origin from yaw 35°, pitch 25°, distance 10, 45°
  perspective, depth test on, dark background.
- `CubeGLView.kt` — the `GLSurfaceView`, embedded in Compose with
  `AndroidView`. It also owns all touch input and raycasts the touch
  against the size-dependent cubie AABBs to find the cubie and face under the finger.
- `CubieMapping.kt` — pure Kotlin, no Android imports: the mapping from
  `CubeState` stickers to cubies. Coordinate system: x = +R, y = +U,
  z = +F (towards the viewer). Every face's stickers are stored row-major
  as seen looking directly at that face from outside; the exact
  row/column orientation of every face is documented in the file header.
- Animation: the ViewModel commits a move instantly; the renderer keeps
  the displayed state one step behind, rotates the turning layer over
  180 ms, and only then adopts the new state. Scramble and reset arrive
  with no move attached and snap instantly.

## Touch rules

1. Finger down on the background (the touch ray hits no cubie), then drag:
   orbit the cube. Yaw += dx * 0.5°, pitch += dy * 0.5°, pitch clamped
   to -80..+80°. One finger only.
2. Finger down on a cubie, then drag: turn that layer. Once the finger
   has moved ~40 px, the drag is projected onto the picked face's plane
   and the dominant in-plane direction becomes exactly one Move for
   that row/column (derived from the face normal and cubie coordinates,
   not hard-coded per face). The gesture locks until finger-up, so one
   swipe is one move. An ambiguous diagonal drag does nothing rather
   than turning the wrong layer.
3. Two-finger pinch: zoom the camera, distance 6..16. Starting a second
   finger cancels any orbit/swipe in progress.

## Tech

- Package `com.gamefrog.rubikscube`, minSdk 24, targetSdk 34, JDK 17
- Kotlin 2.0.20, Compose BOM 2024.09.00, Material 3, AGP 8.5.2, Gradle 8.7
- OpenGL ES 2.0, no third-party 3D library
- No solver, no leaderboards — deliberately out of scope

## Build

1. Open this folder in Android Studio (JDK 17, Android SDK 34).
2. Run `./gradlew :app:testDebugUnitTest` for the engine + mapping tests.
3. Run `./gradlew :app:assembleDebug` for a debug APK, or press Run in
   Android Studio to install on a phone/emulator.
   (In the VM this was produced in, Gradle cannot run — loopback TCP is
   blocked — so the APK was assembled manually with aapt2 / kotlinc / d8;
   see BUILD.md.)

## Project layout

- `app/src/main/java/com/gamefrog/rubikscube/CubeState.kt` — pure-Kotlin configurable cube engine
- `app/src/main/java/com/gamefrog/rubikscube/CubieMapping.kt` — sticker <-> cubie mapping, layer rotation, swipe-to-move derivation (pure Kotlin)
- `app/src/main/java/com/gamefrog/rubikscube/CubeRenderer.kt` — OpenGL ES renderer
- `app/src/main/java/com/gamefrog/rubikscube/CubeGLView.kt` — GLSurfaceView + touch (orbit / swipe-to-turn / pinch)
- `app/src/main/java/com/gamefrog/rubikscube/RoundedCubieMesh.kt` — shared rounded superellipsoid mesh
- `app/src/main/java/com/gamefrog/rubikscube/GameViewModel.kt` — ViewModel, timer, saved-game lifecycle
- `app/src/main/java/com/gamefrog/rubikscube/CubeScreen.kt` — Compose UI (size selection, stats, controls, AndroidView)
- `app/src/main/java/com/gamefrog/rubikscube/SavedGame.kt` — saved-game encoding and validation
- `app/src/main/java/com/gamefrog/rubikscube/BestTimeRepository.kt` — DataStore best time and saved game

Note: Portions of this codebase were generated with the assistance of Large Language Models (LLMs) and subsequently reviewed and tested by the author.
