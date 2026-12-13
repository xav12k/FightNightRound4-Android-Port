#!/usr/bin/env bash
# Fetch the ReXGlue SDK (v0.10.0) and apply the port's patches in the order setup-linux.sh uses.
# scripts/build-android.sh applies the Android and audio-pacing patches afterwards.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK_SRC="$ROOT/build/rexglue-sdk"
SDK_COMMIT="c94f5ebdcb3c9d1a460ca48e04f9758448f8d518"   # ReXGlue SDK v0.10.0
mkdir -p "$ROOT/build"
if [ ! -d "$SDK_SRC/.git" ]; then
    git clone https://github.com/rexglue/rexglue-sdk.git "$SDK_SRC"
    git -C "$SDK_SRC" -c advice.detachedHead=false checkout --force "$SDK_COMMIT"
fi
apply() { git -C "$SDK_SRC" apply --check "$ROOT/patches/$1" 2>/dev/null && git -C "$SDK_SRC" apply "$ROOT/patches/$1" && echo "applied $1" || true; }
apply rexglue-sdk.patch
apply rexglue-sdk-posix-vulkan.patch
apply rexglue-sdk-vulkan-smart-readback.patch
if [ ! -e "$ROOT/build/.sdk-submodules" ]; then
    git -C "$SDK_SRC" submodule update --init --recursive
    touch "$ROOT/build/.sdk-submodules"
    apply rexglue-sdk-fsr1.patch
fi
apply rexglue-sdk-vulkan-render-passes.patch
apply rexglue-sdk-utility-drives.patch
# Round 4 bring-up: abort on a guest null-page access so Android logs a backtrace (otherwise it loops).
apply rexglue-sdk-r4-abort-null-write.patch
# Round 4 bring-up: log file opens, directory listings and reads (info level) to find what the game fails to load.
apply rexglue-sdk-r4-io-trace.patch
apply rexglue-sdk-r4-mem-trace.patch
apply rexglue-sdk-r4-log-missing-functions.patch
