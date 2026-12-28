# Reviewing a release's notices

Run `cd android && ./gradlew :app:generateReleaseNotices` with JDK 21, Python 3,
Cargo and the Android SDK installed. Inspect `app/build/generated/legal/licenses/`.
Verify that the release build packages this directory with the Inter licence.

For crates that omit notices from their published packages, `licenses/upstream.json`
maps the packaged `.cargo_vcs_info.json` revision to the original repository and files.
Store unmodified copies under `licenses/<repository>/`. Only the exact revision is used.
For Guava, the inherited licence is checked against the `guava-parent` POM versions
26.0-android and 33.3.1-android. Review new versions before updating these references.

## Development build review, 2026-12-28

The reviewed inventory contains 276 Cargo packages and 193 Android components.
The release task fails if an inventory entry lacks the required notice or licence
metadata. It includes the patched Askama build dependency. For
[`smptera-format-identifiers-rust` 0.4.0](https://github.com/dholroyd/smptera-format-identifiers-rust/tree/7f412171861df3d0cbea8e002052ce9968984ae5/smptera-format-identifiers-rust)
the manifest names David Holroyd and declares `MIT/Apache-2.0` (Cargo's historical
syntax for alternatives). Neither the packaged crate nor the pinned source provided a
separate notice. Tarane selects Apache-2.0 and includes the [full text](../licenses/Apache-2.0.txt)
from [Apache](https://www.apache.org/licenses/LICENSE-2.0.txt), author, source and
SMPTE Registration Authority attribution. This decision is version and revision specific.

The generated Rust constants are four-byte format identifiers. The registration
descriptions appear in doc comments. Tarane ships compiled code, and `git archive`
does not include the registry crate, its Rustdoc or the [registry mirror](https://github.com/dholroyd/smptera-format-identifiers).
The 70 long description prefixes checked against the three 1.3.0 release libraries
and both local development libraries had no matches.
Reassess the data terms before distributing those descriptions, docs or a database copy.

## Per-release checks

1. Read the review section of `THIRD_PARTY.txt`. Find missing licence or copyright
   notices in the exact upstream package, including its native libraries. Preserve
   required texts, attributions, modifications and source links. Document exceptions.
2. Compare `lib/` for each APK against the resolved runtime graph. Check JNA/libffi,
   AndroidX native libraries, the Rust bridge and QuickJS separately. POM links alone
   may be insufficient. Confirm that the EJS bundle retains both dependency notices.
3. Inspect `tarane-<version>-source.tar.gz` from a fresh directory. Verify lockfiles,
   build recipes, modifications and access to exact dependency sources. Archive
   required corresponding sources separately if upstream links are insufficient.
4. Review icon, font, cover, lyric and screenshot rights. Never infer media permission
   from a software licence. Record the tag, reviewer, evidence and unresolved items
   in the release review before wider publication.
