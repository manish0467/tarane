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
`major × 1,000,000 + minor × 1,000 + patch`, so it must only go up.

## Publishing

1. Raise `version` in `Cargo.toml`, and `version-code` under `[workspace.metadata.android]` to
   match (Gradle refuses a mismatch; F-Droid reads it). Run `cargo metadata` so `Cargo.lock`
   follows, add `fastlane/metadata/android/en-US/changelogs/<version code>.txt`, commit, merge
   to `main`.
2. Tag that commit `vX.Y.Z`, the same version, and push the tag.
3. The Release workflow checks the tag matches, builds the four signed APKs
   (`tarane-X.Y.Z-android-{arm64-v8a,armeabi-v7a,x86_64,universal}.apk`) and publishes them, with
   `SHA256SUMS.txt`, as a GitHub release. The website's download buttons pick up the universal APK.
   The workflow requires a short changelog for F-Droid. To publish longer notes on GitHub, add
   `docs/releases/<version>.md`. The app's update dialog reads the GitHub notes and supports
   `- ` or `• ` bullets, `**bold**`, and a `**Heading**` line on its own.

Running the workflow by hand builds the APKs without publishing; they're kept as a workflow artifact.
