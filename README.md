# Nana

Nana is a native Android music player built with Kotlin, Jetpack Compose, Media3, Room and DataStore. Playback and personal profiles work offline. Google sign-in is optional; see [setup](docs/FIREBASE_SETUP.md).

## 0.14.0: Listening Activity and high-fidelity audio

Real listening time with goals, charts, streaks and shareable reports, stored only on the phone. Formats are read from the files themselves; files over 16 bits keep all their bits on the way to Android; ALAC and AIFF play on every phone. See [definitions, format table, measurements and limits](docs/LISTENING_HIFI_0.14.0.md).

## 0.12.0: Liquid Glass player motion

The mini-player opens into Now Playing as one object that follows the finger, made of glass that bends light on Android 13 and later. See [glass route, motion values, measurements and limits](docs/LIQUID_GLASS_0.12.0.md). Local Party (0.10.0) and Online Party (0.11.0) are included.

## 0.9.2: Optional Sign in with Google

The Android ID remains `app.Nana` (case-sensitive). Install over 0.9.1 using the same signing certificate. To sign in, open **Settings > Profile > Sign in with Google**, or tap the Home avatar. Music playback is still available without signing in. Sign-in does not upload or synchronize the music library.

The downloadable APK was built with local Firebase configuration. The private `app/google-services.json` and signing keystore are deliberately absent from the source archive. Builds from source without a matching configuration still work in guest mode; follow [the Google setup guide](docs/FIREBASE_SETUP.md) for an authenticated build.

## 0.9.1: Android identity

The Android application ID and namespace are both **`app.Nana`** (capital N). In Firebase, add an Android app with this exact ID and the nickname `Nana`. Do not edit a JSON file generated for a different Android app. Download the matching file after enabling Google sign-in.

Android treats this as a separate installation from earlier builds. Keep the previous app until your data has been verified. In the old app, use **Settings > Backup and data > Export backup**. In the new app grant audio access, re-import any manually selected tracks and rescan, then choose **Import backup**. The JSON contains playlists, likes and supported settings, not audio, private profile images, sign-in sessions, playback history or permissions. Add the widgets again for this installation.

## Build and run

Requirements: JDK 17 and the Android SDK with platform 35 (Android Studio Ladybug or newer works out of the box).

```bash
./gradlew assembleDebug            # app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest        # JVM/Robolectric tests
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
  document picker (persistable read permission; Nana stores the URI, never a copy).
- Metadata: MediaStore columns or MediaMetadataRetriever; missing titles come from the filename. Artwork: embedded
  picture or MediaStore thumbnail through a Coil fetcher (memory-cached), else a neutral fallback.
- Room: tracks Nana indexed, likes, playlists, saved queue + index + position + shuffle/repeat, play counts,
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
app/src/main/java/app/Nana/
  NanaApplication.kt      AppContainer (Room, DataStore, scanners, player connection), Coil setup
  MainActivity.kt         edge-to-edge, permission and document-picker launchers
  data/                   models, demo library, Room, repository, MediaStore scanner, importer, LRC parser, artwork fetcher
  playback/               PlaybackService, PlayerConnection, MediaItem mapping
  ui/                     ViewModel, root (shared-element cover transition), theme, components, screens
app/src/test/java/app/Nana/  unit, Room, playback-service, smoke and screenshot tests
```


## 0.2.0: Nana

- **Rebrand:** launcher label, in-app copy, settings, onboarding and the media notification now say Nana. The record
  icon uses the new palette. Unchanged: application id, Room schema (identity hash `a1400f5d…`), DataStore name and
  the signing certificate of the original upgrade-compatible APK. The private debug key is not in this repository.
  Fresh clones use the standard Android debug key. Use the matching local key for subsequent updates to the new Android ID.
- **Palette:** midnight `#0B1020`, ink blue `#141C33`, electric blue `#86BDFF` (play/pause, seek thumb, active nav,
  selection), soft violet `#AD92FF` (ambient light, feature artwork), ice white `#F4F7FF` and blue-zinc `#AAB4CC`.
- **Glass:** used on the floating navigation and the mini-player. It combines Haze backdrop blur (fixed 22 dp
  radius, Android 12+) under an 80 % blue-violet tint, a faint violet ambience, a bright upper rim, a dark lower
  edge and an inner rim highlight. The fallback (glass off, or Android below 12) is an opaque tinted surface with
  identical geometry. Secondary text on glass uses a lighter tone so it stays at least 4.5:1 even over a white
  cover. Now Playing's back and favourite buttons use a lighter, non-blurred glass.
- **Signature transition:** the cover travels from the mini-player circle to the large circle in 280 ms, then the
  bar, metadata and controls rise in. It is interruptible and reversible, and the player is never touched.
  With reduced motion it becomes a 120 ms crossfade with no shared element.
- **Performance fixes:**
  - Position-driven UI is scoped: lyrics recompose only on line changes, and the seek thumb is draw-only.
  - A seek is committed once, on release, and held until the player confirms it, so the thumb no longer snaps back.
  - The queue is rebuilt only on timeline changes.
  - Queue persistence is debounced and writes only the state row when the queue is unchanged.
  - Cover tints are cached per cover.
  - Covers load through Coil off the main thread at the slot size.
  - The Now Playing backdrop uses a 24 px upscaled cover instead of a full-screen live blur.

### Perf harness

`./gradlew testDebugUnitTest --tests app.Nana.PerfHarnessTest --tests app.Nana.PlaybackPerfTest -Dperf.label=NAME`
writes `app/build/perf/NAME*.json`. The baseline and comparison are in `perf/`. These numbers come from Robolectric
on the JVM. They compare the structure of the two builds; they are not device frame timings.

## Device benchmarks (0.3.0)

Connect a physical phone (USB debugging on), load a large local library (300+ tracks) for the scroll journey, then:

```
./gradlew :benchmark:connectedBenchmarkAndroidTest      # startup, scrolling, Now Playing, scrub/skip/queue; glass on and off
./gradlew :benchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.Nana.benchmark.BaselineProfileGenerator
```

Results and Perfetto traces: `benchmark/build/outputs/connected_android_test_additional_output/`. Compare runs only on
the same device, refresh rate, dataset and build. Frame budget: 16.7 ms at 60 Hz, 8.3 ms at 120 Hz.


## 0.4.0

Liquid Glass tab bar (tab capsule, separate Search circle, mini-player bottom accessory, minimize on scroll) and a
flat vinyl Now Playing. Details in DESIGN.md. New harness cases: `f_dockScroll`, `g_recordSpin`, `h_dockToggle`
(`perf/comparison-0.4.0.json`). New Macrobenchmark journeys: `dockCollapseExpand`, `recordSpin` (need a phone).
JetBrains Mono is bundled under the OFL (`FONT-LICENSE-JETBRAINS-MONO-OFL.txt`).


## 0.5.0

Simple Now Playing, black & red palette with Appearance settings, release-like build, refresh-rate request while
interacting, hidden Performance overlay. Details in DESIGN.md.

### Measuring on a phone (release-like builds only)

```
# 1. Baseline: install 0.4.0's sources (git checkout a97e890) and run, then 0.5.0, on the same phone:
./gradlew :benchmark:connectedBenchmarkAndroidTest
#    Journeys (glass on and off): coldStartup, warmReturnToPlayback, libraryScrollWhilePlaying (320 synthetic tracks),
#    dockCollapseExpand, nowPlayingExpandCollapse, scrubSkipAndQueue, rapidSkipsWhileArtworkChanges, switchingTabs.
#    JSON + Perfetto traces: benchmark/build/outputs/connected_android_test_additional_output/
# 2. Set the phone to its highest refresh mode; keep battery saver off; same build type for both versions.
# 3. Record a device Baseline Profile and replace app/src/main/baseline-prof.txt:
./gradlew :benchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=app.Nana.benchmark.BaselineProfileGenerator
```

Report frameDurationCpuMs P50/P90/P95/P99 and frameOverrunMs per journey, the share of frames over 8.3 ms (120 Hz)
and 16.7 ms (60 Hz), and timeToInitialDisplayMs. Without a computer, use the Performance overlay instead.


## 0.6.0

Complete Settings (Playback, Sound and equalizer, Library, Lyrics, Appearance, Lock screen and notification, Backup and
data, Diagnostics, About), a Tracks tab with 11 sorts and a fast scroller, and a soft artwork gradient behind Now Playing.
Room schema v2 with a migration from v1. Details and the SamsungMusicPort checklist mapping are in DESIGN.md.

New device journey: `tracksScroll2000` (FrameTimingMetric, 2,000 synthetic tracks, glass on/off).


## 0.7.0

Home-screen widget (Glance): a record with the cover, artist, title, a short progress line and a Chronometer that ticks without updates; tap the record for Cover view; 4×2 adds previous / play-pause / next; one-row layout at 2×1 and 3×1. Details in DESIGN.md.


## 0.8.0

Two square home-screen widgets: Dark Player (cover behind a dark overlay, like, open, previous/play/next) and Spinning Record (cover as a turning record, tap to unfold into the full cover). Settings → Widgets has animated previews and options. Details in DESIGN.md.


## 0.9.0

Profile with 12 pixel-art avatars or your own cropped photo; optional Sign in with Google (Credential Manager + Firebase, setup in docs/FIREBASE_SETUP.md; guest-only without google-services.json); swipe the cover or mini-player to change songs; swipe between Home, Tracks, My Music and Settings.


## 0.9.3

Widget repair: buttons go through Nana's own receiver and a MediaController on PlaybackService (previous/next now work), never-blank loading and fallback layouts, bounded bitmap payloads, serialized latest-state updates, Settings › Widgets › Diagnostics. Details: docs/WIDGETS_0.9.3.md.
