# Contributing to Tarane

Bug reports, ideas and fixes are welcome.

- **Bugs and ideas:** [open an issue](https://github.com/manish0467/tarane/issues/new). For a bug, say what you did, what you expected and what happened, with your phone, Android version and Tarane's version.
- **Code:** for anything bigger than a small fix, open an issue first so we can agree on it. One pull request, one change.
- **Before a pull request:** the checks in [Building from source](README.md#building-from-source) have to pass, and you should try the change on a phone or emulator and say what you tried.
- **Contributor credit (mandatory):** Every merged contributor is added to [CONTRIBUTORS.md](CONTRIBUTORS.md) and thanked in the GitHub release notes for the version that ships their work (automated in `.github/workflows/release.yml`).
- Tarane is GPL-3.0-only: by contributing you agree your work is released under it.
- Follow the [code of conduct](CODE_OF_CONDUCT.md). Use [private reporting](SECURITY.md)
  for sensitive issues. [Translation guide](TRANSLATING.md) · [Test checklist](docs/android/beta-tests.md).
- Website changes: run `npm ci`, `npm test` and `npm run check` inside `tarane-site/`.
  Use synthetic requests only. Never attach a database export or real confirmation link.
