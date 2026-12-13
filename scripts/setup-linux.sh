#!/usr/bin/env bash
# Linux counterpart of setup.ps1: builds the patched ReXGlue SDK, recompiles
# the game from your own files and builds the port. A stepping stone for the
# Android port, which shares the Vulkan backend and the POSIX runtime.
#
# usage: scripts/setup-linux.sh <folder with default.xex and databigs>
#
# Needs clang, cmake, ninja and git. Finished steps are skipped on a rerun.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
BUILD="$ROOT/build"
SDK_SRC="$BUILD/rexglue-sdk"
SDK_INSTALL="$BUILD/sdk-install"
SDK_REPO="https://github.com/rexglue/rexglue-sdk.git"
SDK_COMMIT="c94f5ebdcb3c9d1a460ca48e04f9758448f8d518"   # ReXGlue SDK v0.10.0, as setup.ps1
JOBS="${JOBS:-$(nproc)}"
# The SDK uses SSSE3 and newer intrinsics; x86-64-v3 (AVX2, FMA) is what the
# port itself is built for by default.
SDK_ARCH_FLAGS="${SDK_ARCH_FLAGS:--march=x86-64-v3}"
GAME="${1:-}"

step() { printf '\n==> %s\n' "$*"; }

mkdir -p "$BUILD" "$ROOT/dist"
if [ ! -e "$ROOT/dist/game/default.xex" ]; then
    [ -n "$GAME" ] && [ -f "$GAME/default.xex" ] ||
        { echo "usage: $0 <folder with default.xex and databigs>" >&2; exit 1; }
    ln -sfn "$(cd "$GAME" && pwd)" "$ROOT/dist/game"
fi

if [ ! -d "$SDK_SRC/.git" ]; then
    step "Fetching the ReXGlue SDK"
    git clone "$SDK_REPO" "$SDK_SRC"
    git -C "$SDK_SRC" -c advice.detachedHead=false checkout --force "$SDK_COMMIT"
fi
if [ ! -e "$BUILD/.sdk-submodules" ]; then
    step "Fetching the SDK's dependencies"
    git -C "$SDK_SRC" submodule update --init --recursive
    touch "$BUILD/.sdk-submodules"
fi
if git -C "$SDK_SRC" apply --check "$ROOT/patches/rexglue-sdk.patch" 2>/dev/null; then
    step "Applying patches/rexglue-sdk.patch"
    git -C "$SDK_SRC" apply "$ROOT/patches/rexglue-sdk.patch"
fi
if git -C "$SDK_SRC" apply --check "$ROOT/patches/rexglue-sdk-posix-vulkan.patch" 2>/dev/null; then
    step "Applying patches/rexglue-sdk-posix-vulkan.patch"
    git -C "$SDK_SRC" apply "$ROOT/patches/rexglue-sdk-posix-vulkan.patch"
fi
if git -C "$SDK_SRC" apply --check "$ROOT/patches/rexglue-sdk-vulkan-smart-readback.patch" 2>/dev/null; then
    step "Applying patches/rexglue-sdk-vulkan-smart-readback.patch"
    git -C "$SDK_SRC" apply "$ROOT/patches/rexglue-sdk-vulkan-smart-readback.patch"
fi
if git -C "$SDK_SRC" apply --check "$ROOT/patches/rexglue-sdk-fsr1.patch" 2>/dev/null; then
    step "Applying patches/rexglue-sdk-fsr1.patch"
    git -C "$SDK_SRC" apply "$ROOT/patches/rexglue-sdk-fsr1.patch"
fi
if git -C "$SDK_SRC" apply --check "$ROOT/patches/rexglue-sdk-vulkan-render-passes.patch" 2>/dev/null; then
    step "Applying patches/rexglue-sdk-vulkan-render-passes.patch"
    git -C "$SDK_SRC" apply "$ROOT/patches/rexglue-sdk-vulkan-render-passes.patch"
fi
if git -C "$SDK_SRC" apply --check "$ROOT/patches/rexglue-sdk-utility-drives.patch" 2>/dev/null; then
    step "Applying patches/rexglue-sdk-utility-drives.patch"
    git -C "$SDK_SRC" apply "$ROOT/patches/rexglue-sdk-utility-drives.patch"
fi

step "Building the SDK"
# The SDK needs std::expected, which libstdc++ only offers to clang 19 and
# newer; CC and CXX select the compiler when the default clang is older.
(cd "$SDK_SRC" && cmake --preset linux-amd64 -DCMAKE_INSTALL_PREFIX="$SDK_INSTALL" \
    -DCMAKE_C_COMPILER="${CC:-clang}" -DCMAKE_CXX_COMPILER="${CXX:-clang++}" \
    -DCMAKE_C_FLAGS="$SDK_ARCH_FLAGS" -DCMAKE_CXX_FLAGS="$SDK_ARCH_FLAGS" \
    -DREXGLUE_ENABLE_FSR1=ON)
cmake --build "$SDK_SRC/out/build/linux-amd64" --target install --config Release -j "$JOBS"

if [ ! -e "$BUILD/generated/sources.cmake" ]; then
    step "Recompiling the game (this takes a while)"
    "$SDK_INSTALL/bin/rexglue" codegen "$ROOT/config/fnc_manifest.toml" --ignore-stamp
fi

step "Building the port"
cmake -S "$ROOT/project" -B "$BUILD/game-linux" -G Ninja -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_C_COMPILER="${CC:-clang}" -DCMAKE_CXX_COMPILER="${CXX:-clang++}" \
    -DCMAKE_PREFIX_PATH="$SDK_INSTALL" -DFNC_GENERATED_DIR="$BUILD/generated" \
    -DFNC_ENABLE_FSR1=ON
cmake --build "$BUILD/game-linux" -j "$JOBS"
echo "Done: $BUILD/game-linux"
