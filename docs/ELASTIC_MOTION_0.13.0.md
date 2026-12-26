# Nana 0.13.0 (18): motion, lyrics and performance report

**Not run on a phone. 120 FPS, jank, GPU time, battery and audio stability are unverified.** Everything below was measured on a computer (Robolectric) and is not device frame timing.

## Motion (sampled from the running app in simulation)
| | Result |
|---|---|
| Opening spring | damping 0.68, stiffness 380 |
| Cover overshoot | 3.6 %, then back to 0.997 and 1.0 |
| Surface rebound | 5.9 dp, calm after about 496 ms |
| Closing spring | damping 0.72, stiffness 460 |
| Landing | 6.0 dp dip, 2.7 % compression, calm after about 368 ms |

The spring may swing past its ends; layout, clipping and opacity use a separate 0 to 1 value, so no gap opens at the screen edges.

## Lyrics
- Lines wake at their own timestamp from a playback clock. No polling every frame.
- Activation in a test on this computer: 2.4 to 2.6 ms late on average, 5.3 ms at worst (0.75x, 1x, 1.5x). Bluetooth delay is not included.
- The sung line rests at 42 % of the lyrics area; a new line settles in about 320 ms.
- Word-by-word highlighting only for .lrc files with real word stamps.

## Before and after, same journeys on 0.12.0 and 0.13.0
Later redraws of the lists behind the player, and memory allocated per frame on the JVM:

| Journey | Redraws 0.12 | Redraws 0.13 | KB/frame 0.12 | KB/frame 0.13 |
|---|---|---|---|---|
| open | 33 | 0 | 84 | 89 |
| drag | 35 | 0 | 13 | 17 |
| lyricsOpen | 0 | 0 | 43 | 102 |
| lyricsNextLine | 0 | 0 | 8 | 13 |
| lyricsPlayingSameLine | 0 | 0 | 2 | 3 |
| lyricsSeekBack | 0 | 0 | 4 | 13 |
| lyricsToQueue | 0 | 0 | 75 | 93 |
| flingClose | 32 | 0 | 23 | 27 |
| interruptedOpen | 34 | 0 | 23 | 22 |

Player body, seek bar, background, dock and screen frame: 0 recompositions after the first frame in every journey.

**Regression:** allocations per frame went up where the 0.13 number is higher, mostly when lyrics open. The new lyrics draw more. The effect on a phone is unknown.

## Protection for slower phones
After each player motion the app looks at Android's own frame timings. After two bad ones it first drops dispersion and some blur, then more blur. It never changes in the middle of a motion.

## Measuring on a phone
- Quick: Settings > About, tap the version seven times, use the app, then "Share measurements" (P50 to P99, late frames, refresh rate, model).
- Full: `./gradlew :benchmark:connectedBenchmarkAndroidTest` with a phone attached. The new journeys start with `elastic`, `lyrics` and `queue`. They compile but have not been run.

## Checks
417 tests, 0 failures. 22 are skipped in the normal run: 21 only record films, 1 widget timing test passed in its own run. Lint: 0 errors. APK: app.Nana, versionCode 18, not debuggable, same signing certificate and permissions as 0.12.0.

## Limits
- Spring feel, haptics, real GPU and 60/90/120 Hz behaviour need a phone.
- Liquid glass on Android 13 and 14 could not be drawn here, only on 15.
- Dragging from the cover changes the song and does not close the player.
- The reference sites were studied for 0.12.0 and not timed again.
