# F-Droid

The checked-in submission recipe targets the published 1.3.0 tag and retains its
tracking disclosure. Retain `Tracking` when sign-in reporting is removed because
the website listener count remains automatic. See [privacy](../../PRIVACY.md).

## Optional self-hosted index

The repository uses GitHub Pages with the Actions source. The `github-pages`
environment allows `main` and version tags. It holds `FDROID_KEYSTORE_BASE64`
(PKCS12), `FDROID_KEYSTORE_PASSWORD` (shared by store and key) and `FDROID_KEY_ALIAS`.
Keep an encrypted offline backup of the keystore and its password. GitHub cannot
export these secrets. The **index** certificate SHA-256, pinned in `scripts/sign-fdroid.sh`, is:

```
ADB60DB78702C75D3F52AEA9AA1AADFB9BD6195385A2275BDC94D162DA6F76BD
```

The [APK signer](../../CODE_SIGNING.md) is separate. Check the index fingerprint
before trusting `https://manish0467.github.io/tarane/fdroid/repo` after publication.
The repository variable `FDROID_PAGES=true` enables publication on stable tag pushes.
Set it to `false` to pause automatic publication. Manual publication is restricted to
`main`. Only use the workflow that calls `scripts/sign-fdroid.sh`; older revisions
incorrectly reused the APK key.

The stable workflow calls `fdroid-repo.yml` directly because releases created with
`GITHUB_TOKEN` do not normally trigger a second release event. Only the universal APK
is indexed to avoid four packages with the same version code. Its first run requires
a stable release with the new notice assets. Verify the signed index with a clean
client before advertising its URL.

The local rehearsal used the verified 1.3.0 universal APK to test signing and
index integrity in isolation. It lacks the new notice files, so the publication
workflow rejects it. Keep that check enabled.

If accepted in F-Droid's catalogue, F-Droid builds Tarane from this repository and signs it with its own key, so the F-Droid app
and the GitHub APKs can't update each other: someone switching has to uninstall first.

## What the repository already has

- **Store listing:** `fastlane/metadata/android/en-US/` (title, descriptions, icon, and a
  changelog per version code, and phone screenshots in `images/phoneScreenshots/`, shown in
  name order). Add `changelogs/<version code>.txt` with each release.
- **A build for F-Droid:** `-Pfdroid` (the recipe's `gradleprops: [fdroid]`) sets
  `BuildConfig.SELF_UPDATE` to false, which turns off the GitHub update check and hides its
  settings, and makes the release one unsigned universal APK,
  `app/build/outputs/apk/release/app-release-unsigned.apk`, for F-Droid to sign. Try it with
  `cd android && ./gradlew assembleRelease -Pfdroid`.
- **The version code in `Cargo.toml`:** `version-code` under `[workspace.metadata.android]`,
  which F-Droid reads to find new versions (Gradle checks it agrees with `version`).
- **No non-free libraries:** no Google Play services or Firebase.

## Submitting

1. Release 1.0.2 or later (the first version whose `-Pfdroid` build is unsigned), as in
   RELEASE.md.
2. Fork https://gitlab.com/fdroid/fdroiddata, copy `docs/android/fdroid/app.tarane.yml` to
   `metadata/app.tarane.yml` on a new branch, push it, and open a merge request with the
   "App inclusion" template. F-Droid's CI builds it; fix anything it reports.
3. After that, new tags are picked up on their own: F-Droid reads `version` and `version-code`
   from `Cargo.toml` at each new `vX.Y.Z` tag.

## Reproducible builds

- `android/app/build.gradle.kts` sets `dependenciesInfo { includeInApk = false; includeInBundle = false }` and enables deterministic archive timestamps and file ordering (`isPreserveFileTimestamps = false`, `isReproducibleFileOrder = true`).
- `android/core-bridge/build-rust.sh` sets `--remap-path-prefix` for the repo, Cargo, Rustup, and NDK paths plus `-C link-arg=-Wl,--build-id=none` so `libytm_ffi.so` does not embed machine-specific paths or build IDs.
- To verify a clean F-Droid build locally:
  ```sh
  cd android && ./gradlew assembleRelease -Pfdroid
  ```
- When ready to enable F-Droid **Reproducible Builds** with your own signing key (`AllowedAPKSigningKeys` + `Binaries:`), publish a release whose universal APK is built with identical flags (note: `-Pfdroid` disables `BuildConfig.SELF_UPDATE`, so to match an upstream signed APK byte-for-byte, either publish a separate `-Pfdroid` signed APK asset in GitHub Releases or omit `Binaries:` and let F-Droid sign it).

## Anti-features F-Droid will show

- **NonFreeNet:** the app depends on YouTube Music, and optional features on other services.
- **Tracking:** playback automatically contributes to the website count. Version 1.3.0 also reports Google sign-ins.
