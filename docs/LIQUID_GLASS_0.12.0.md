# Nana 0.12.0: Liquid Glass player motion

Built from scratch on 0.11.0. versionCode 17 (16 was used by a withdrawn build).

## Glass route
Own AGSL shader, `ui/glass/LiquidGlass.kt`. No library.

| Option | Licence | Why not / why |
|---|---|---|
| Haze 0.7.3 (used until 0.11.0) | Apache 2.0 | Blurs and tints only, no refraction. Removed. |
| Kyant `backdrop` 2.0.2 | Apache 2.0 | Needs Compose 1.13 and Kotlin 2.4; Nana uses Compose 1.7 and Kotlin 2.0. |
| **Own AGSL + Compose GraphicsLayer** | Nana | Chosen. The whole APK is 9,995 bytes larger than 0.11.0, all changes included. |

The optics (signed distance fields, smooth minimum, curved bezel, dispersion, rim light) follow Liquid Glass Studio (iyinchao, MIT); press swell, lean and tap ring follow Vaso (huozhi, MIT) and Glass HQ (MIT). The code is new.

| Android | Look |
|---|---|
| 13 and later | Refraction, dispersion, directional rim light, capsule and dock flow together like a drop |
| 12 | Blur, tint, drawn rim. No refraction, no drop |
| 8 to 11 | Tinted surface, rim, soft shadow. No blur |
| Glass off, or Android's "Reduce blur effects" | Opaque surface, same shapes and motion |

If a phone's driver refuses the shader, it gets the Android 12 look. Glass is on by default with a declared performance class of Android 12 or later, or on Android 13+ with about 6 GB of memory; before, only the first rule applied.

The glass limits the brightness behind text (`GlassTone`), per pixel, instead of a fixed 85 % black tint. The selected tab's accent is lightened just enough for 4.5:1.

## Motion
`ui/player/PlayerMotion.kt` holds one `progress` and all springs and thresholds (`MotionSpec`).

| | Damping | Stiffness | Measured |
|---|---|---|---|
| Open | 0.84 | 360 | settles in 515 ms, cover overshoots 1.5 %, text 0 |
| Close | 0.90 | 440 | settles in 446 ms, 0.15 % |
| Controls | 0.80 | | arrive 25 ms apart |
| Tab lens / its tail | 0.82 / 0.78 | 420 / 260 | stretches up to 55 % of a tab |

The numbers in the brief were kept: the reference demos ran at about 4 frames per second in the software browser here, too slow to time them, and no iPhone recording was available. Shapes were compared, timing was not.

Drags that start on the cover or the seek bar keep their own gestures. Lyrics and queue are now panels inside the player instead of bottom sheets.

Fixed on the way: empty areas of Now Playing let touches through to the list behind it (also in 0.11.0).

## Recompositions
First frame / all later frames, same test on both versions (`PlayerMotionPerfTest`, JVM, not device frame time):

| Journey | 0.11.0 body | 0.11.0 background | 0.12.0 body | 0.12.0 background |
|---|---|---|---|---|
| Open, 30 frames | 1 / 3 | 1 / 3 | 1 / 0 | 1 / 0 |
| Drag, 40 events | 1 / 0 | 1 / 0 | 0 / 0 | 0 / 0 |
| Fling close | 1 / 1 | 1 / 1 | 0 / 0 | 0 / 0 |
| Interrupted open | 1 / 3 | 1 / 3 | 1 / 0 | 1 / 0 |

Seek bar, dock and screen frame: 0 later recompositions in both. 0.11.0 had no drag or fling, so there the test closes with Back.

**Not met literally:** "no allocation per frame". Shaders, blur, brushes and arrays are reused, but Android needs a new small RenderEffect object when uniforms change, and Compose a new outline when the card's shape changes.

## Tests
- `./gradlew :app:testDebugUnitTest` (set `NANA_PARTY_DEV`). `PlayerFilmTest` only runs with `-Dnana.film=1`, one test per run.
- `./gradlew :app:testDebugUnitTest --tests app.Nana.WidgetMotionTest -Pnana.robolectric=4.13`: the widget spin test needs the older Robolectric clock.
- The shader is drawn by Android 15's own renderer on a CPU (Robolectric 4.16.1, SDK 35). Android 13 and 14 fall back to frosted glass there, so liquid glass on those versions is untested.
- On a phone: `glassPlayerOpenClose`, `glassPlayerDragDismiss`, `glassPlayerLyrics` in `:benchmark`.
