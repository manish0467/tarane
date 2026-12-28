# Working on Tarane

- Android is a multi-module Kotlin/Compose app. `android/core-bridge/build-rust.sh`
  builds `crates/ytm-ffi` and generates UniFFI bindings from the Rust sources.
  Edit source, never generated files. Use JDK 21 and the toolchains in README.md.
- For core changes run `cargo test --locked --workspace` and
  `cargo clippy --locked --workspace --all-targets -- -D warnings`. From `android/`
  run `./gradlew testDebugUnitTest assembleDebug`. Check release notices with
  `./gradlew :app:generateReleaseNotices`. Report skipped device tests explicitly.
- The Jam relay in `server/` has its own lockfile, as does `server/smoke`.
  `tarane-site/` serves the site and stable release metadata. Use `npm ci`,
  `npm test` and `npm run check` there. Use local or isolated test databases.
- Keep automatic playback counting separate from sign-in and email. Send only a
  temporary session ID and stop flag. Never import historical account addresses
  into a mailing list. Keep email consent off by default and out of backups.
  Do not print or commit credentials or private links.
- Preserve APK checksum, identity and certificate checks. Keep beta tags out of
  stable update feeds. Record new third-party assets and network requests.
- Preserve local work. Get explicit approval before publishing, deploying,
  changing production data or sending messages. See `docs/launch.md`.
