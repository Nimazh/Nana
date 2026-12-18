# Luma (working title)

A native Android music player: Kotlin, Jetpack Compose (Material 3 foundations, custom styling), Media3 ExoPlayer +
MediaSessionService, Room and DataStore. Offline only: no accounts, streaming, ads, analytics or backend.

## Build and run

Requirements: JDK 17 and the Android SDK with platform 35 (Android Studio Ladybug or newer works out of the box).

```bash
./gradlew assembleDebug            # app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest        # 40 JVM/Robolectric tests
./gradlew recordRoborazziDebug     # screenshots -> app/build/outputs/roborazzi/
./gradlew assembleRelease          # R8-minified; signed with the debug key for local side-loading only
```

minSdk 26 (Android 8.0), targetSdk/compileSdk 35. Create `local.properties` with `sdk.dir=...` if Gradle cannot find the SDK.

## What is in the app

- **Home**: monogram, Search and Liked buttons, greeting, filter chips, a pager of local collections
  (Recently Added, On Repeat, Rediscover; computed from dates added, play counts and likes, never labelled as
  recommendations), album and playlist rows with a trailing play button.
- **Now Playing**: smoked back/favourite buttons, a colour wash from the cover (Palette, or a preset accent for demo
  items) with a static blurred copy of the art on Android 12+, a large still circular cover, a three-line lyrics preview
  (timestamped `.lrc` highlights the current line; plain text is labelled "not synced"; no lyrics hides the block),
  a thin seek line with a lime thumb and a 48 dp touch area, and shuffle · previous · lime play/pause · next · queue.
  Repeat lives in the queue sheet.
- **My Music**: centred title, back when opened from Home, sort menu, chips (All, Albums, Artists, Playlists,
  Liked Songs, plus Demo once you have your own music), dense rows, the current track marked with an equaliser icon
  and a "Playing/Paused" label as well as colour, and a glass mini-player above the glass navigation.
- **Supporting views**: Search (tracks, albums, artists; folds Persian ي/ی and ك/ک), album/artist/playlist/collection
  details, editable queue (move up/down, remove, tap to jump), track actions (play next, add to queue, like,
  add to playlist, go to album/artist, attach lyrics, remove import), playlist create/rename/reorder/delete,
  Settings, first-launch onboarding, permission-denied, empty-library, no-results, missing-artwork and
  playback-error states.

## Playback and data

- One ExoPlayer in `PlaybackService` (MediaSessionService): background audio, media notification, lock screen,
  headset/Bluetooth buttons, audio focus, becoming-noisy pause, playback resumption.
- The UI talks to it through one `MediaController` (`PlayerConnection`), so mini-player, Now Playing and the queue
  all show the same state.
- Library: MediaStore (READ_MEDIA_AUDIO on 13+, READ_EXTERNAL_STORAGE up to 12) plus files picked with the system
  document picker (persistable read permission; Luma stores the URI, never a copy).
- Metadata: MediaStore columns or MediaMetadataRetriever; missing titles come from the filename. Artwork: embedded
  picture or MediaStore thumbnail through a Coil fetcher (memory-cached), else a neutral fallback.
- Room: tracks Luma indexed, likes, playlists, saved queue + index + position + shuffle/repeat, play counts,
  attached lyrics. DataStore: onboarding, permission-asked flag, demo toggle, name, reduce motion, glass blur, sort.
- Cold start restores the last queue and position paused. Unreadable files are skipped with a notice so the queue
  doesn't stall.

## Demo library

Seven tracks bundled under `res/raw` (about 65–73 s each, Opus). The music was synthesized for this project and
the artwork was AI-generated for it, so both are original. One track deliberately has no artwork, one has a
Persian title and plain Persian lyrics, one has a very long title, and one ships a synced `.lrc`. The lyrics are
original text written for the demo; the demo audio is instrumental. Demo ids start with `demo:`, every demo row
carries a DEMO tag, and Settings can hide the demo library.

Typeface: Plus Jakarta Sans, SIL Open Font License 1.1 (`FONT-LICENSE-OFL.txt`).

## Project layout

```
app/src/main/java/app/luma/
  LumaApplication.kt      AppContainer (Room, DataStore, scanners, player connection), Coil setup
  MainActivity.kt         edge-to-edge, permission and document-picker launchers
  data/                   models, demo library, Room, repository, MediaStore scanner, importer, LRC parser, artwork fetcher
  playback/               PlaybackService, PlayerConnection, MediaItem mapping
  ui/                     ViewModel, root (shared-element cover transition), theme, components, screens
app/src/test/java/app/luma/  unit, Room, playback-service, smoke and screenshot tests
```
