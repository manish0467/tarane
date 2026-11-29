# Codex prompts for the Android app

These prompts follow the milestones in [PLAN.md](PLAN.md).

## Which model when

| Work | Model | Why |
|---|---|---|
| M0 spike, M1 workspace split, FFI design, playback service, debugging stream or sign-in failures | **GPT-6.2-Astra** (high effort) | Cross-cutting changes in a large codebase, where mistakes are costly |
| M2–M7 screen-by-screen features, ViewModels, porting a module, Gradle/CI | **GPT-6.2-Sol** (medium) | Well-defined work; the everyday default |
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

### 3. FFI API, M2 (Astra to design, then Sol to implement)

Design (GPT-6.2-Astra, medium):

```
Read docs/android/PLAN.md "Step 1", crates/ytm-core/src/lib.rs and platform.rs, and the Req/Resp enums in crates/ytm-desktop/src/backend.rs.
ytm-ffi depends on ytm-core with the `rustls` feature (ytm-core has no TLS by default). Android supplies the platform traits (SecretStore, DataDirs, ProxyConfig, WebChallenge, translation hook) through UniFFI callback interfaces.
First, propose (don't write code yet) a UniFFI API for crates/ytm-ffi: an async YtmClient object, records mirroring ytm-core::model, the error type, and callback interfaces for SecretStore and events. Group methods by screen (home, search, album, playlist, artist, library, playback resolve, lyrics). Wait for my approval.
```

#### Part A: browse and resolve (GPT-6.2-Sol, medium, same session as the design)

```
Approved with these changes:
1. Implement in three parts, one per session. This session is Part A only: open the client, home/homeMore/moreQuickPicks, suggest/search, album, playlist/playlistMore, artist (read-only), and resolveStream. Part B (account, sign-in, library and playlist edits, subscribe) and Part C (lyrics, Jam, transfer) come later.
2. Fewer callbacks: open(config: ClientConfig, secrets: SecretStore, web: WebChallenge, events: ClientEvents). ClientConfig carries dataDir, cacheDir, downloadsDir, locale and a ProxyRoute (Off, System, Custom(url)); ytm-ffi implements core's ProxyConfig from it. No Translator callback: core uses its own Fluent catalog with the passed locale. No Tor/new-circuit on Android for now.
3. ytm-ffi owns one process-wide multi-thread tokio runtime; every async export runs on it (no "no reactor running" panics). State how UniFFI futures are driven.
4. Before any FFI code, as separate commits: move the stream-resolve chain (visionOS -> signed-in WebMusic+JSC -> HLS) from crates/ytm-desktop/src/backend.rs into ytm-core, keeping mime, itag and the HLS media playlist URL; make desktop call the moved code (no duplicate). Desktop behaviour and all 787 test outcomes must stay the same.
5. StreamInfo also carries expiresAtMs (from the URL's `expire` parameter).
6. Making SecretStore get/delete fallible is fine as its own commit, desktop behaviour unchanged. Skip it if Part A doesn't need it.
7. Out of scope: downloads, scrobbling, SponsorBlock, recognition, video.
Work on a new branch `m2-ffi` from main. Add a Rust test per exported method using the existing recorded responses where they exist. Generate the Kotlin bindings with uniffi-bindgen to check they compile, but don't create the Android app yet. Verify: workspace cargo test/clippy, and `cargo ndk -t arm64-v8a build -p ytm-ffi`. No emulator. Small commits; don't push.
```

#### Part B: account and library (GPT-6.2-Sol, medium)

```
Read docs/android/PLAN.md "Step 1" and "Step 3", and crates/ytm-ffi/src/lib.rs and platform.rs. This is M2 Part B. Create branch `m2b-account` from main.
First, fix three resolve-performance issues (one commit each), desktop behaviour unchanged:
1. Premium status: resolve_stream builds a new stream_resolve::Player per call, so the OnceCell premium check reruns for every song. Cache premium status on YtmClient (reset on sign-in, sign-out and channel switch).
2. The 1 MiB range probe in Player's resolve_from runs on every VisionOs progressive resolve. Remember a failed probe on the client (like desktop's visionos_hls flag) and prefer HLS afterwards; skip the probe once the network is known good for this client.
3. Solver warm-up: Player::resolve warms the JSC solver inline for high quality, delaying the first song ~5 s. Start warm-up in the background on the runtime after open/sign-in when the account is Premium, and resolve standard quality until it's ready, as desktop does.
Then Part B of the approved API: signIn(site) / signOut(site) / completeChallenge(requestId, outcome) via the WebChallenge callback, account(), channels(), switchChannel(pageId?, expectedEpoch), library(), history(), uploads(), songRating(videoId), like(videoId, liked), saveCollection, createPlaylist, addToPlaylist (with the duplicate outcome), removeFromPlaylist, moveInPlaylist, sortPlaylist, subscribe. Make SecretStore get/delete fallible only if needed, in its own commit.
A Rust test per new export using recorded responses where they exist. Regenerate and compile the Kotlin bindings. Verify workspace cargo test/clippy and `cargo ndk -t arm64-v8a build -p ytm-ffi`. No emulator, no Android app yet. Small commits; don't push.
```

Follow-up fix in the same session:

```
One fix before merging m2b-account, as its own commit:
The client-wide range_supported OnceCell caches a transient failure forever: `send().await.is_ok_and(...)` turns a timeout or connection error into `false`, and nothing resets it when the phone changes networks.
1. Cache only a definitive HTTP answer: 206 -> true; a 403 or other HTTP status -> false. On a transport error (timeout, connect, DNS), don't cache anything: treat this resolve as "unknown", fall back to HLS for this song only, and probe again next time.
2. Add an export `network_changed()` on YtmClient that resets the cached range result (Kotlin will call it from a ConnectivityManager callback). Also reset it when the proxy route changes, if that can happen at runtime.
3. Tests: a timeout is not cached; a 403 is cached; network_changed() clears it.
Keep desktop unchanged. Run workspace cargo test and clippy, and the arm64 ytm-ffi build. Don't push.
```

M2 is done (PRs #2 and #3). Part C (lyrics, Jam, transfer) was folded into the M4 and M6 prompts below.

### 4. Android app shell (GPT-6.2-Sol, medium)

```
Read docs/android/PLAN.md ("Step 2", "Step 3", "Step 5"), crates/ytm-ffi/src (lib.rs, platform.rs, account.rs, library.rs, records.rs), and the spike's Gradle native build on branch android-spike (android/spike/build.gradle.kts: cargo-ndk + uniffi-bindgen tasks; reuse the approach, not the code).
Create branch `m3-app` from main. Build the real Android app in android/ (not android/spike):
- Gradle: Kotlin, Jetpack Compose, Material 3, Navigation Compose, minSdk 26, targetSdk 35. Modules: app, core-bridge (a Gradle task runs cargo-ndk for ytm-ffi on arm64-v8a and x86_64, then uniffi-bindgen generates the Kotlin into core-bridge; JNA dependency), feature-home, feature-search, feature-collection (album, playlist, artist), feature-account.
- Platform callbacks in Kotlin: SecretStore backed by Android Keystore (AES-GCM key) + a private file or DataStore; WebChallenge launching a WebView activity for Google sign-in that returns the youtube.com cookies via CookieManager and calls completeChallenge exactly once (cancel on back); ClientEvents into a SharedFlow. ClientConfig from context.filesDir/cacheDir, the device locale, ProxyRoute.System. One YtmClient for the app (an Application-scoped singleton). Call networkChanged() from a ConnectivityManager.NetworkCallback.
- Screens via ViewModels + StateFlow, with loading, error (map YtmError to readable messages) and empty states, Coil for images: Home (shelves, mood chips, load more), Search (suggestions, grouped results), Album, Playlist (paging with playlistMore), Artist, and an Account screen (sign in/out, current account, channel switch). Bottom navigation: Home, Search, Library (library() lists for now), Account.
- No playback yet: tapping a song shows a snackbar with its title and calls resolveStream, logging mime/itag/HLS and latency to logcat tag YtmApp, so I can check resolution on my phone.
Verify with ./gradlew assembleDebug (fix warnings you introduce) and the workspace cargo tests. Don't run the emulator; I'll test on my phone. Small commits; don't push. Report the APK path and size and what I should tap through.
```

Done (PR #4). On a phone, songs resolved in 198–449 ms, as progressive itag 251 Opus.

### 5. Playback, M3 (GPT-6.2-Astra, medium)

```
Read docs/android/PLAN.md "Step 4", android/ (app, core-bridge, feature-*), crates/ytm-ffi/src/lib.rs (resolveStream, StreamInfo, networkChanged), and the desktop queue semantics in crates/ytm-desktop/src/ui/queue.rs and ui/shuffle.rs.
Create branch `m3-playback` from main.
1. First, one commit: android/core-bridge/build-rust.sh always builds Rust in debug. Build the Rust library with --release for Gradle release builds; for debug builds use a new Cargo profile `android-dev` (inherits release, lto = "thin", codegen-units = 16, debug = false) so phone tests run optimized code without fat-LTO link times. Report the new APK size.
2. New module android/playback: a Media3 MediaLibraryService hosting ExoPlayer with: a ResolvingDataSource that calls YtmClient.resolveStream lazily per item, sends StreamInfo's user agent/headers, and re-resolves when expiresAtMs is near or a request gets 403/410; progressive (OkHttp DataSource) and HLS (HlsMediaSource) from StreamInfo.source; volume normalization from loudnessDb; audio focus, becoming-noisy and headset/Bluetooth buttons via Media3 defaults; a queue: play now, play next, add to queue, play an album/playlist from a song, radio (YtmClient radio if exported, otherwise note it), shuffle and repeat, matching desktop semantics; prefetch/resolve the next item ahead.
3. UI: a mini player bar above the bottom navigation, and a Now Playing screen (art, title/artist, seek bar, play/pause/next/previous, shuffle/repeat, queue sheet with reorder and remove, like button using like()). Tapping a song in any list now plays it in the context of that list.
4. Notification, lock screen and Bluetooth controls must work with the app in the background, and playback must survive the screen turning off.
5. Add an Android job to .github/workflows/tests.yml that runs ./gradlew assembleDebug (JDK 21, NDK 27.2, cargo-ndk), so PRs check the app builds.
Verify with ./gradlew assembleDebug and the workspace cargo tests. Don't run the emulator; I'll test on my phone. Small commits; don't push. Finish with a device test checklist.
```

Done (PR #5) and tested on a phone. `android-actions/setup-android@v3` needs an explicit `packages:` list, because its default asks for the removed `tools` package.

### 6. Lyrics, playlist edits and settings, M4 (GPT-6.2-Sol, medium)

```
Read docs/android/PLAN.md "Step 5" and "M4", crates/ytm-ffi/src/lib.rs, crates/ytm-core/src/lyrics.rs, and the existing android/ modules (app, playback, feature-*).
Create branch `m4-lyrics-settings` from main. Function first; no visual polish.
1. FFI: export lyrics for a video id from ytm-core's lyrics.rs (synced lines with start/end ms where available, plain text otherwise, plus the source name). Use the WebChallenge callback where lyrics.rs needs Turnstile; if that path isn't reachable from Android yet, skip that source and note it. Add a Rust test using recorded responses where the existing lyrics tests do.
2. Lyrics in Now Playing: a Lyrics tab or sheet that highlights the current synced line from the player position and scrolls to it, tap a line to seek, plain text fallback, "no lyrics" state. Load lyrics when the song changes, not on every position tick.
3. Library edits: from a song's More menu, add to playlist / remove from playlist (use the existing FFI methods), and create, rename and delete playlists from the Library tab. Refresh the affected screens afterwards.
4. Settings screen (DataStore): stream quality, hide explicit, podcasts on/off, volume normalization on/off (wire it into the playback service), sign out. Apply each setting without restarting the app.
5. Replace the text-only player buttons (Play, Pause, Next, Like…) with Material icons (androidx.compose.material:material-icons-extended or the core set), with contentDescription kept for accessibility. Don't change anything else visual.
Verify with ./gradlew assembleDebug and the workspace cargo tests. No emulator. Small commits; don't push. Finish with a device test checklist.
```

Done (PR #6) and tested on a phone. Better Lyrics is skipped on Android, because its Turnstile challenge isn't handled yet.

### 7. SponsorBlock, scrobbling, speed and EQ, M5 (GPT-6.2-Sol, medium)

```
Read docs/android/PLAN.md "Step 4" (SponsorBlock, scrobbling, speed/pitch, EQ) and "M5", crates/ytm-ffi/src/lib.rs, crates/ytm-core/src/{sponsorblock.rs,lastfm.rs,listenbrainz.rs,scrobble_store.rs}, the desktop's scrobble trigger rules in crates/ytm-desktop (search for where lastfm/listenbrainz scrobble and now-playing are called), and android/playback.
Create branch `m5-sponsor-scrobble` from main. Function first; plain Material UI, no polish.
1. FFI: export SponsorBlock segments for a video id (start/end ms, category), using ytm-core. Export Last.fm sign-in (the same auth flow the desktop uses; open any browser step with an Intent and finish the flow), ListenBrainz token entry, now-playing and scrobble calls that go through scrobble_store so failed scrobbles queue offline and retry later. Store credentials with the existing SecretStore callback. Rust tests with recorded responses where the existing tests do.
2. Playback service: fetch segments when a song starts; skip music_offtopic (and any other categories the desktop skips by default) with seekTo on position ticks, at most once per segment and never while the user is dragging the seek bar. Send now-playing on start and scroll scrobbles with the desktop's rules (e.g. half the song or 4 minutes, songs over 30 s), from the service so it works in the background.
3. Speed and pitch via PlaybackParameters, and a basic equalizer with android.media.audiofx.Equalizer bound to ExoPlayer's audio session, both in Now Playing's overflow menu, persisted in DataStore.
4. Settings: SponsorBlock on/off, Last.fm and ListenBrainz sign in/out and an enabled switch for each.
Verify with ./gradlew assembleDebug and the workspace cargo tests. No emulator. Small commits; don't push. Finish with a device test checklist.
```

Done (PR #7). The scrobble rules were checked in code review only, because no scrobble account was connected on the test phone.

### 8. Downloads and offline playback, M5 (GPT-6.2-Sol, medium)

```
Read docs/android/PLAN.md "Step 6", crates/ytm-core/src/downloads.rs (fetching, tagging, file naming), crates/ytm-ffi/src/lib.rs, and android/playback.
Create branch `m5-downloads` from main. Function first; plain Material UI, no polish.
1. FFI: export a download call that resolves the stream with the existing resolver, fetches it to a path Android gives (resume-safe: temp file, then rename), tags it with ytm-core's tagging (title, artist, album, cover), and reports progress through a callback interface. Support cancel. Rust tests with recorded data where the existing download tests do.
2. A WorkManager worker runs downloads as foreground work with a progress notification (cancel action), one song at a time, retrying on network loss, constrained by a "Wi-Fi only" setting.
3. Download a song from its More menu, and a whole album or playlist from its screen. Store files in app-specific storage by default; a setting saves to MediaStore.Audio instead (visible to other apps).
4. A Downloads screen in Library: in progress (with progress and cancel), done (play, delete), failed (retry). Track state in a Room table keyed by video id.
5. Offline playback: when a song is downloaded, the playback service plays the local file instead of resolving it, so it works in airplane mode. Show a downloaded badge on songs in lists.
Verify with ./gradlew assembleDebug and the workspace cargo tests. No emulator. Small commits; don't push. Finish with a device test checklist.
```

Done (PR #8). CI caught two problems: a clippy `type_complexity` error, and a Windows-only failure because `sync_all()` was called on a read-only handle. Later prompts add clippy to the checks Codex runs.

### 9. Jam, M6 (GPT-6.2-Astra, medium)

```
Read docs/android/PLAN.md "Step 5" (Jam) and "M6", crates/ytm-core/src/jam.rs, crates/ytm-desktop/src/ui/jam.rs (desktop behaviour: host/join, sync rules, who controls playback), crates/ytm-ffi/src/lib.rs, and android/playback.
Create branch `m6-jam` from main. Same server and protocol v1; no server changes. Function first; plain Material UI.
1. FFI: export Jam host/join/leave and the actions the desktop sends, with a JamEvents callback interface for room state, members, queue and playback updates. Reuse jam.rs; don't reimplement the protocol in Kotlin. Handle reconnects the way the desktop does. Rust tests where jam.rs already has them.
2. Playback service: while in a Jam, apply remote play/pause/seek/skip/queue changes to ExoPlayer with the desktop's sync tolerance, and send local actions to the room. Keep it working with the screen off and the app in the background.
3. UI: a Jam entry in Now Playing (host a room, join with a code or link, leave), a room sheet with members and the share code, and a banner in the mini player while in a room. Open ytm-rs Jam links with an intent filter.
Verify with ./gradlew assembleDebug, workspace cargo tests and cargo clippy --all-targets -- -D warnings. No emulator. Small commits; don't push. Finish with a device test checklist, including one with the desktop app and the phone in the same room.
```

Done (PR #9).

### 10. Recognize song and Spotify transfer, M6 (GPT-6.2-Sol, medium)

```
Read docs/android/PLAN.md "Step 3" (Spotify sign-in), "Step 5" (Recognize, Spotify transfer) and "M6", crates/ytm-core/src/recognize/{shazam.rs,signature.rs}, crates/ytm-core/src/transfer/, the desktop UI for both in crates/ytm-desktop/src/ui/ (search for recognize and transfer), and crates/ytm-ffi/src/lib.rs.
Create branch `m6-recognize-transfer` from main. Function first; plain Material UI.
1. Recognize: FFI that takes PCM samples (sample rate, mono i16) and returns the Shazam match mapped to a YouTube Music song, reusing signature.rs and shazam.rs. On Android, record with AudioRecord (RECORD_AUDIO runtime permission, explain if denied) for the same length the desktop uses, show listening/progress, then show the result with Play and Add to queue. Handle "no match" and offline.
2. Spotify transfer: sign in to Spotify in a WebView the same way GoogleSignInActivity does (HTTPS spotify.com only, read cookies via CookieManager, clear WebView cookies after hand-off, keep secrets in SecretStore). FFI for listing Spotify playlists/liked songs and running a transfer with a progress callback and cancel, reusing transfer/. UI: pick playlists, start, progress, results with not-found songs listed. Keep it running if the screen turns off (foreground work), like the downloads worker.
3. Entry points: Recognize from Search's top bar, Spotify transfer from Library.
Verify with ./gradlew assembleDebug, workspace cargo tests and cargo clippy --workspace --all-targets -- -D warnings. No emulator. Small commits; don't push. Finish with a device test checklist.
```

Done (PR #10).

### 11. Release builds, M7 (GPT-6.2-Sol, medium)

```
Read docs/android/PLAN.md "Build and CI" and "M7", .github/workflows/{tests.yml,release.yml}, android/ (all build.gradle.kts files) and android/core-bridge/build-rust.sh.
Create branch `m7-release` from main.
1. Release build: enable R8 minify and resource shrinking for app; add the keep rules UniFFI/JNA need (generated uniffi.ytm_ffi classes, com.sun.jna, callback interfaces), and whatever Media3, Room, WorkManager and DataStore need. The Rust .so is built with --release (fat LTO) and stripped. Split APKs per ABI (arm64-v8a, armeabi-v7a, x86_64) plus a universal APK; add armeabi-v7a to the Rust targets.
2. Signing: read keystore path/passwords/alias from environment variables (or a gitignored keystore.properties locally); without them, release builds fall back to debug signing so local builds still work. Never commit a keystore. Document how to create one in docs/android/RELEASE.md.
3. CI: in release.yml, add an Android job that builds signed release APKs from GitHub secrets (ANDROID_KEYSTORE_BASE64, ANDROID_KEYSTORE_PASSWORD, ANDROID_KEY_ALIAS, ANDROID_KEY_PASSWORD) and attaches them to the same GitHub release as the desktop builds. Keep tests.yml's assembleDebug job as is.
4. Version: versionName from the workspace version in Cargo.toml, versionCode derived from it, so desktop and Android releases match.
Verify with ./gradlew assembleRelease locally (debug-signed fallback) and report each APK's size. Check the release APK's dex still contains the uniffi.ytm_ffi and JNA classes. No emulator. Small commits; don't push. Finish with a device test checklist for the release APK.
```

Done (PR #11). The release APK for arm64 is 13.5 MiB, against 70.8 MiB for the debug build. The release workflow attaches the desktop builds even when the Android job fails, which it does until the signing secrets are set.

### Not yet tested on a device

Downloads, Jam, Recognize, Spotify transfer and the release APK still need the checklists from their Codex reports run on a phone.

## Still to do

### 12. Matching the desktop look (Terra)

Attach `docs/readme/v2/*.jpg` and a current screenshot from the phone.

```
Here are screenshots of the desktop app and of the current Android screen.
Adapt the Android Now Playing and Home screens to a phone-sized version of this look: spacing, typography, art-derived accent colour (see crates/ytm-desktop/src/theme.rs and preset.rs for how colours are derived). Keep Material 3 components; don't copy desktop-only elements (title bar, sidebar). Show before/after screenshots.
```

Karaoke lyrics (porting the timing in `crates/ytm-desktop/src/ui/karaoke.rs`), the animated album-art backdrop and Cast are also still to do.

### 13. Translations (Luna)

```
Convert locales/*/ Fluent strings used by the Android app into android/app/src/main/res/values-*/strings.xml with a script in scripts/, keeping keys stable.
```

## Working with Codex

- Run one milestone per session, and commit before switching models.
- Start hard tasks with "propose first, wait for approval".
- Paste exact errors and logcat output instead of describing them.
- Ask Codex to run `cargo clippy --workspace --all-targets -- -D warnings` as well as the tests. CI fails on clippy warnings.
- Workspace tests turn on every crate's features at once. The release builds `ytm-desktop` on its own, so a feature one crate uses but only another crate enables only breaks there. `tests.yml` now checks the desktop crate on its own to catch that.
