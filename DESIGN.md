# Nana 0.3.0: design notes

Apple's [Liquid Glass](https://developer.apple.com/documentation/technologyoverviews/liquid-glass) and
[Adopting Liquid Glass](https://developer.apple.com/documentation/technologyoverviews/adopting-liquid-glass) guidance,
interpreted for Android in Compose. Apple's APIs don't exist on Android; this is not Apple's renderer.

| Apple principle | Nana implementation |
| --- | --- |
| Glass is a distinct functional layer above content | One floating **playback dock** (mini-player + tabs). Lists, cards and Now Playing content stay matte. |
| Avoid overusing glass; don't layer glass on glass | The two stacked pills of 0.2.0 are now one container: one backdrop capture instead of two. Queue and Settings stay opaque. |
| Group related controls | Mini-player and tabs share one shape, separated by a hairline. |
| Concentric shapes | Dock radius 30 dp with 8 dp insets: 44 dp cover and 40 dp tab capsule (radii 22 and 20). |
| Keep controls legible as content scrolls beneath (scroll edge effect) | A static midnight gradient under the dock; contrast over a white cover is covered by `GlassContrastTest`. |
| Respect reduced transparency and motion | Existing Glass and Reduce motion switches, plus system Remove animations; opaque fallback has identical layout. |
| Fluid transitions show where things come from | Only one signature transition: the cover travels from the dock into Now Playing. The mini-player slot keeps its height, so the dock doesn't resize mid-transition. |
| Judicious colour in controls | Blue only for play/pause, seek thumb and the selected tab; violet only as ambient light. |

## Subtraction pass

- Boxed DEMO badges removed: rows say "Demo · artist", Now Playing says "Demo". The feature card's copy already says it is sample music.
- Violet overlay on the feature card artwork removed: covers keep their own colours.

## Performance

- Fewer blurred regions: one dock instead of two glass pills.
- Fixed-size artwork requests for list rows and the mini-player (`sizeHint`), so cached covers don't wait for layout.
- Device benchmarks: `:benchmark` module (Macrobenchmark, `FrameTimingMetric`, `StartupTimingMetric`, glass on and off)
  and a Baseline Profile generator. See README. They have not been run: no device is available where this was built.
