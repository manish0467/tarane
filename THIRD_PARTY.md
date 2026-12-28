# Third-party components

Tarane continues [ytm-rs](https://github.com/grapedjuice/ytm-rs) by grapedjuice and
contributors under GPL-3.0-only. See [NOTICE](NOTICE), [LICENSE](LICENSE) and
[CONTRIBUTORS.md](CONTRIBUTORS.md). Parts of the player design follow BitChord.

| Component | Where to check |
| --- | --- |
| SongRec 0.8.2, GPL v3 | [Fingerprinting port and modification history](crates/ytm-core/src/recognize/signature.rs), [original](https://github.com/marin-m/SongRec) |
| yt-dlp EJS 0.8.0, Unlicense | [Solver bundles](assets/ejs) include Meriyah 6.1.4 (ISC) and Astring (MIT) notices. See [integration](crates/ytm-core/src/jsc.rs). |
| QuickJS-NG and rquickjs, MIT | [Bindings](https://github.com/DelSkayn/rquickjs) and [native source](https://github.com/quickjs-ng/quickjs); exact versions in Cargo.lock |
| MPEG-TS format identifiers | David Holroyd, `smptera-format-identifiers-rust` 0.4.0, Apache-2.0 option. [SMPTE Registration Authority](https://smpte-ra.org/registered-mpeg-ts-ids) · [Review](docs/notice-review.md) |
| Modified build and relay dependencies | [Askama derive and Workers Rust SDK patches](vendor/README.md), with upstream notices in their source directories |
| AndroidX, Compose and Media3 | [AndroidX](https://github.com/androidx/androidx) and [Media3](https://github.com/androidx/media), Apache-2.0; see resolved Android inventory for individual modules |
| JNA 5.17.0, including libjnidispatch | [JNA licensing](https://github.com/java-native-access/jna/blob/5.17.0/LICENSE), Apache-2.0 or LGPL-2.1-or-later; review native libffi notices |
| Inter | SIL Open Font License 1.1, [app](android/app/src/main/assets/licenses/Inter-OFL.txt) and [site](tarane-site/public/fonts/LICENSE-inter.txt) |
| Dictionary | [Wiktionary contributors](https://www.wiktionary.org/), CC BY-SA 4.0 via [Free Dictionary API](https://freedictionaryapi.com/). Preserve attribution and share-alike terms when redistributing definitions. |

Release builds place `LICENSE`, `NOTICE`, this guide, `Inter-OFL.txt` and the generated
`THIRD_PARTY.txt` inside `assets/licenses/`. The inventory includes transitive and build
dependencies, the Rust notice files found at build time, and licence references from cached
Android POMs. A missing notice or a licence declaration requires human review. See
[the review procedure](docs/notice-review.md). Online catalogues, lyrics, logos and cover
art have their own rights holders. The code licence does not grant rights to that content.
