#!/usr/bin/env bash
# Baut die C++-Unit-Tests der Engine für Android und führt sie per adb auf
# einem angeschlossenen Gerät oder Emulator aus.
#
# Aufruf:  tools/run-native-tests-on-device.sh [ABI]   (Standard: ABI des Geräts)
# Benötigt: ANDROID_HOME (oder ANDROID_SDK_ROOT) mit NDK und CMake laut libs.versions.toml.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?ANDROID_HOME oder ANDROID_SDK_ROOT setzen}}"
version() { sed -n "s/^$1 *= *\"\(.*\)\"/\1/p" "$ROOT/gradle/libs.versions.toml"; }
NDK="$SDK/ndk/$(version ndk)"
CMAKE_BIN="$SDK/cmake/$(version cmake)/bin"
ADB_BIN="$SDK/platform-tools/adb"
# Git Bash unter Windows würde Gerätepfade wie /data/local/tmp sonst umschreiben.
adb() { MSYS_NO_PATHCONV=1 "$ADB_BIN" "$@"; }

ABI="${1:-$(adb shell getprop ro.product.cpu.abi | tr -d '\r')}"
BUILD="$ROOT/native/engine/build-android-tests/$ABI"
REMOTE=/data/local/tmp/atelier_core_tests

"$CMAKE_BIN/cmake" -S "$ROOT/native/engine" -B "$BUILD" -G Ninja \
    -DCMAKE_MAKE_PROGRAM="$CMAKE_BIN/ninja" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_static \
    -DCMAKE_BUILD_TYPE=Debug -DATELIER_BUILD_TESTS=ON
"$CMAKE_BIN/cmake" --build "$BUILD" --target atelier_core_tests

LOCAL="$BUILD/atelier_core_tests"
command -v cygpath >/dev/null && LOCAL="$(cygpath -m "$LOCAL")"
adb push "$LOCAL" "$REMOTE" >/dev/null
adb shell chmod 755 "$REMOTE"
adb shell "$REMOTE" --gtest_color=no
