# F-Droid

F-Droid builds Tarane from this repository and signs it with its own key, so the F-Droid app
and the GitHub APKs can't update each other: someone switching has to uninstall first.

## What the repository already has

- **Store listing:** `fastlane/metadata/android/en-US/` (title, descriptions, icon, and a
  changelog per version code). Add `changelogs/<version code>.txt` with each release, and
  phone screenshots under `images/phoneScreenshots/` (1.png, 2.png, ...) when there are some.
- **No self-updater in F-Droid's build:** building with `-Pfdroid` sets
  `BuildConfig.SELF_UPDATE` to false, which turns off the GitHub update check and hides its
  settings. F-Droid's recipe passes it (`gradleprops: [fdroid]`).
- **No non-free libraries:** no Google Play services or Firebase.

## Submitting

1. Release 1.0.1 or later (the first version with `-Pfdroid`), as in RELEASE.md.
2. Fork https://gitlab.com/fdroid/fdroiddata, copy `docs/android/fdroid/app.tarane.yml` to
   `metadata/app.tarane.yml`, and check it builds with `fdroid build -v -l app.tarane`
   (F-Droid's docs explain the build server setup).
3. Open a merge request. Automatic updates are off in the draft (`AutoUpdateMode: None`):
   F-Droid can't read the version code from a tag, since Gradle computes it from `Cargo.toml`.
   Ask the reviewers how they'd like it found; writing the code into a file Gradle reads
   would be one way.

## Anti-features F-Droid will show

- **NonFreeNet:** the app depends on YouTube Music, and optional features on other services.
- **Tracking:** Google sign-in sends the account's email, name and handle to the sign-up list.
