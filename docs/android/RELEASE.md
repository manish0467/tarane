# Releasing Tarane

## Signing

Every release is signed with Tarane's key (`CN=Tarane, O=Tarane`, SHA-256
`C3:F1:1E:13:70:0B:02:91:96:A3:88:D5:3D:C4:CC:CE:15:69:6B:95:34:7C:F3:E1:60:1E:F6:43:53:E9:98:71`).
Android installs an update only over an app signed with the same key, and the website's
`/.well-known/assetlinks.json` names the same fingerprint, so keep the keystore backed up and
never change it.

For a signed local build, put these in the gitignored `android/keystore.properties` (or the
environment): `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`,
`ANDROID_KEY_PASSWORD`. Without them Gradle signs with the local debug key.

The release workflow needs the same four as repository secrets, with the keystore itself as
`ANDROID_KEYSTORE_BASE64` (`base64 -w0 keystore.jks`) instead of a path.

## Versions

`version` in `[workspace.package]` of `Cargo.toml` is the app's version name. The version code is
`major × 1,000,000 + minor × 1,000 + patch`. Stable patch numbers range from 0 to 900.
Codes must always increase. `X.Y.0-beta.N` uses the target stable code minus 100 plus
N (1–99). For example, `1.4.0-beta.1` is 1003901, and `1.4.0` is 1004000.
Never introduce a beta after its target stable has shipped. Beta tags publish GitHub
prereleases only. Install manually; the updater and F-Droid stay on stable.

## Publishing

1. Raise `version` in `Cargo.toml`, and `version-code` under `[workspace.metadata.android]` to
   match (Gradle refuses a mismatch; F-Droid reads it). Run `cargo metadata` so `Cargo.lock`
   follows, add `fastlane/metadata/android/en-US/changelogs/<version code>.txt`, commit, merge
   to `main`.
2. Tag that commit `vX.Y.Z`, the same version, and push the tag.
3. The Release workflow requires Rust, Android, site and audit checks, checks the tag matches, builds the four signed APKs
   (`tarane-X.Y.Z-android-{arm64-v8a,armeabi-v7a,x86_64,universal}.apk`) and publishes them, with
   `SHA256SUMS.txt`, notices and matching source as a GitHub release. It checks the package,
   version, certificate and required files and attests public tagged builds.
   The website's download buttons pick up the stable universal APK.
   The workflow requires a short changelog for F-Droid. To publish longer notes on GitHub, add
   `docs/releases/<version>.md`. The app's update dialog reads the GitHub notes and supports
   `- ` or `• ` bullets, `**bold**`, and a `**Heading**` line on its own.

Running the workflow by hand on `main` builds the APKs without publishing; they're kept as a workflow artifact.
Complete the [launch checks](../launch.md) before tagging. Rehearse with an unsigned
`-Pfdroid` build on stable. Never put release signing material in a pull request.
