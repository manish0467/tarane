# ytm-rs for Android: implementation plan

## 1. What the codebase looks like today

ytm-rs is about 87k lines of Rust. It has three layers, and only the top one is tied to the desktop.

| Layer | Modules | Reusable on Android? |
|---|---|---|
| **YouTube Music core** | `ytmapi`, `ytm`, `innertube`, `webmusic`, `jsc` (QuickJS sig/n solver), `model`, `lyrics`, `sponsorblock`, `translate`, `jam` (client), `lastfm`, `listenbrainz`, `scrobble_store`, `transfer/*` (Spotify), `recognize/{shazam,signature}`, `downloads` (tagging) | **Yes, mostly.** None of these use egui or rodio. Their remaining coupling is small: `crate::tr` (i18n), `vault`, `proxy`, `login`, `turnstile`, and some types imported from `backend`. |
| **Playback pipeline** | `backend` (resolve → `stream` → decoder → `audio`), `stream`, `hls`, `opus`, `audio/*` (EQ, tempo, limiter, crossfade), `video` (OpenH264) | **Partly.** The resolve logic is reusable. The decoders and audio output are replaced by Android's media stack. |
| **Desktop shell** | `ui/*` (~45k lines of egui), `tray`, `hotkeys`, `titlebar`, `mini`, `media` (souvlaki), `discord`, `airplay`, `update`, `awake`, `appicon`, `renderer`/`shader`, `ytdlp`, `node` | **No.** Android needs a touch-first UI and its own platform replacements. |

`backend.rs` is the seam. The UI sends a `Req` (about 146 variants) and drains `Resp`s once per frame. That message protocol is what Android will talk to.

## 2. Approach

**A Rust core library with a native Kotlin app.** The core is built as a shared library (`.so`) with UniFFI bindings. The UI is Jetpack Compose. Playback uses Media3 (ExoPlayer and MediaSessionService).

Why not compile the egui app for Android with `android-activity`:
- The UI is built for desktop: hover, a title bar, the mini player and keyboard shortcuts.
- Background playback, lock-screen and notification controls, Bluetooth buttons, Android Auto and audio focus all need Media3 or MediaSession through JNI anyway.
- Media3 natively handles Opus/WebM, AAC/MP4, HLS and H.264 video. On Android that removes `opus.rs`, `hls.rs`, `video.rs`/OpenH264 and rodio.

## 3. Steps

### Step 0: Split into a Cargo workspace (the desktop app keeps working)

```
crates/
  ytm-core/      # API, parsing, model, lyrics, jsc, jam, scrobbling, transfer, sponsorblock
  ytm-desktop/   # current binary: ui/, audio/, tray, hotkeys, egui, rodio…
  ytm-ffi/       # UniFFI wrapper exposing ytm-core to Kotlin
android/         # Gradle project (Compose app)
server/          # unchanged
```

Refactors:
1. **Move shared types out of `backend`.** `ytm`, `jam` and `transfer` import types from `crate::backend`. Move those types into `ytm-core::model`.
2. **Add platform traits:**
   - `SecretStore` replaces `vault`. Desktop uses keyring; Android uses Keystore and encrypted DataStore.
   - A translation hook replaces `tr!`. Either Fluent stays in core, or the caller passes in strings that are already translated.
   - `ProxyConfig`, `DataDirs` (replacing `directories`), and `WebChallenge` (replacing `turnstile` and `login`).
3. **Keep egui out of core.** `model` (2 uses) and `downloads` (1 use) touch egui today. Replace those uses with plain types.
4. **Move desktop-only dependencies** to `ytm-desktop` or gate them with `cfg`: `wry`, `tao`, `tray-icon`, `global-hotkey`, `souvlaki`, `keyring`, `rfd`, `discord-rich-presence`, `openh264`, `cpal`, `rodio`, `wgpu`.
5. **Switch TLS.** `reqwest` with `default-tls` means OpenSSL on Android. Use `rustls` (webpki roots or the platform verifier) for the Android target, and the same for `tokio-tungstenite` (Jam).

**Done when** the desktop app builds and passes `tests.yml` unchanged, and `cargo ndk -t arm64-v8a build -p ytm-core` succeeds.

### Step 1: FFI layer (`ytm-ffi`)

- UniFFI in proc-macro mode exposes an async `YtmClient` object. Its methods follow `Req`: `home()`, `search()`, `album()`, `playlist()`, `artist()`, `radio()`, `library()`, `like()`, `addToPlaylist()`, `lyrics()` and so on, and they return UniFFI records that mirror `model`.
- **`resolveStream(videoId, quality) -> StreamInfo`** is the key call. It returns `{url | hlsManifest, mime, itag, loudnessDb, durationMs, headers}` from the fallback chain `backend` already has: `innertube` (visionOS), then `webmusic` + `jsc` (Premium or age-restricted), then HLS.
- Callback interfaces that Kotlin implements and Rust calls: the secret store, Jam events and transfer progress.
- Build with `cargo-ndk` for `arm64-v8a`, `armeabi-v7a` and `x86_64` (the emulator) from a Gradle task. `rquickjs` cross-compiles with the NDK's clang.
- Watch the library size: `jsc`, QuickJS and the 4 MB EJS solver all go in. Keep the player-script bytecode cache in `context.cacheDir`.

### Step 2: Android app skeleton

- Kotlin, Jetpack Compose with Material 3, Navigation Compose, a ViewModel per screen, and Coroutines/Flow. UniFFI's async calls are bridged into `suspend` functions.
- `minSdk 26`, `targetSdk 35+`.
- Modules: `app`, `core-bridge` (generated bindings and the `.so`), `playback`, and `feature-*` modules.
- Settings live in DataStore, replacing eframe persistence.
- Locales: convert `locales/` (Fluent) to `strings.xml` with a script. Android handles plurals and per-app language better, and Crowdin supports both formats.

### Step 3: Sign-in

- A `WebView` activity loads the same Google sign-in URL `login.rs` uses. When the flow reaches the landing URL, read the cookies with `CookieManager.getCookie("https://www.youtube.com")`, which includes HttpOnly cookies, and pass them into `webmusic::Session`.
- Turnstile for Better Lyrics: a hidden WebView that is shown only when the challenge needs the user to interact. This mirrors `turnstile.rs`.
- Spotify sign-in for the transfer follows the same pattern.
- Google blocks OAuth in embedded WebViews but not the cookie-based youtube.com sign-in. Verify this early (see risks).

### Step 4: Playback (the hardest part)

- `PlaybackService : MediaLibraryService` hosts ExoPlayer. That provides the notification, lock screen, Bluetooth and headset buttons, audio focus, becoming-noisy handling and Android Auto.
- A **custom `DataSource.Factory`** calls `resolveStream()` lazily for each item, and again when a URL expires. It hands ExoPlayer either:
  - a progressive URL, played through OkHttp with range requests, or
  - an HLS manifest, using the `hls_audio` path on networks where progressive URLs are cut off at 1 MiB.
- A stream URL is tied to the IP that requested it. Resolving and playing both happen on the device, so this holds. A proxy setting must be applied to both reqwest and OkHttp.
- Queue logic is ported from `ui/queue.rs`, `ui/shuffle.rs` and `backend`: radio, autoplay and prefetching the next track, mapped onto ExoPlayer's playlist. Gapless playback is built in. Crossfade needs two players or a custom `AudioProcessor`, and comes later.
- Loudness normalization uses `loudnessDb`, applied through ExoPlayer's volume or `LoudnessEnhancer`.
- Speed and pitch use `PlaybackParameters`.
- EQ starts with `android.media.audiofx.Equalizer`. Porting `audio/eq.rs` as a custom `AudioProcessor` comes later.
- Music videos play in ExoPlayer with `PlayerView`, using the video itag from the same resolver.
- SponsorBlock segments come from core, and the player skips them with `player.seekTo` on position ticks.
- Last.fm and ListenBrainz scrobbling is called from a player listener. `scrobble_store` queues scrobbles while offline.

### Step 5: Screens

| Priority | Screens |
|---|---|
| MVP | Home (shelves, mood chips), Search, Album, Playlist, Artist, Now Playing (art, seek, queue sheet), mini player bar, Library (liked, playlists, albums, history), Settings (account, quality, language) |
| v1 | Synced lyrics (line by line, word-level karaoke later, porting the timing in `ui/karaoke.rs`), Downloads/offline, Uploads, podcasts toggle, hide explicit |
| v1.x | Jam (same server, protocol v1, no server changes), Spotify transfer, Recognize song (`AudioRecord` → `recognize::signature` → Shazam), themes (a Compose `ColorScheme` built from `preset`/`theme`, plus Material You), animated album-art backdrop (RenderEffect blur or an AGSL shader) |

### Step 6: Downloads and offline

- Fetching goes through core; `downloads` and the `mp4ameta` tagging are pure Rust. Files are written to app storage, or to `MediaStore.Audio` when the user wants them visible to other apps.
- Downloads run in `WorkManager` with a foreground notification.
- Saved files play in ExoPlayer from their file or `content://` URI.

## 4. What changes or is dropped on Android

| Desktop | Android |
|---|---|
| yt-dlp, Node and QuickJS helpers (`ytdlp`, `node`) | **Dropped** (no Python). This loses the last-resort fallback for age-restricted songs without Premium. |
| tray, global hotkeys, title bar, mini player, `awake` | MediaSession notification and widgets. ExoPlayer holds the WakeLock. |
| souvlaki (`media`) | Media3 MediaSession |
| AirPlay | Google Cast (`media3-cast`), later |
| Discord RPC | Dropped |
| `update.rs` | F-Droid, or an in-app APK updater that reads GitHub releases |
| keyring (`vault`) | Android Keystore |
| WebView2/WKWebView/WebKitGTK child processes | `android.webkit.WebView` in-process |

## 5. Build and CI

- `.github/workflows/android.yml` sets up the JDK and NDK, runs `cargo-ndk` for each ABI, runs `./gradlew assembleRelease`, signs with a keystore from secrets, and attaches the APK/AAB to the `release.yml` releases.
- Split APKs per ABI. Release LTO for the `.so`.

## 6. Risks (spike in week 1)

1. **Stream access from an Android device.** The visionOS `innertube` client and the HLS fallback must play end to end in ExoPlayer on a real device. Everything else depends on this.
2. **`jsc`/rquickjs on ARM.** It must cross-compile, solve `sig`/`n` correctly, and be fast enough on a mid-range phone.
3. **Google sign-in in a WebView.** Google may block it as an "insecure browser". Custom Tabs can't read cookies, so validate this before building on it.
4. **No yt-dlp fallback.** Decide whether missing age-restricted songs without Premium is acceptable for v1.
5. **Distribution.** The app stays GPL-3.0. Play Store policy is strict about YouTube clients, so plan on F-Droid and GitHub releases as the main channels.

## 7. Milestones

| # | Deliverable | Rough size |
|---|---|---|
| M0 | Spike: core `.so` plus a bare Activity that resolves and plays one song through ExoPlayer | 1–2 wk |
| M1 | Workspace split and platform traits; desktop CI green | 2–3 wk |
| M2 | UniFFI API for browse, search and library; Compose shell with Home, Search, Album, Playlist, Artist | 3–4 wk |
| M3 | MediaSessionService, queue, radio, autoplay, notification controls, sign-in | 3–4 wk |
| M4 | Library edits, lyrics, settings, locales, theming | 3 wk |
| M5 | Downloads/offline, SponsorBlock, scrobbling, loudness, EQ | 2–3 wk |
| M6 | Jam, Spotify transfer, Recognize, karaoke, backdrop, Cast | 4+ wk |
| M7 | Android CI, signing, F-Droid metadata, beta | 1–2 wk |
