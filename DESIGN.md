# Nana design notes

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


# 0.4.0: Liquid Glass tab bar and vinyl Now Playing

Sources: [Liquid Glass tab bar and navigation bar](https://liquidglassdesign.com/blog/liquid-glass-tab-bar),
Apple HIG [Tab bars](https://developer.apple.com/design/human-interface-guidelines/tab-bars) and
[Toolbars](https://developer.apple.com/design/human-interface-guidelines/toolbars). SwiftUI's `TabView`,
`tabViewBottomAccessory`, `tabBarMinimizeBehavior` and `Tab(role: .search)` don't exist on Android; their behaviour
is rebuilt in Compose (`ui/components/Dock.kt`). This is not Apple's renderer.

| Source | Nana |
| --- | --- |
| Tabs float on one glass capsule; a search tab sits alone on its own glass at the trailing end | Home, My Music, Settings on one capsule; Search on a circle. `placeRelative` puts it at the trailing end in RTL too. |
| Bottom accessory (Music's MiniPlayer) above the bar | Mini-player capsule above the bar while a track is loaded; absent otherwise (no empty slot). |
| Minimize on scroll down; tap a tab or scroll to the top to restore; accessory moves inline | Nested-scroll direction with 28 dp / 20 dp thresholds. Minimized: selected tab icon, inline accessory (cover + play/pause), Search circle. Scroll up, overscroll at the top, or tap the collapsed tab restores. |
| Groups of controls share one piece of glass | The three pieces are one glass container: one Haze area whose shape is the union of the pieces, so the backdrop is captured once and blurred once. |
| Concentric corners | Every piece is a capsule (radius = height / 2); the selection lens is inset 4 dp with radius = piece radius − 4. |
| Tabs navigate; actions go in toolbars | Shuffle and sort stay in screen toolbars. No More tab. |
| Keep the bar visible in deeper screens; modals may cover it | Album, artist, playlist and collection details keep the bar; only Now Playing covers it. |
| Don't hide or disable empty tabs | Unchanged: empty sections explain themselves. |
| Monochrome bar over colourful content; minimal tints | Ice-white icons and labels; blue #86BDFF only on the selected tab. Violet ambience removed from the dock. |
| One-word labels, filled icons | Home / My Music / Settings under filled rounded icons. ("My Music" keeps the app's existing section name.) |
| Avoid an oversized loupe | The lens is a quiet, slightly clearer fill with a hairline rim, inside the capsule. |

Motion: one interruptible no-bounce spring (stiffness 420) drives every rect from a single progress value, read only in
layout and draw, so animating never recomposes. Blur radius never animates. With Remove animations or Reduce motion,
the dock does a 160 ms fade-through instead. Bottom padding always reserves the expanded height, so the list never
re-lays out when the bar minimizes.

Legibility: the glass tint is 85 % opaque (was 80 %), so the blue selected label stays at 4.5:1 or more over the
brightest blurred patch of every bundled cover; `GlassContrastTest` checks text (4.5:1) and icons (3:1) over white,
black and busy covers in both live-blur and fallback modes. The existing scroll-edge gradient stays.

## Now Playing

Composition after a vinyl player shot (style inspiration only; none of its brand, logo or red-orange palette).
Flat and matte on #05070D: no glass, gradients, glow or artwork wash. JetBrains Mono (OFL, bundled) for the wordmark,
source button, title, artist and times, with tabular figures; the rest of the app keeps Plus Jakarta Sans.

- Header: 48 dp collapse control, centred `nana` wordmark with an original mark (a tiny white ring with a blue label).
- Source row: outlined 1 dp ice-white rectangle (6 dp radius) saying what is playing (playlist, Liked songs, All songs,
  album, artist, else Queue, derived from the queue so it survives a restore), a rule and a chevron cell that opens the
  queue sheet, then Search and overflow (Go to album, Go to artist, Add to playlist, Lyrics; Nana has no sleep timer).
- Share (title and artist only) above the record.
- Record: white disc, 82 % of the width, capped at 380 dp, taking the leftover height so it shrinks first on short
  screens. Grooves are built once per size with `drawWithCache` and recorded into the disc layer; the disc and label
  rotate through `graphicsLayer.rotationZ` from a float state (200°/s ≈ 33⅓ rpm, eased in and out), only while
  RESUMED and never with Reduce motion. Label = the track's cover cropped to a circle (34 %); without artwork, a blue
  label with title and artist in tiny mono; a dark spindle hole either way.
- Transition: the mini-player cover is the shared element that grows into the label (280 ms), then the disc fades and
  scales in around it and the controls rise; Back reverses it.
- Track row, 2 dp seek line with a 2 × 12 dp tick and 48 dp target (same scrubbing contract as before), plain
  transport glyphs (64/80/64 dp targets), utility row: repeat (off/all/one, announced), output switcher, shuffle, queue.
