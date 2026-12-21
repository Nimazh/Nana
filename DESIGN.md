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


# 0.5.0: simple player, black & red, themes, smoothness

## Now Playing
After a quiet reference player (layout only; no Spotify branding, green or icons). Flat: no glass, gradient, glow or
rotation. Top bar (Close chevron, centred "playing from" label, Queue), one square cover (8 dp radius, full content
width, capped at 420 dp), title/artist with heart and overflow (Go to album, Go to artist, Add to playlist; Nana has no
sleep timer), thin seek bar with a round white thumb that grows while dragging, transport (repeat · previous · white
play disc with a black glyph · next · shuffle; repeat/shuffle state shown by accent and a dot, and announced), and a
bottom row (Share · Lyrics · Add to playlist). Lyrics is greyed out with a spoken and visible explanation when a song
has none. Cover + controls are one centred group: controls are measured first and the cover gets the remaining height,
so it shrinks first on short screens or with large text. The whole player is capped at 468 dp wide, so on tablets
cover, text and controls share one left edge. The vinyl, its rotation, the mono font and the source box are gone.

## Palette
One immutable `NanaPalette` through `LocalPalette` (composition reads) and `LocalPaletteState` (draw-phase reads for
screen backgrounds). Black #000000 (AMOLED) or Dark gray #121212; raised #121212/#1E1E1E, sheets #1A1A1A/#242424,
hairlines 8 % white; text #FFFFFF, secondary #A7A7A7, disabled 40 % white. Accent presets: Red #FF3B47 (default),
Crimson, Coral, Amber, Blue, Violet, plus Custom hue. `legible()` raises lightness until the accent reaches 4.5:1 on
the lightest surface it sits on; content on the accent is black or white by contrast. The glass tab bar uses a neutral
smoked-black tint; only the selected icon carries the accent (labels stay white). Material's color scheme follows only
the background, so an accent change never invalidates Material's static CompositionLocal.

## Smoothness: what changed and why
1. The 0.4.0 APK people installed was a debug build: `debuggable=true`, no R8, about 67 MB of dex, no Baseline Profile.
   Debuggable Compose apps run markedly slower. 0.5.0 ships a release-like build (R8 shrinking and optimisation,
   not debuggable, same signing key) as the primary APK.
2. Baseline Profile: library profiles plus a hand-written app wildcard (no device to record one); obfuscation is off so
   the wildcard matches all app classes after R8 (1,503 app rules, 11,078 total in the packaged binary profile).
3. Live blur: the backdrop was recorded every frame even with glass switched off. It is now recorded only when blur is
   actually on. Unset glass defaults to off unless the phone declares a media performance class (Android 12+, not
   low-RAM). Blur radius never animates.
4. Screens under a fully open Now Playing are no longer drawn (no full-screen overdraw or blur pass behind it).
5. The vinyl's per-frame rotation is gone; Now Playing does no per-frame work while playing.
6. Refresh rate: on touch, `RefreshRateBooster` asks for the display's highest mode at the current resolution and
   releases the preference 2.5 s after the last touch, so idle screens can drop back.
7. Hidden Performance overlay (Settings > About, tap the version 7 times): JankStats per screen/dock state and the
   current refresh rate. No JankStats exists while it is off.

None of this is verified on a device yet: no phone or emulator was available where it was built.


# 0.6.0: complete Settings, Tracks tab, artwork gradient

## SamsungMusicPort as a checklist only
SamsungMusicPort's Update.md and README were read as a list of what a complete local player offers. Nothing was copied,
decompiled or adapted (no smali, resources, icons, strings or layouts; AyraMusic was not used). Everything below is
written from scratch with Android and Media3 APIs.

| Update.md item | Nana 0.6.0 |
|---|---|
| Player speed | Playback > Speed and pitch (Media3 PlaybackParameters, 0.5–2×, reset) |
| Crossfade | Not offered: two coordinated players can't be made glitch-free yet. Fade on play/pause and Fade when skipping instead. Gapless is Media3's default |
| Skip fade track | Playback > Fade when skipping (ForwardingPlayer volume ramps, for every controller) |
| Smart volume | Playback > Volume normalization (ReplayGain track/album; attenuates only, never clips; untagged files unchanged) |
| Equalizer | Sound > built-in Equalizer (device bands) with presets and bass boost, bound to the audio session; Open system equalizer |
| A2DP / Bluetooth fixes | Playback > Pause when headphones disconnect (Media3 becoming-noisy), Resume when Bluetooth reconnects (AudioDeviceCallback, no permission) |
| Lock-screen controls, notification UI | Lock screen and notification: artwork from files, extra buttons (Like, Shuffle, Repeat) as Media3 session commands |
| SD card / OTG detection | Library > Storage (MediaStore volumes, per-volume switch) |
| Hiding music | Library > Folders (per-folder switch) and Ignore songs shorter than |
| Lyric sync with same-named .lrc | Lyrics > Lyrics folder (auto-load), Sync offset, Text size |
| Material You colour | Appearance > Material You colors (Android 12+) |
| True dark mode; OEM force dark disabled | Black (AMOLED) background; android:forceDarkAllowed=false |
| Settings detail screens under the status bar | Every detail screen pads for the status bar |
| Crash logger and debug logger | Diagnostics > Crash log (on), Debug log (off), Share log |
| FLAC embedded date | Year comes from MediaStore and is a Tracks sort |

Left out, as the brief says: Spotify/Melon, Kakao/Samsung accounts, update servers and Check update, Galaxy Wearable and
Buds, DLNA/AllShare, launcher name. Also left out: widgets, tag editing, ringtone setting, "UHQ" upscaling, screen-off
music (Samsung features, not settings). Nana stays offline: no INTERNET permission.

## Settings
Main list: You, then Listening (Playback, Sound and equalizer, Lyrics), Library (Library, Backup and data), Look
(Appearance, Lock screen and notification), App (Diagnostics, About). Each row has a one-line summary of the current
values. Detail screens are `SettingsDetail(page)`; all controls write DataStore (`luma_prefs`) and apply live: the
playback service collects the preferences and applies speed, pitch, skip silence, audio focus, noisy handling, fades,
ReplayGain, equalizer and notification buttons without recreating the player.

Audio focus "Pause" uses Media3's speech content type, the supported way to make ExoPlayer pause instead of duck for short
interruptions. Resume on Bluetooth only acts after a pause caused by a disconnect, within 30 minutes, while the service is
alive.

## Tracks
`sortTracksBy` (pure, off the main thread via produceState + Dispatchers.Default): 11 sorts, each ascending/descending,
persisted. Titles: leading "The" ignored, Latin via java.text.Collator (English, case/accent-insensitive), Persian letters
mapped to Persian alphabet order first (collator tailorings for Arabic script differ by Android version), Arabic letter
variants, diacritics and ZWNJ folded. Rows reuse MediaRow; row callbacks go through one handler, so player events only
recompose the rows whose state changed. Fast scroller reads scroll position in layout/draw.

## Now Playing backdrop
Palette from a ≈96 px decode, cached by artwork. `NowPlayingGradient.legibleTone` caps saturation and darkens each tone
until white and #A7A7A7 both reach 4.5:1; the vertical gradient runs from that tone to the background at 65 %, plus a
faint corner glow. Colours are Animatables read only in `drawBehind`: a 400 ms cross-fade redraws without recomposing.

## Schema
Room v2 adds `dateModified, year, trackNumber, folder, volume` to `tracks` (MIGRATION_1_2, ALTER TABLE with defaults).


# 0.7.0: home-screen widget

Glance (`androidx.glance:glance-appwidget` 1.1.1, the stable line matching Compose 1.7 / AGP 8.6) renders a 2×2 record
widget, a 4×2 wide layout with previous / play-pause / next, and a one-row layout (SizeMode.Responsive).

- **Source of truth:** PlaybackService → `WidgetUpdater` on media-session events (track change, play/pause, seek, queue,
  metadata, errors), throttled to one update per 300 ms, plus a progress refresh every 30 s only while playing and
  only if a widget is placed. A final paused snapshot is written when the service stops. State lives in the widget's own
  DataStore (`nana_widget`), never in `luma_prefs`; no Room change.
- **Time:** a real `Chronometer` (AndroidRemoteViews) with base = elapsedRealtime − position, running only while
  playing, so it ticks without widget updates. Snapshots taken before a reboot (elapsedRealtime restarted) show paused.
- **Record:** one bitmap rendered off the main thread per artwork (≤ 360 px; circular crop, darker rim, faint grooves,
  grey spindle hub, soft shadow), already cut by the top edge, cached in memory and as a PNG in cacheDir/widget.
  Only one of record / full cover is attached at a time, keeping the RemoteViews well under the binder limit.
- **Actions:** media-button broadcasts to Media3's MediaButtonReceiver (works with Nana closed; playback resumption
  after reboot via the existing onPlaybackResumption); record tap toggles Cover view (per widget id, persisted);
  text tap opens Now Playing (singleTop, one task).
- **Previews:** static previewImage (a render of the real widget), previewLayout on Android 12+, and a generated
  preview on Android 15+ via AppWidgetManager.setWidgetPreview with GlanceRemoteViews (once per app version).


# 0.8.0: two square widgets

**Nana — Dark Player** and **Nana — Spinning Record**, both native RemoteViews (Glance removed: precise control of layout
identity, which decides whether the launcher re-applies or re-inflates, and of ViewFlipper/animation XML). The record widget
keeps the 0.7.0 receiver class (`NanaWidgetReceiver`) so placed widgets survive; state stays in `nana_widget`.

**Square:** every update gives the launcher one RemoteViews per reported size (Android 12+ sized RemoteViews; older:
portrait/landscape) with padding that leaves a centred square of side min(w, h); proportions come from layout weights,
artwork/card/progress are bitmaps at the square's size (≤ 560 px, shared across size variants), text sizes are set from
the side. Provider info: 2×2 default, min 110 dp both ways (no 2×1), resizable to 4×4.

**Spinning Record motion (Android 12+, host-side):**
- *Spin:* the disc is an exact-size S×S view whose top sits 54.7 % of S above the widget (setViewLayoutWidth/Height/Margin),
  clipped by the rounded square's outline. A ViewFlipper (autoStart, 3 360 ms) holds two ImageViews with the same bitmap
  (sent once); each enters with a 0→360° rotation over 3 360 ms (107 °/s, clockwise), so the launcher turns the record
  continuously without any updates. The first cycle runs as a layout animation.
- *Angle continuity:* the disc bitmap is pre-rotated to where the record should be when the launcher inflates a new
  layout; same-layout updates only re-apply, so the running animation never restarts. Pause → a spin-down layout (24°,
  decelerate). Resume → spin from the paused angle.
- *Record → cover:* tapping inflates one of 12 transition layouts (remaining turn to upright in 30° steps): the disc slows to
  upright (decelerate), descends to the centre (decelerate 2.5, the reference's fast-then-settle curve) over the stationary
  text, then the same-scale cover's corners fill in, which reads as the circle growing into the rounded square; hub and shadow
  fade. After ~1.4 s the plain cover layout replaces it so later updates never replay it. Reverse: the cover's corners fade,
  then the circle rises back; text reappears.
- *Android 8–11 / battery saver / animations off / reduce motion:* still record (pre-cut bitmap), cover fades in.
- Verified on the JVM by running the layouts through Android's view-animation framework frame by frame (WidgetMotionTest);
  not yet on a launcher.

**Updates:** media-session events (track, play/pause, seek, queue, metadata, speed, error, like), throttled 300 ms;
while playing and the screen is on, a re-apply every duration/150 (4–15 s) moves the progress lines; Chronometers tick the
time; at speeds ≠ 1× the time is refreshed each second instead.


# 0.9.0: profile, optional Google sign-in, swipes

- **Profile** (`profile/`, `ui/screens/ProfileScreen.kt`): `ProfileStore` in no-backup storage, keyed `guest` or `u:<Firebase UID>`;
  `AvatarChoice` = Preset(stable id) / Photo(private file) / Google / None; explicit choices beat the Google default; a guest
  never shows a Google photo. The 12 supplied WebP avatars are referenced from an explicit catalog (`Avatars`). Personal photos:
  Photo Picker (document picker fallback) → bounded decode + EXIF orientation off the main thread → circular cropper
  (pinch/drag/reset) → metadata-free 512×512 JPEG via temp file + rename; old file deleted only after the switch.
- **Sign in with Google** (`auth/AuthGateway.kt`): Credential Manager `GetSignInWithGoogleOption` → `GoogleIdTokenCredential`
  → `GoogleAuthProvider` → Firebase. State comes only from Firebase Auth; without `app/google-services.json` it is
  `Unavailable(NOT_CONFIGURED)` and nothing pretends to sign in. Sign out also clears Credential Manager state. Setup:
  `docs/FIREBASE_SETUP.md`. Network access is for sign-in and the optional Google photo only.
- **Track swipes** (`ui/components/TrackSwipe.kt`): Now Playing cover and mini-player; draw-phase offset; neighbours from
  Media3 (`previousMediaItemIndex`/`nextMediaItemIndex`); commit once at 25 % or a fling via `seekToNext/PreviousMediaItem`;
  the slide hands over when Media3 confirms the transition; stale gestures cancel.
- **Tab pager** (`LumaRoot.Screens`): HorizontalPager over Home/Tracks/My Music/Settings, saveable state per tab, the dock
  lens reads the pager position (`LocalTabPagerPosition`), taps and swipes meet in `selectTab`; paging is disabled behind
  Now Playing, sheets and dialogs; nested horizontal scrollers keep their gestures.
