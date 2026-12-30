#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [[ -n ${TOMEKI_NATIVE_ROOT:-} && "$TOMEKI_NATIVE_ROOT" -ef "$repo_root" ]]; then
    repo_root="$TOMEKI_NATIVE_ROOT"
fi
tomeki_ndk="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-${ANDROID_NDK_LATEST_HOME:-}}}"
if [[ ! -d "$tomeki_ndk/toolchains/llvm/prebuilt" ]]; then
    printf '%s\n' 'Set ANDROID_NDK_HOME to an installed Android NDK.' >&2
    exit 1
fi
export ANDROID_NDK_HOME="$tomeki_ndk"

case "$(uname -s)" in
    Linux) host=linux-x86_64 ;;
    Darwin) host=darwin-x86_64 ;;
    *) printf '%s\n' 'Prepare the Android native libraries on Linux, macOS, or WSL.' >&2; exit 1 ;;
esac

sysroot="$tomeki_ndk/toolchains/llvm/prebuilt/$host/sysroot"
export BORING_BSSL_RUST_CPPLIB=c++_shared
export BINDGEN_EXTRA_CLANG_ARGS_aarch64_linux_android="--sysroot=$sysroot -I$sysroot/usr/include -I$sysroot/usr/include/aarch64-linux-android"
export BINDGEN_EXTRA_CLANG_ARGS_armv7_linux_androideabi="--sysroot=$sysroot -I$sysroot/usr/include -I$sysroot/usr/include/arm-linux-androideabi"
export BINDGEN_EXTRA_CLANG_ARGS_x86_64_linux_android="--sysroot=$sysroot -I$sysroot/usr/include -I$sysroot/usr/include/x86_64-linux-android"

native_out="$repo_root/app/src/main/jniLibs"
cd "$repo_root/rust"

# Rust panic locations and C/C++ assertions can retain absolute paths even
# after stripping. Keep the useful source locations without the builder's name.
if [[ -z ${CARGO_ENCODED_RUSTFLAGS:-} && -n ${RUSTFLAGS:-} ]]; then
    CARGO_ENCODED_RUSTFLAGS="${RUSTFLAGS// /$'\x1f'}"
fi
for prefix in "$HOME" "${CARGO_HOME:-$HOME/.cargo}" "$repo_root" "${CARGO_TARGET_DIR:-$PWD/target}"; do
    [[ "$prefix" == /* ]] || continue
    CARGO_ENCODED_RUSTFLAGS="${CARGO_ENCODED_RUSTFLAGS:+$CARGO_ENCODED_RUSTFLAGS$'\x1f'}--remap-path-prefix=$prefix=."
    # Keep Android target flags out of host tools built by Cargo.
    for target in aarch64_linux_android armv7_linux_androideabi x86_64_linux_android; do
        for flag in CFLAGS CXXFLAGS; do
            name="${flag}_${target}"
            export "$name=${!name:-${!flag:-}} -ffile-prefix-map=$prefix=."
        done
    done
done
export CARGO_ENCODED_RUSTFLAGS

cargo ndk -P 26 -t arm64-v8a -t armeabi-v7a -t x86_64 -o "$native_out" build --locked --release -p kuroha-jni
cp "$sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$native_out/arm64-v8a/"
cp "$sysroot/usr/lib/arm-linux-androideabi/libc++_shared.so" "$native_out/armeabi-v7a/"
cp "$sysroot/usr/lib/x86_64-linux-android/libc++_shared.so" "$native_out/x86_64/"
