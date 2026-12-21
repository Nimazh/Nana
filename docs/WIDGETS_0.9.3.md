# Nana 0.9.3: home-screen widget repair

Base: 0.9.2 (12), branch `nana-identity`, commit `8f6d2a4`, application ID `app.Nana`. Result: 0.9.3 (13).
No physical device or launcher was available. Everything below marked "executed" ran on the JVM
(Robolectric 4.13: real framework RemoteViews, AppWidget host shadow, Media3 session + controller, ExoPlayer).

## Confirmed defects and root causes

| # | Symptom | Root cause | How confirmed |
|---|---|---|---|
| 1 | Previous / Next do nothing on every supported Android version | Widget buttons sent explicit `ACTION_MEDIA_BUTTON` broadcasts to Media3 `MediaButtonReceiver`; Media3 1.4.1 ignores every key except PLAY / PLAY_PAUSE / HEADSETHOOK on API 26+ (Nana's minSdk is 26) | Media3 1.4.1 source; 0.9.2 host harness: clicking previous/next started nothing |
| 2 | Play/pause could crash Nana or be refused | The same receiver answers PLAY_PAUSE with `startForegroundService`. When the tap pauses, the service never enters the foreground → `ForegroundServiceDidNotStartInTimeException` (Media3's own comment warns about this) or `ForegroundServiceStartNotAllowedException` | Media3 source; 0.9.2 harness: play/pause → `startForegroundService(PlaybackService)` |
| 3 | Blank widget before / instead of the first update | `widget_loading.xml` (the provider's `initialLayout`) was an empty FrameLayout; any failed or delayed first render left it blank | Source |
| 4 | Failures invisible | Rendering (`updateAll`), provider callbacks and the updater wrapped everything in `runCatching`, discarding errors | Source |
| 5 | Old song stays after the queue empties | `WidgetUpdater.onPlayer` returned early when there was no current item | Source; now covered by tests |
| 6 | First state after the service starts could be lost | Snapshots went through a `MutableSharedFlow` without replay whose collector started asynchronously; emissions before subscription were dropped | Source; test `theFirstSnapshotIsNeverLost` |
| 7 | A late "playing" state could overwrite the final paused state | `onStopped` published separately while a throttled snapshot could still land afterwards | Source; test `theFinalPausedStateBeatsAPendingPlayingSnapshot` |
| 8 | Collector leak | Each service instance started a collector on a scope that was never cancelled | Source |
| 9 | Progress frozen for widgets added during playback | The refresh ticker only started on player events | Source; test `placingAWidgetRepublishesTheCurrentState` |
| 10 | Double tap on the record could break the cover transition | The delayed "settle" render checked only the cover flag, so an earlier tap's settle could interrupt a newer transition; ordinary refreshes could also replace a running transition layout | Source; harness test |
| 11 | Tapping an empty record widget did nothing | The provider called `startActivity` from a broadcast (blocked background activity start on Android 10+) | Source |
| 12 | Uncaught exceptions in widget coroutines could crash Nana | Provider and receiver coroutines had no exception handler; `finish()` and diagnostics writes could throw | Found by the full suite (exception leaking into the next test) |

## Suspected (not reproducible here)

| Suspect | Why it matters | What 0.9.3 does |
|---|---|---|
| Large RemoteViews payloads | 0.9.2 sent ≈2.8 MB of bitmaps per record update (≈4 MB during transitions) at typical phone density (estimate from its sizes). Launchers or binder transactions may reject large updates, leaving the widget on its old or initial layout | Measured payloads at 4×4 on a high-density screen: record 664 KB, cover 625 KB, transition 931 KB, Dark Player 642 KB. Hard budget 1.3 MB per update, then reduced quality, then a static fallback |
| Host-side animation support | Some launchers may not run ViewFlipper or layout animations in widgets | Playback never depends on animation; reduced quality and fallback layouts carry no motion |
| Ruled out | Obsolete `app.luma` strings in runtime code; missing receivers or resources after R8 | Searched source; verified the release APK manifest and resource table |

## Fixes

- **Commands.** Widget buttons send explicit PLAY / PAUSE / NEXT / PREVIOUS / LIKE / UNLIKE / TOGGLE_COVER intents to Nana's own non-exported `WidgetActionReceiver`. A `MediaController` bound to `PlaybackService`'s `SessionToken` (main looper) runs them on the session's single player and fading player. It waits for the connection; on a cold start, `play()` on an empty player triggers Media3's `onPlaybackResumption` from the saved queue. The binding is held until a play actually starts, then released after 4 s idle. Commands are serialized; play and pause are explicit and idempotent; previous and next respect shuffle, repeat and queue ends. `MediaButtonReceiver` remains declared for lock-screen, Bluetooth and headset resumption.
- **Likes** are explicit like or unlike for the track the widget showed, validated against the current track (stale intents are ignored), using a new idempotent `LibraryRepository.setLike`.
- **Rendering** is FULL → REDUCED → static fallback. Each update counts its bitmaps against a budget. The record card is now a drawable rather than a bitmap; the shadow is small; art is capped at 400 px (340 px in transitions). All failures are recorded. The new loading layout shows Nana's mark; the fallback layout has title, artist, previous, play/pause, next and open, and no bitmaps.
- **State pipeline** is a `StateFlow` with `collectLatest`: serialized, latest wins, obsolete artwork work cancelled. An empty queue clears the widgets; the final paused state is written after the collector stops; widget add or resize republishes and starts refreshes.
- **Record view:** a per-widget generation counter for cover toggles; refreshes skip a widget mid-transition; state is cleared on delete.
- **PendingIntents:** explicit components, `FLAG_IMMUTABLE | FLAG_UPDATE_CURRENT`, request codes unique per widget and action (and per track for likes), direct activity PendingIntents for Open Now Playing (`singleTop`, `onNewIntent` handled). `goAsync()` is always finished, including after failure and timeout.
- **Diagnostics:** Settings › Widgets › Diagnostics shows installed counts, last update, last action, playback service status and last error, with Refresh all widgets and Share widget diagnostics. The log is local, 200 lines, with paths, URIs and emails scrubbed and no titles or account data.

## Executed tests (JVM)

- `WidgetCommandTest` (7): the production executor against a real MediaSession and ExoPlayer: next and previous (including at 30 s), 3 rapid presses → 3 skips, edges and repeat-all, explicit play and pause, pause kept across skips, empty player → `onPlaybackResumption`, unreachable service fails cleanly.
- `PlaybackServiceTest` (+3): commands run on PlaybackService's own session; stopping the service leaves the widgets paused on the same song; an empty queue clears them.
- `WidgetHostHarnessTest` (7), through Robolectric's AppWidget host with real providers, PendingIntents and RemoteViews inflate/re-apply: widgets never blank; every button once; like, unlike and stale like; per-widget cover with an uninterruptible transition and double taps; resize to a rectangle stays square; delete one and the others keep working; empty queue; forced failures → reduced, then static fallback that still controls playback; spinning record re-applied (not re-inflated) on refresh.
- `WidgetPipelineTest` (5): first snapshot kept, empty queue, final paused wins, newer track beats a slow lookup, widget-added republish.
- `WidgetCompatibilityTest`: every widget layout (including 12 transitions, loading, fallback, previews) through `RemoteViews.apply` and `reapply` on API 26, 28, 30, 31, 33, 34; payload budget at 4×4 xxxhdpi.
- Full suite: 252 tests pass; lint 0 errors; `assembleRelease` verified (see the delivery notes).

## Not executed (needs a phone)

Real launchers (Pixel Launcher, One UI Home, HyperOS and others); Android 15–16 (no Robolectric runtime for them here); reboot; ordinary process death on a device; real foreground-service behaviour of a cold play from a widget; Bluetooth and lock-screen interplay; battery measurements; installation over 0.9.2 on hardware; real screen recordings.

## If a widget still fails: collecting diagnostics

1. Open Nana › Settings › Widgets, scroll to **Diagnostics**.
2. Tap **Refresh all widgets**, then reproduce the problem once (tap the button that fails).
3. Tap **Share widget diagnostics** and send the text. It includes Android version, device model, launcher package, widget counts, the last update, action, service and error, and the last 200 log lines. It contains no song titles, file paths or account data.
4. Mention whether it happened after a reboot, after Force Stop (Android blocks widget actions until Nana is opened once after Force Stop; that is expected), or after the app was in the background for a while.
