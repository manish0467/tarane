#!/usr/bin/env bash
set -euo pipefail

export ANDROID_NDK_HOME="$1"
export CARGO_TARGET_DIR="$PWD/target/ndk"
cargo ndk -P 26 -t arm64-v8a -t x86_64 -o "$2" build --locked --lib -p ytm-ffi

CARGO_TARGET_DIR="$PWD/target/bindgen" cargo run --locked -p ytm-ffi \
    --features bindgen --bin uniffi-bindgen -- generate \
    --library "$2/arm64-v8a/libytm_ffi.so" --language kotlin \
    --out-dir "$3" --no-format --metadata-no-deps

# Narrow Kotlin 2.4's diagnostics to handwritten code for these UniFFI 0.29 templates.
generated="$3/uniffi/ytm_ffi/ytm_ffi.kt"
sed 's/@file:Suppress("NAME_SHADOWING")/@file:Suppress("NAME_SHADOWING", "REDUNDANT_CALL_OF_CONVERSION_METHOD", "UNUSED_EXPRESSION")/' \
    "$generated" > "$generated.tmp"
mv "$generated.tmp" "$generated"
