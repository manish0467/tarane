# Android release builds

Use JDK 21, SDK platform 37.2, NDK 27.2.12479018, and `cargo-ndk`. Install the Rust targets for the same toolchain Gradle will use.

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk --locked
cd android
./gradlew assembleRelease
```

Gradle writes three ABI-specific APKs and a universal APK under `android/app/build/outputs/apk/release/`. The release uses R8 and resource shrinking, and the Rust library uses the workspace's fat-LTO release profile. Gradle reads `versionName` from `[workspace.package]` in `Cargo.toml`. The version code is `major × 1,000,000 + minor × 1,000 + patch`.

## Distribution key

Generate a private keystore outside the repository and back it up securely. The command prompts for the passwords.

```sh
keytool -genkeypair -keystore "$HOME/ytm-release.jks" -storetype JKS \
  -alias ytm-release -keyalg RSA -keysize 4096 -validity 10000
```

Use the same certificate for future releases so Android can install updates over existing copies. Keep the keystore and its credentials out of Git.

For a locally distribution-signed build, set these four environment variables or put them in the gitignored `android/keystore.properties` using Java properties syntax:

- `ANDROID_KEYSTORE_PATH` is the absolute path to the keystore.
- `ANDROID_KEYSTORE_PASSWORD` is the keystore password.
- `ANDROID_KEY_ALIAS` is the alias created with `keytool`.
- `ANDROID_KEY_PASSWORD` is the password for that alias.

With no signing settings Gradle uses your local debug key, which is suitable for testing. Android requires the same signing certificate for an in-place update, including when switching between ABI-specific and universal APKs.

## GitHub releases

Set `ANDROID_KEYSTORE_BASE64` to the base64-encoded contents of the distribution keystore. For example, on Linux use `base64 -w0 "$HOME/ytm-release.jks"` and store its output directly as the GitHub secret. Also set `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD` as repository secrets.

A tagged release builds and attaches all four APKs alongside the desktop artifacts. The Android job requires all four secrets and removes its temporary keystore after the build. For a typical ARM64 phone, install the `android-arm64-v8a` APK. The universal APK works across all three supported ABIs.
