#!/usr/bin/env bash
# Baut die C++-Tests der Engine für Android und führt sie per adb auf einem
# angeschlossenen Gerät oder Emulator aus: Kern-Tests und GPU-Tests (GLES) samt Golden-Images.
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

"$CMAKE_BIN/cmake" -S "$ROOT/native/engine" -B "$BUILD" -G Ninja \
    -DCMAKE_MAKE_PROGRAM="$CMAKE_BIN/ninja" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_static \
    -DCMAKE_BUILD_TYPE=Debug -DATELIER_BUILD_TESTS=ON
"$CMAKE_BIN/cmake" --build "$BUILD" --target atelier_core_tests atelier_gpu_tests

# Golden-Images (Spec 10 §4) mitschicken; Abweichungen zeigt tools/golden.sh als Bilder.
GOLDEN="$ROOT/native/engine/tests/golden"
adb shell "rm -rf /data/local/tmp/golden /data/local/tmp/golden-out && mkdir -p /data/local/tmp/golden /data/local/tmp/golden-out"
for f in "$GOLDEN"/*; do
    [ -e "$f" ] || continue
    command -v cygpath >/dev/null && f="$(cygpath -m "$f")"
    adb push "$f" /data/local/tmp/golden/ >/dev/null
done
GOLDEN_ENV="ATELIER_GOLDEN_DIR=/data/local/tmp/golden ATELIER_GOLDEN_OUT=/data/local/tmp/golden-out"

# Kern-Tests (plattformunabhängig) und GPU-Tests (echter GLES-Kontext) nacheinander.
status=0
for test in atelier_core_tests atelier_gpu_tests; do
    LOCAL="$BUILD/$test"
    command -v cygpath >/dev/null && LOCAL="$(cygpath -m "$LOCAL")"
    adb push "$LOCAL" "/data/local/tmp/$test" >/dev/null
    adb shell chmod 755 "/data/local/tmp/$test"
    adb shell "$GOLDEN_ENV /data/local/tmp/$test --gtest_color=no" || status=1
done
exit $status
