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

### 2. Workspace split, M1 (Astra, high)

```
Read docs/android/PLAN.md, section "Step 0". Restructure into a Cargo workspace: crates/ytm-core, crates/ytm-desktop (current app), crates/ytm-ffi (empty stub for now).
Constraints:
- The desktop app must build and behave identically; run `cargo test` and `cargo clippy` for the workspace before and after, and compare.
- Move types that ytm.rs, jam.rs and transfer/ import from backend.rs into ytm-core::model.
- Introduce traits in ytm-core for SecretStore (replaces vault), DataDirs, ProxyConfig, WebChallenge (turnstile/login) and a translation hook for tr!; desktop implements them with the existing code.
- ytm-core must not depend on egui, eframe, rodio, wry, tao, tray-icon, keyring, souvlaki, global-hotkey, openh264, cpal or wgpu.
- Keep vendor/ patches working.
Do it in small commits, one concern each. Finish by proving `cargo ndk -t arm64-v8a build -p ytm-core` succeeds.
```

### 3. FFI API, M2a (Astra to design, then Sol to implement)

Design (Astra):

```
Read docs/android/PLAN.md "Step 1" and the Req/Resp enums in crates/ytm-desktop backend.rs.
First, propose (don't write code yet) a UniFFI API for crates/ytm-ffi: an async YtmClient object, records mirroring ytm-core::model, the error type, and callback interfaces for SecretStore and events. Group methods by screen (home, search, album, playlist, artist, library, playback resolve, lyrics). Wait for my approval.
```

Implementation, after approval (Sol):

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
