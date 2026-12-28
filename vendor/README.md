# Local dependency changes

Both patches retain upstream licences, versions and original manifests. The
checksums below refer to the **original crates.io archives**. Cargo does not
check registry advisories against local paths, so check these projects for
updates at each release. The patches remove unused or obsolete dependencies;
no RustSec advisory is ignored.

`askama_derive/src/input.rs` also drops an unused private `ResultIter` helper
and its import, which caused a dead-code warning when built as a local dependency.

| Package | Original archive SHA-256 | Changes and removal criteria |
| --- | --- | --- |
| [askama_derive 0.13.1](https://crates.io/crates/askama_derive/0.13.1) | `d661e0f57be36a5c14c48f78d09011e67e0cb618f269cca9f2fd8d15b68c46ac` | `Cargo.toml` and `src/config.rs` switch the config feature to `toml` with parsing and Serde. UniFFI requires this feature. Remove the patch when UniFFI resolves an Askama release free of [basic-toml](https://rustsec.org/advisories/RUSTSEC-2026-0374.html). Regenerate Kotlin bindings and build Android. |
| [worker 0.8.7](https://crates.io/crates/worker/0.8.7) | `4057bce8ec66c80b7e270d884c312e2a4ff60eb997fd02936656106c06a964e5` | [Jam relay](../server/vendor/worker) uses Rsht's patch to `Cargo.toml`, `src/date.rs` and `src/durable.rs`. Only Chrono conversions and timezone support require [chrono](https://rustsec.org/advisories/RUSTSEC-2026-0543.html). Leave both features off. Remove once the upstream default dependency tree omits Chrono. Test `wasm32-unknown-unknown`. |

When updating, remove each `[patch.crates-io]` entry and the corresponding
directory together, regenerate its lockfile and run the checks in `AGENTS.md`.
