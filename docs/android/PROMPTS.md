# Codex prompts for the Android app

These prompts follow the milestones in [PLAN.md](PLAN.md).

## Which model when

| Work | Model | Why |
|---|---|---|
| M0 spike, M1 workspace split, FFI design, playback service, debugging stream or sign-in failures | **GPT-6.2-Astra** (high effort) | Cross-cutting changes in a large codebase, where mistakes are costly |
| M2–M5 screen-by-screen features, ViewModels, porting a module, Gradle/CI | **GPT-6.2-Sol** | Well-defined work; the everyday default |
| Matching the UI to screenshots, layout polish, checking emulator screenshots | **GPT-6.1 Terra** | Strong at visual understanding |
| Renames, string extraction, small fixes, tests for existing code | **GPT-6-Luna** | Fast and cheap for easy tasks |
| Legacy models (6.1-Sol, 6-Astra, 6-Sol, 5.6-Sol) | Skip | The 6.2 models cover them |

Rule of thumb: plan each milestone on Astra, build it on Sol, and switch back to Astra when Sol fails twice on the same bug.

Usage limits: the M0 spike on Astra at high effort used about 73% of a 5-hour limit. Default to Sol at medium effort, use Astra at medium only where noted, keep each prompt to one session's worth of work, and skip emulator runs unless the task needs them.

## Prompts

### 1. Spike, M0 (Astra, high)

```
Read docs/android/PLAN.md and the module headers in src/ (innertube.rs, webmusic.rs, jsc.rs, hls.rs, backend.rs).
Goal: a throwaway spike proving the risky parts before any refactor. Work on a branch `android-spike`.
1. Build a minimal crate `spike/ytm-spike` that reuses src/innertube.rs and src/jsc.rs (copy or path-include, no refactor of the main crate) and exposes one UniFFI function: resolve_stream(video_id) -> {url, mime, itag, is_hls}.
2. Cross-compile it with cargo-ndk for arm64-v8a and x86_64; switch reqwest to rustls for this target.
3. Create android/spike: a single Activity with a text field and a Play button that calls resolve_stream and plays the result with Media3 ExoPlayer (progressive via OkHttp DataSource, HLS via HlsMediaSource).
4. Add a second button opening a WebView to the same Google sign-in URL login.rs uses, and log whether CookieManager returns the youtube.com cookies (including HttpOnly) after sign-in. Do not log cookie values.
Report: what built, what played, exact errors, APK size, and resolve latency on the emulator. Don't touch src/ or the desktop build.
```

M0 is done: streams (progressive and HLS) played through ExoPlayer on a phone, and WebView sign-in returned the youtube.com cookies (`cookies=true, SID=true, HttpOnly=true`). The spike stays on the `android-spike` branch for reference; it isn't merged.

### 2. Workspace split, M1, in three sessions

Start each session fresh, and commit before moving on to the next one.

#### Session 1: decouple (GPT-6.2-Sol, medium)

```
Read docs/android/PLAN.md "Step 0". This is part 1 of 3 of M1. Create branch `m1-decouple` from main.
Goal: the core modules stop depending on backend.rs and egui. No crate moves yet; desktop must behave identically.
Known couplings to remove:
- src/ytm.rs imports backend::{ArtistPage, Collection, PlaylistSort} and backend::LIKE_GAP.
- src/transfer/mod.rs uses backend::{Backend, Collection, like_many, LIKES, LIKE_GAP, LIKE_WAIT}.
- src/jam.rs takes a &backend::Backend.
- src/model.rs (square_uv returns egui::Rect) and src/downloads.rs (pick_folder takes egui::Context).
Do: move ArtistPage, Collection, PlaylistSort into model.rs; move like_many and the LIKE* constants into ytm.rs (or a new likes.rs); replace the &Backend parameters in jam.rs and transfer/ with the narrow things they actually use (an Api/handle or a small trait); make square_uv return plain [f32; 4] (convert at the call sites in ui/); move pick_folder into ui/.
Don't run the emulator or touch android/. Run `cargo build`, `cargo test` and `cargo clippy` before and after, and report any difference. Small commits, one concern each; don't push.
```

#### Session 2: platform traits (GPT-6.2-Sol, medium)

```
Read docs/android/PLAN.md "Step 0". Part 2 of 3 of M1, on branch `m1-decouple` (continue from its last commit).
Goal: platform traits so core code no longer calls desktop-only services directly. Add a src/platform.rs with:
- SecretStore (get/set/delete by name), implemented for desktop by the current vault.rs;
- DataDirs (data, cache, downloads paths), implemented with `directories`;
- ProxyConfig, implemented by proxy.rs;
- WebChallenge (run a sign-in or Turnstile page and return cookies/token), implemented by login.rs and turnstile.rs;
- a translation hook so ytmapi, jam, lastfm, listenbrainz, proxy, transfer and downloads don't need the tr! macro directly.
Pass these in (one Platform struct of Arc<dyn …> is fine) instead of calling vault/login/turnstile/directories from webmusic, lyrics, scrobble_store, transfer, proxy and ytmapi.
Desktop behaviour must not change. cargo build/test/clippy before and after; report differences. Small commits; don't push. No emulator.
```

#### Session 3: workspace (GPT-6.2-Astra, medium)

```
Read docs/android/PLAN.md "Step 0". Part 3 of 3 of M1, on branch `m1-decouple`.
Goal: a Cargo workspace: crates/ytm-core (ytmapi, ytm, innertube, webmusic, jsc, model, lyrics, sponsorblock, translate, jam, lastfm, listenbrainz, scrobble_store, transfer, recognize/{shazam,signature}, downloads tagging, locale, link, platform traits), crates/ytm-desktop (everything else, the current binary), crates/ytm-ffi (empty stub). Keep server/ separate as now.
Use `git mv` so history follows. Keep the vendor/ [patch.crates-io] entries working at the workspace root, keep assets/ and locales/ paths working (build.rs, include_bytes!), and keep .github/workflows building the same artifacts.
ytm-core must not depend on egui, eframe, rodio, wry, tao, tray-icon, keyring, souvlaki, global-hotkey, openh264, cpal, wgpu, rfd or discord-rich-presence. Give ytm-core a `rustls` feature used for Android.
Verify: `cargo build --release -p ytm-desktop`, workspace `cargo test` and `cargo clippy` match before/after, and `cargo ndk -t arm64-v8a build -p ytm-core --features rustls` succeeds. No emulator. Small commits; don't push. Report anything that didn't fit cleanly.
```

M1 is done (`m1-decouple`, merged by pull request). The workspace has `crates/ytm-core`, `crates/ytm-desktop` (the `ytm-rs` binary) and an empty `crates/ytm-ffi`. All 787 tests match `main`, and `cargo ndk -t arm64-v8a build -p ytm-core --features rustls` builds. The session 3 run first fixed three leftovers from session 2: `Collection::item_count` used `tr!`, `link::pasted` took egui events, and core tests used the desktop vault.

Notes for later milestones:
- `ytm-core` has no TLS by default. Desktop turns on `native-tls`; `ytm-ffi` must turn on `rustls`.
- On Android, rquickjs generates its bindings from the NDK headers (the `bindgen` feature, set only for Android).
- The desktop's Rust sources are now under `crates/ytm-desktop/src/`, and the reusable ones under `crates/ytm-core/src/`.

### 3. FFI API, M2a (Astra to design, then Sol to implement)

Design (GPT-6.2-Astra, medium):

```
Read docs/android/PLAN.md "Step 1", crates/ytm-core/src/lib.rs and platform.rs, and the Req/Resp enums in crates/ytm-desktop/src/backend.rs.
ytm-ffi depends on ytm-core with the `rustls` feature (ytm-core has no TLS by default). Android supplies the platform traits (SecretStore, DataDirs, ProxyConfig, WebChallenge, translation hook) through UniFFI callback interfaces.
First, propose (don't write code yet) a UniFFI API for crates/ytm-ffi: an async YtmClient object, records mirroring ytm-core::model, the error type, and callback interfaces for SecretStore and events. Group methods by screen (home, search, album, playlist, artist, library, playback resolve, lyrics). Wait for my approval.
```

Implementation, after approval (GPT-6.2-Sol, medium):

```
Implement the approved ytm-ffi API. Generate Kotlin bindings into android/core-bridge via a Gradle task that runs cargo-ndk for arm64-v8a, armeabi-v7a, x86_64. Add a Rust test per method using recorded responses where the existing tests do.
```

### 4. Android app shell, M2b (Sol)

```
Read docs/android/PLAN.md "Step 2" and "Step 5". Create the Android app in android/: Kotlin, Jetpack Compose, Material 3, Navigation Compose, minSdk 26, modules app, core-bridge, playback, feature-home, feature-search, feature-collection (album/playlist/artist).
Implement Home (shelves + mood chips), Search, Album, Playlist and Artist screens backed by YtmClient via ViewModels and StateFlow, with loading/error states and image loading via Coil. No playback yet: tapping a song just logs it.
Build with ./gradlew assembleDebug and fix all warnings you introduce.
```

### 5. Playback, M3 (Astra, high)

```
Read docs/android/PLAN.md "Step 4" and the queue/radio/autoplay logic in ui/queue.rs, ui/shuffle.rs and backend.rs.
Implement android/playback: a MediaLibraryService hosting ExoPlayer, a custom DataSource.Factory that calls YtmClient.resolveStream lazily per item and re-resolves on 403/expired URLs, HLS fallback, prefetch of the next item, loudness normalization from loudnessDb, and the queue model (play next, add to queue, radio, autoplay, shuffle, repeat) ported from the desktop semantics.
Wire a mini player bar and a Now Playing screen with seek, queue sheet and like button. Lock screen, notification and Bluetooth controls must work. Write a short test plan for what I should check on a real device.
```

### 6. Matching the desktop look (Terra)

Attach `docs/readme/v2/*.jpg` and a current emulator screenshot.

```
Here are screenshots of the desktop app and of the current Android screen.
Adapt the Android Now Playing and Home screens to a phone-sized version of this look: spacing, typography, art-derived accent colour (see src/theme.rs and src/preset.rs for how colours are derived). Keep Material 3 components; don't copy desktop-only elements (title bar, sidebar). Show before/after screenshots.
```

### 7. Feature milestones M4–M6 (Sol; Astra for Jam and karaoke timing)

```
Read docs/android/PLAN.md and implement <FEATURE> for Android, reusing <rust module> through ytm-ffi rather than rewriting logic in Kotlin. Match desktop behaviour described in README.md's Features section. Add FFI methods if needed, keep the desktop build green, and list anything you couldn't port and why.
```

Examples:
- `synced lyrics` / `src/lyrics.rs`
- `downloads with WorkManager` / `src/downloads.rs`
- `Jam listen-together` / `src/jam.rs` + `src/ui/jam.rs`

### 8. Small tasks (Luna)

```
Convert locales/*/ Fluent strings used by the Android app into android/app/src/main/res/values-*/strings.xml with a script in scripts/, keeping keys stable.
```

## Working with Codex

- Run one milestone per session, and commit before switching models.
- Start hard tasks with "propose first, wait for approval".
- Paste exact errors and logcat output instead of describing them.
