# Android look overhaul: implementation plan

The first UI pass (branch `ui-pass`) made the app consistent, but on a phone it still looks pale. This plan takes the visual language from two references, BitChord and the ytm-rs website, and applies it screen by screen.

## 0. Done before the overhaul (branch `ui-pass`)

These behaviour fixes came first, because the phases below restyle the screens they touch:

- **Endless scrolling:** Home loads its next shelves, and playlists their next songs, when the list is four items from the end. The "Load more" button is gone; a failed page still shows a retry row.
- **Account moved into Settings:** the Account tab is gone and the bottom bar is Home · Search · Library. An avatar button (the account photo, or a person icon) at the top right of Home and Library opens Settings, which starts with an account card: sign in or out, and channel switching when there's more than one channel.
- **Search reworked:**
  - a pill search field with clear and Recognize (microphone) buttons, focused when the tab opens empty
  - recent searches, kept on the phone, with remove and Clear
  - suggestion rows with an arrow that fills in the query without searching
  - filter chips for the result kinds found, with All showing four of each plus "Show all"
  - Back from results returns to the search box

## Status

All eight phases are built on branch `ui-pass`, one commit per phase (`Overhaul phase 1` … `Overhaul phase 8`). Differences from the plan below:

- **Inter Tight isn't bundled.** Display text uses the desktop's own Inter ExtraBold with tight tracking (−2 to −3.5%), which keeps the APK smaller and matches the desktop.
- **Word-level karaoke is still to do.** `ytm-ffi`'s `LyricsLine` carries line timings only; word timings need an FFI change first, then a port of `crates/ytm-desktop/src/ui/karaoke.rs`.
- **Search's Browse tiles are quick searches** (Bollywood, Chill, Workout…), not Home's mood chips, which are Home-feed filters rather than destinations.
- **No Subscribe button on artist pages yet.** `subscribe` is in the FFI, but the artist page doesn't carry the channel ID it needs.
- **Haze 1.7.2** (the newest cached release), not 1.3.1.

## 1. Why it looks pale today

Seen in screenshots from a phone (Home, an album, the mini player, Now Playing, lyrics):

| Problem | Where it shows |
|---|---|
| **Every page is the same flat near-black.** Only Now Playing uses the cover's colour; Home, albums and Library never do. | All pages |
| **The accent only reaches tiny things**: a nav label, a text button, a slider. Its containers are 22–28% washes over black, which read as muddy grey-brown. | Nav indicator, chips, queue highlight |
| **Stock Material components**: outlined chips, a tonal nav bar, a square mini player strip, a thumb-and-track slider. | Home chips, bottom bar, Now Playing |
| **Default Roboto everywhere**, with no display face and normal tracking, so headings lack punch. | "Home", section titles, song titles |
| **Nothing floats or glows.** The bars are opaque slabs, buttons have no shadow or glow, and content never scrolls under frosted glass. | Bottom bar, mini player, top of pages |
| **Blank grey boxes while loading** instead of placeholders that hint at the content. | Home shelves, covers |
| **Now Playing's backdrop is a 55% blur under a dark gradient**, which turns most covers into the same murky brown. | Now Playing |
| **Very little motion.** Nothing scales when pressed, nothing transitions between the mini player and Now Playing, and there are no haptics. | Everywhere |

## 2. What the references do

### ytm-rs website (`site/styles.css`)
- **Warm** near-black (`#0b0707`, `#120b0b`) rather than neutral or blue-grey. Ink is warm off-white `#f6efe9`, with secondary `#c9bcb3`.
- Colour comes from **glows**: red/amber/pink radial light behind the hero, and coloured shadows under buttons (`0 10px 30px -10px rgba(255,60,60,.6)`).
- **Primary button: a solid white pill** with dark text and a coloured glow. **Ghost button: a frosted glass pill** (`rgba(255,255,255,.04)`, a 16% hairline border, `backdrop-filter: blur`).
- Glass pills for chips, with a hairline border and blur.
- Type: **Inter Tight 800** for display, with tight tracking (−0.035em); Inter for body.
- 22 px radii, pill buttons, a press scale of 0.97, and easing `cubic-bezier(0.16, 1, 0.3, 1)`.
- Film grain overlay at 22% to keep large dark areas from looking flat.

### BitChord (`~/BitChord`, GPL-3.0 like ytm-rs, so code can be reused with attribution)
- **Liquid glass chrome**: a floating glass tab bar (`FloatingTabBar`, `GlassNavBar`) and a **floating pill mini player** sitting above it (`MiniPlayer.kt`: 56 dp tall, 40 dp art, radius = half the height). Blur via **Haze 1.3.1**, sampled at ⅓ resolution for performance (`OptimizedHaze.kt`).
- **Scroll edge blur** (`TopFadeBlur.kt`): content scrolling under the status bar is frosted, strongest at the top and easing out, with no tint. **Bottom fade scrim** (`BottomFadeScrim.kt`) under the bars.
- **Mesh gradient backdrop** for Now Playing (`MeshGradient.kt`, `ArtworkMeshBackdrop.kt`): four luminous blobs sampled from the cover, blurred into a mesh. They crossfade about 1.4 s on a song change, drift briefly, then **settle** to save battery.
- **Thin scrubber** (`ThinSlider.kt`): a hairline capsule with no thumb that thickens under the finger.
- **Per-page palette** (`ArtworkPalette.kt`): album, playlist and artist pages are tinted from their own cover, with a page tint, an accent legible on that tint, two text colours and a hairline, in both light and dark.
- **Squircle shapes** (`SquirclePillShape.kt`, `ContinuousCornerShape.kt`) instead of plain rounded rectangles.
- **Skeleton placeholders with a moving sheen** (`Skeletons.kt`), laid out to the real metrics so nothing jumps when data arrives.
- **Pill segmented control** (`PillSegmentedControl.kt`), plus iOS-style switches and menus.
- **Lyrics held mid-panel** (`LyricFocus.kt`, `SyncedLyricsPanel.kt`).
- **Shared-element movement** between the mini player's cover and Now Playing's artwork (`PlayerDock.kt`).

## 3. Direction

Combine the two: **the website's warm dark palette, white glow pills and display type, on BitChord's floating glass chrome and cover-driven colour.** The album art stays the source of colour, but it now *glows* (mesh backdrops, page tints, coloured shadows) instead of tinting small things.

Rules for every screen:
1. **Background:** warm black plus a glow or tint from the relevant cover. Never flat.
2. **Primary action:** a white pill with an accent-coloured glow. **Secondary:** a frosted glass pill. Icon actions: glass circles.
3. **Chrome floats:** tab bar and mini player as glass pills above the content, with a frosted scroll edge at the top.
4. **Display type** for headings (Inter Tight, heavy, tight tracking); Inter for everything else.
5. **Motion:** 0.97 press scale, eased transitions, a mini player ↔ Now Playing shared element, and light haptics on play, like and skip.

## 4. Phases

Each phase is one branch and one PR, and can be checked on the phone on its own. The order puts the foundations first, because every later phase uses them.

### Phase 1: Design foundations (tokens)
**Files:** `core-bridge/.../Dimens.kt` (becomes `design/Tokens.kt`), `app/.../YtmTheme.kt`, `res/font/`.
- **Palette v2:** warm base (`#0B0707` page, `#120B0B` raised, warm ink `#F6EFE9`/`#C9BCB3`/`#8F8079`), hairlines `rgba(255,236,225,.09/.16)`, glass fills `.035/.06`.
- **Accent v2:** keep the desktop's picker, and add a **vivid** variant (saturation +15%, for glows and fills) next to the readable one (for text and icons). Drop the 22–28% "container" washes that read as mud; containers become glass instead.
- **Typography:** bundle **Inter** and **Inter Tight** (OFL; variable fonts, about 300–400 KB). Display styles are 800 weight at −3% tracking; titles 600; body 400.
- **Shapes:** a `ContinuousCornerShape`/squircle at 22 dp for cards and art, a squircle pill for buttons and bars, 12 dp for small art.
- **Motion:** `EaseOutExpo`-like easing (0.16, 1, 0.3, 1), durations of 200/350/700 ms, a `Modifier.pressScale()` (0.97), and a `Haptics` helper.
- **Grain:** a tiny tiled noise texture as an optional overlay at 15–20% on large dark areas.

### Phase 2: Component kit
**New:** `core-bridge/.../design/` with:
- `GlowButton` (white pill, accent glow shadow), `GlassButton` (frosted pill, hairline), `GlassIconButton` (circle).
- `GlassChip` for moods and filters, with a solid white selected state and dark text.
- `PillSegmentedControl` (port of BitChord's) to replace Material segmented buttons.
- `ThinSlider` (port of BitChord's) for Now Playing and the EQ.
- `Skeleton` (rows, cards and covers with a moving sheen).
- `SectionHeader` (display title plus a "See all ›" glass chip).
- `CoverImage` (squircle, accent-tinted placeholder gradient while loading, crossfade in).
- Dependency: **Haze 1.3.1** (Apache-2.0) for blur, with the ⅓ input scale from BitChord's `OptimizedHaze`.

### Phase 3: App chrome
**Files:** `MainActivity.kt`, `PlayerScreen.kt` (mini player).
- **Floating glass tab bar:** a pill inset 12 dp from the edges, Haze blur of the page behind, and the selected tab as a white pill with dark icon and label. Replaces `NavigationBar`.
- **Floating pill mini player** 8 dp above the tab bar: 56 dp tall, 40 dp squircle art, glass with a faint accent tint, a progress hairline along the bottom curve, and swipe left/right to skip.
- **Top scroll-edge blur** under the status bar on every scrolling page; **bottom fade scrim** under the floating bars so content fades instead of being cut.
- Content scrolls *under* the bars (bottom padding = bar height plus inset).
- The Jam banner becomes a small glass pill inside the mini player.

### Phase 4: Home
**Files:** `feature-home/HomeScreen.kt`, `MusicUi.kt`.
- **Ambient glow header:** a large soft radial glow at the top of the page from the current or last song's accent, fading into the warm black, like the website hero.
- **Greeting heading** in display type ("Good evening"), with the account avatar as a glass circle on the right.
- **Glass mood chips**, with the selected one solid white.
- **Quick picks as a 4-row snapping grid** of song rows (YouTube Music style) instead of a plain list.
- Cards at 160 dp with 22 dp squircle art, a soft shadow and two-line titles. Artists are circles with centred names. Shelves snap to cards (BitChord's `ShelfRow`).
- Skeleton shelves while loading instead of blank boxes, including a skeleton shelf at the end while the next page loads (endless scrolling is already in place, see §0).
- The account avatar (§0) becomes a glass circle with a thin accent ring when signed in.
- The playing song's row shows a small animated equalizer instead of its art overlay.

### Phase 5: Album, playlist and artist pages
**Files:** `feature-collection/CollectionScreen.kt`, plus a new `PagePalette.kt` (port of BitChord's `ArtworkPalette`).
- **Page tint from its own cover:** the header bleeds under the status bar with the blurred cover, fading into a page colour derived from it, and the whole page stays slightly tinted.
- Large squircle cover with a coloured shadow (glow) in the cover's accent.
- Title in display type, subtitle in the page's secondary text.
- **Action row:** a white glow **Play** pill, a glass **Shuffle** pill, and glass circles for download, like/save and ⋯.
- Albums show track numbers instead of art on rows; the playing row is highlighted with the equalizer glyph.
- Artist page: a full-bleed hero image with the name over a bottom gradient, plus a "Subscribe" glass pill.

### Phase 6: Now Playing
**Files:** `PlayerScreen.kt`, a new `MeshBackdrop.kt` (port of BitChord's `MeshGradient`/`ArtworkMeshBackdrop`).
- **Mesh gradient backdrop** from the cover (four luminous blobs), crossfading about 1.4 s between songs, drifting briefly and then settling. Falls back to a static gradient below Android 12 or with reduce-motion on.
- Cover as a large squircle with a deep coloured shadow. It **shrinks slightly when paused** and springs back on play, Apple style.
- **Swipe the cover** left or right to skip.
- **ThinSlider** scrubber with no thumb.
- Controls in solid white glyphs: a large white circle play/pause with a dark glyph, and the rest at 80% white. Shuffle and repeat states show as a small accent dot under the icon instead of a colour change.
- A bottom **glass toolbar pill** for Lyrics · Up next · Jam · Speed/EQ.
- **Shared-element transition** from the mini player cover (Compose `SharedTransitionLayout`).
- The queue and options sheets become frosted glass panels over the player.

### Phase 7: Lyrics and the remaining screens
- **Lyrics:** full screen over the mesh backdrop (not a sheet). The sung line is held mid-panel; other lines are slightly blurred and dimmed; tap to seek. **Word-level karaoke**, ported from `crates/ytm-desktop/src/ui/karaoke.rs`, comes next as its own step.
- **Search:** restyle the §0 search page. The field becomes a glass pill that floats under the top scroll-edge blur, the filter chips become `GlassChip`s, and the top result gets a large card (cover, title, kind, Play pill). Filtered album, artist and playlist results switch from a sideways shelf to a 2-column grid. When the search is empty, show browse tiles (moods and genres from Home's chips) as coloured gradient tiles under the recent searches.
- **Library:** a 2-column grid of squircle tiles (Liked, Downloads and Spotify import as coloured gradient tiles), with a pill segmented control for Playlists / Albums / Artists.
- **Settings:** grouped glass cards with iOS-style rows and switches, and a pill segmented control for Theme. The account card (§0) becomes the header: a large avatar on the account's accent glow, name, channel picker as a pill menu, and Sign out as a glass pill.
- Dialogs and menus become frosted panels with 22 dp corners.

### Phase 8: Performance, accessibility and light mode
- Blur budget: Haze at ⅓ resolution, the mesh settles after drifting, and no blur while scrolling on low-end devices (check `ActivityManager.isLowRamDevice`).
- Fallbacks below Android 12 (no `RenderEffect`): translucent solid fills instead of blur.
- A **Reduce motion** setting (and respecting the system animator scale).
- Contrast checks on every accent-on-tint pair (WCAG 4.5:1 for text), and TalkBack labels on all new icon buttons.
- **Light theme:** a warm off-white base (`#F6F4F8` family), pale washes of the page tint, and dark glass.
- APK size check after fonts and Haze, aiming for less than 1 MB added to the release APK.

## 5. Order and size

| Phase | Depends on | Size | Suggested model |
|---|---|---|---|
| 1 Foundations | none | S | Sol, medium |
| 2 Component kit | 1 | M | Sol, medium |
| 3 App chrome | 2 | M | Astra, medium (blur, insets) |
| 4 Home | 2, 3 | M | Terra, medium (visual) |
| 5 Collection pages | 2 | M | Terra, medium |
| 6 Now Playing | 2 | L | Astra, medium (mesh, transitions) |
| 7 Lyrics and remaining screens | 2, 6 | L | Terra, medium |
| 8 Perf, a11y, light | all | M | Sol, medium |

Phases 1–3 give the biggest visible change for the effort: warm palette, display type, glow buttons and floating glass bars touch every screen.

## 6. How each phase is checked

- `./gradlew assembleDebug` and `cargo clippy --workspace --all-targets -- -D warnings`.
- Install on a phone and take screenshots of Home, an album, Now Playing, lyrics and the queue, in dark and light, on one bright cover and one dark cover.
- Compare against the previous phase's screenshots. Scrolling must stay smooth on the phone (no visible jank with the blur on).

## 7. Attribution

Code ported from BitChord (GPL-3.0, © its contributors) keeps a header comment naming the source file. Inter and Inter Tight are OFL-1.1; add their licence to `android/app/src/main/assets/licenses/`.
