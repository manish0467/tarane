<div align="center">
  <img src="docs/press/banner.png" alt="Tarane — a music player for Android">
  <p>
    <a href="https://tarane.gettarane.workers.dev">Website</a> ·
    <a href="https://github.com/manish0467/tarane/releases/latest">Download</a> ·
    <a href="PRIVACY.md">Privacy</a> · <a href="SECURITY.md">Security</a> ·
    <a href="docs/distribution.md">Verify an APK</a> · <a href="CHANGELOG.md">Changes</a>
  </p>
  <p>
    <a href="https://github.com/manish0467/tarane/releases">
      <img src="https://img.shields.io/github/downloads/manish0467/tarane/total?style=flat-square&label=Downloads" alt="GitHub all releases downloads">
    </a>
  </p>
</div>

Tarane plays YouTube Music on Android with a Kotlin and Jetpack Compose interface over a
Rust core. No Tarane account is required. **Version 1.3.0** reports Google sign-ins to the
developer and counts listening sessions automatically. The development build removes sign-in
reports. Playback still contributes automatically to the website count using a temporary
random ID. [Privacy and deletion requests](PRIVACY.md).

<p align="center">
  <img width="29%" src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" alt="Tarane Android screenshot 1">
  <img width="29%" src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" alt="Tarane Android screenshot 2">
  <img width="29%" src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" alt="Tarane Android screenshot 3">
</p>

## Features

- Home, search, artists, albums, playlists and charts, from YouTube Music itself.
- Sign in with Google to get your library, likes and playlists. Reorder or sort your own playlists.
- Soundtracks: search a show or film for its official soundtrack albums and playlists of its songs.
- Background playback, a queue, and synced lyrics that fill in word by word (karaoke) when the source times its words.
  Hold a word in the lyrics to see what it means.
- Offline: downloads, kept together as one Offline playlist, Smart Offline's mix of what you play most, and a song cache that keeps what you play
  (Settings › Song cache). Pages you've opened open without a connection, with songs that aren't on the phone greyed out;
  Home offers an offline mix of everything on the phone, and Search finds those songs. The next songs in the queue are
  saved as you listen, and likes and playlist changes made offline sync when you're back.
- Browse YouTube Music's own playlists: hits and Hotlists, India, around the world, moods, decades and genres.
- A 10-band equalizer with presets, and a now-playing widget for the home screen.
- **Listen together:** start a room, share the link, and everyone hears the same song at the same moment.
  Jam stats show who you listen with most and for how long, and History keeps what each Jam played.
- Skip the non-music parts of music videos (SponsorBlock), and scrobble to Last.fm or ListenBrainz.
- Bring playlists over from Spotify.
- Android Auto: browse Home, your Library and Downloads in the car, search, or ask for a song by voice.

## Install

Download the APK from the [latest release](https://github.com/manish0467/tarane/releases/latest)
(`android-universal` works on every phone; `arm64-v8a` is smaller and fits most), or get automatic updates with
[Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/manish0467/tarane). Android 8.0 or newer.

Every release is signed with the same key, so an update installs over the app you have. Verify downloads with `SHA256SUMS.txt` on the release page; the signing certificate SHA-256 fingerprint is:

```
C3:F1:1E:13:70:0B:02:91:96:A3:88:D5:3D:C4:CC:CE:15:69:6B:95:34:7C:F3:E1:60:1E:F6:43:53:E9:98:71
```

## Building from source

You need JDK 21, Python 3 for release notices, the Android SDK (platform 37.2, NDK 27.2.12479018), the Rust toolchain and
`cargo-ndk`:

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk --locked
cd android
./gradlew assembleDebug
```

Gradle builds the Rust core (`crates/ytm-core`, through the `crates/ytm-ffi` bridge) for each
phone architecture. Checks, as in CI:

```sh
cargo test --locked --workspace
cargo clippy --locked --workspace --all-targets -- -D warnings
cd android && ./gradlew testDebugUnitTest
```

[Release builds](docs/android/RELEASE.md) · [Known issues](KNOWN_ISSUES.md) ·
[Contribute](CONTRIBUTING.md) · [Translations](TRANSLATING.md) · [Press kit](docs/press/README.md)

## Layout

| Folder | What it is |
| --- | --- |
| `android/` | The app (Kotlin, Jetpack Compose, Media3) |
| `crates/ytm-core/` | The Rust core: YouTube Music, playback streams, lyrics, Listen together |
| `crates/ytm-ffi/` | The bridge between Kotlin and the core (UniFFI) |
| `server/` | The Listen together relay and the listener count, a Cloudflare Worker in Rust |
| `tarane-site/` | The website, static files on Cloudflare |

## Credits

Tarane is built on [ytm-rs](https://github.com/grapedjuice/ytm-rs) by grapedjuice and its
contributors, whose Rust core, translations and Android work it continues. Also:

- [Pedro Manoel (@ichin23)](https://github.com/ichin23) added opt-in YouTube watch history on Android and improved its handling of account checks, opt-out, and retries.
- Signed-in stream URLs are decoded with yt-dlp's [EJS](https://github.com/yt-dlp/ejs) solver running in QuickJS.
- Synced lyrics come from [Better Lyrics](https://github.com/better-lyrics).
- Word meanings come from [Wiktionary](https://www.wiktionary.org/) (CC BY-SA 4.0), through the [Free Dictionary API](https://freedictionaryapi.com/).
- Song recognition, in the core though not yet in the app (see [ROADMAP.md](ROADMAP.md)), uses code from [SongRec](https://github.com/marin-m/SongRec) (GPL-3.0).
- The relay is built with [workers-rs](https://github.com/cloudflare/workers-rs) on Cloudflare Durable Objects.

Tarane isn't made by, or connected with, YouTube or Google.

## License & Brand

Source code is licensed under [GPL-3.0-only](LICENSE). See [NOTICE](NOTICE) and
[third-party components](THIRD_PARTY.md). The **Tarane** and **Tansen** names,
icon and `app.tarane` identity are covered by [TRADEMARK.md](TRADEMARK.md).
