#!/usr/bin/env bash
# Install the Android build tools the APK needs into build/android: Google's
# command-line tools, the Android 15 platform, build-tools and the NDK.
#
# usage: scripts/install-android-sdk.sh
#
# Needs a JDK (17 or newer), curl and unzip. Running it ACCEPTS the Android
# SDK licence agreements on your behalf (sdkmanager --licenses); read them at
# https://developer.android.com/studio/terms first if you have not.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ANDROID="$ROOT/build/android"
SDK="$ANDROID/sdk"
NDK_RELEASE="r27c"                      # NDK 27.2.12479018
TOOLS_ZIP="commandlinetools-linux-11076708_latest.zip"

mkdir -p "$SDK/cmdline-tools"
if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
    echo "==> Fetching the Android command-line tools"
    curl -sS -L -o "$ANDROID/$TOOLS_ZIP" "https://dl.google.com/android/repository/$TOOLS_ZIP"
    unzip -q -o "$ANDROID/$TOOLS_ZIP" -d "$SDK/cmdline-tools"
    mv "$SDK/cmdline-tools/cmdline-tools" "$SDK/cmdline-tools/latest"
fi

echo "==> Accepting the Android SDK licences and installing packages"
yes | "$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" --licenses > /dev/null || true
"$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" \
    "platform-tools" "platforms;android-35" "build-tools;35.0.0" \
    > "$ANDROID/sdkmanager.log" 2>&1

if [ ! -f "$ANDROID/android-ndk-$NDK_RELEASE/build/cmake/android.toolchain.cmake" ]; then
    echo "==> Fetching the Android NDK $NDK_RELEASE"
    curl -sS -L -o "$ANDROID/ndk.zip" \
        "https://dl.google.com/android/repository/android-ndk-$NDK_RELEASE-linux.zip"
    unzip -q -o "$ANDROID/ndk.zip" -d "$ANDROID"
fi

echo "ANDROID_HOME=$SDK"
echo "ANDROID_NDK_ROOT=$ANDROID/android-ndk-$NDK_RELEASE"
