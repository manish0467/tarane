# F-Droid

F-Droid builds Tarane from this repository and signs it with its own key, so the F-Droid app
and the GitHub APKs can't update each other: someone switching has to uninstall first.

## What the repository already has

- **Store listing:** `fastlane/metadata/android/en-US/` (title, descriptions, icon, and a
  changelog per version code). Add `changelogs/<version code>.txt` with each release, and
  phone screenshots under `images/phoneScreenshots/` (1.png, 2.png, ...) when there are some.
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

## Anti-features F-Droid will show

- **NonFreeNet:** the app depends on YouTube Music, and optional features on other services.
- **Tracking:** Google sign-in sends the account's email, name and handle to the sign-up list.
