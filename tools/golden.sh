#!/usr/bin/env bash
# Golden-Image-Tests (Spec 10 §4) auf einem angeschlossenen Gerät oder Emulator.
#
# Aufruf:
#   tools/golden.sh             Aufzeichnungen abspielen und mit den Referenzbildern vergleichen;
#                               bei Abweichung landen <name>.actual.png und <name>.diff.png in native/engine/build-golden/
#   tools/golden.sh update      Referenzbilder neu erzeugen (native/engine/tests/golden/<name>.png) – danach Bilder prüfen!
#   tools/golden.sh generate    die eingebauten Szenen als Aufzeichnungen schreiben (native/engine/tests/golden/<name>.json)
#
# Eigene Aufzeichnungen (EngineFacade.startRecording/stopRecording) als <name>.json in native/engine/tests/golden/
# ablegen und mit „update" ein Referenzbild dazu erzeugen.
# Benötigt: ANDROID_HOME (oder ANDROID_SDK_ROOT) mit NDK und CMake laut libs.versions.toml.
set -euo pipefail

MODE="${1:-check}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?ANDROID_HOME oder ANDROID_SDK_ROOT setzen}}"
version() { sed -n "s/^$1 *= *\"\(.*\)\"/\1/p" "$ROOT/gradle/libs.versions.toml"; }
NDK="$SDK/ndk/$(version ndk)"
CMAKE_BIN="$SDK/cmake/$(version cmake)/bin"
ADB_BIN="$SDK/platform-tools/adb"
# Git Bash unter Windows würde Gerätepfade wie /data/local/tmp sonst umschreiben.
adb() { MSYS_NO_PATHCONV=1 "$ADB_BIN" "$@"; }
local_path() { if command -v cygpath >/dev/null; then cygpath -m "$1"; else echo "$1"; fi; }

GOLDEN="$ROOT/native/engine/tests/golden"
OUT="$ROOT/native/engine/build-golden"
DEVICE_DIR=/data/local/tmp/golden
DEVICE_OUT=/data/local/tmp/golden-out

ABI="$(adb shell getprop ro.product.cpu.abi | tr -d '\r')"
BUILD="$ROOT/native/engine/build-android-tests/$ABI"
"$CMAKE_BIN/cmake" -S "$ROOT/native/engine" -B "$BUILD" -G Ninja \
    -DCMAKE_MAKE_PROGRAM="$CMAKE_BIN/ninja" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_static \
    -DCMAKE_BUILD_TYPE=Debug -DATELIER_BUILD_TESTS=ON >/dev/null
"$CMAKE_BIN/cmake" --build "$BUILD" --target atelier_gpu_tests
adb push "$(local_path "$BUILD/atelier_gpu_tests")" /data/local/tmp/atelier_gpu_tests >/dev/null
adb shell chmod 755 /data/local/tmp/atelier_gpu_tests

mkdir -p "$GOLDEN" "$OUT"
adb shell "rm -rf $DEVICE_DIR $DEVICE_OUT && mkdir -p $DEVICE_DIR $DEVICE_OUT"
for f in "$GOLDEN"/*; do
    [ -e "$f" ] && adb push "$(local_path "$f")" "$DEVICE_DIR/" >/dev/null
done

pull_all() {  # pull_all <Muster> <Ziel>
    for f in $(adb shell "ls $DEVICE_OUT/$1 2>/dev/null" | tr -d '\r'); do
        adb pull "$f" "$(local_path "$2")/" >/dev/null
    done
}

case "$MODE" in
    generate)
        adb shell "ATELIER_GOLDEN_GENERATE=$DEVICE_OUT /data/local/tmp/atelier_gpu_tests --gtest_filter=Golden.SzenenErzeugen --gtest_color=no"
        pull_all '*.json' "$GOLDEN"
        echo "Szenen geschrieben nach $GOLDEN; Referenzbilder mit: tools/golden.sh update"
        ;;
    update)
        adb shell "ATELIER_GOLDEN_DIR=$DEVICE_DIR ATELIER_GOLDEN_OUT=$DEVICE_OUT ATELIER_GOLDEN_UPDATE=1 /data/local/tmp/atelier_gpu_tests --gtest_filter=Golden.AufzeichnungenErgebenIhreReferenzbilder --gtest_color=no"
        pull_all '*.png' "$GOLDEN"
        echo "Referenzbilder aktualisiert in $GOLDEN – vor dem Einchecken ansehen."
        ;;
    check)
        status=0
        adb shell "ATELIER_GOLDEN_DIR=$DEVICE_DIR ATELIER_GOLDEN_OUT=$DEVICE_OUT /data/local/tmp/atelier_gpu_tests --gtest_filter=Golden.* --gtest_color=no" || status=1
        rm -f "$OUT"/*.png
        pull_all '*.png' "$OUT"
        [ $status -ne 0 ] && echo "Abweichungen: Bilder in $OUT"
        exit $status
        ;;
    *)
        echo "Unbekannter Modus: $MODE (check, update, generate)" >&2
        exit 2
        ;;
esac
