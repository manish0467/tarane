# Installing and updating Tarane

Use [GitHub Releases](https://github.com/manish0467/tarane/releases/latest) or the
[Tarane website](https://tarane.gettarane.workers.dev/). Android 8 or newer is required.
`universal` includes all supported libraries. `arm64-v8a` fits most current phones,
`armeabi-v7a` is for 32-bit ARM and `x86_64` is useful on emulators.

1. [Verify the download](../CODE_SIGNING.md) before installation.
2. Allow installation from the browser or file manager you used. Open the APK.
   Revoke that permission after installing.
3. Keep the same signing channel for updates. Use Settings → About to check manually.

## Beta participation and recovery

Choose a clearly labelled prerelease manually from [all releases](https://github.com/manish0467/tarane/releases).
Read its notes and back up supported data first. The beta uses the same package and
signer and upgrades your existing app. The next higher stable version can replace it.
Normal automatic updates never select a beta.

Android normally blocks downgrades. If a build fails, keep your data, report the
regression and wait for a higher-code fix. Reverting by uninstalling deletes local
data, sessions and downloads. Maintainers should revert the faulty change in source
and publish a verified higher-code fix, preserving the original tag for diagnosis.

The [F-Droid recipe](android/FDROID.md) and the optional self-hosted index are
separate. A store-built APK may use another signing key.
