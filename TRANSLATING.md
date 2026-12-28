# Translating Tarane

The Rust core uses Fluent files in `locales/`. Start from the matching `en-US`
file and change only the messages you can verify. Preserve message IDs,
variables such as `{ $name }`, selectors, plurals and formatting. Use the existing
locale directory spelling. New locales also need runtime registration and testing.

Android resources live in each module's `src/main/res/values/`. Use the same
resource names, placeholder positions and XML escaping in the language-specific
directory. Some Compose labels are still inline. Please open an issue before a
large extraction. Store copy lives separately under `fastlane/metadata/android/`.

Test a small screen, large text, long titles and right-to-left layout when relevant.
Include the locale, screenshots with personal details removed, and any untranslated
fallbacks in the pull request. See [contributing](CONTRIBUTING.md).
