#!/bin/sh
# Only a disposable Android phone emulator is supported. Never captures a physical tablet.
set -eu
cd "$(dirname "$0")/.."
serial=${1:-emulator-5554}
case "$serial" in emulator-*) ;; *) echo 'Use a test emulator, not a physical device.' >&2; exit 2;; esac
adb_bin=${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb
output=design-previews/grandeur-upgrade
mkdir -p "$output"
sh gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest --offline --no-daemon --max-workers=2 --console=plain > "$output/build.log" 2>&1
"$adb_bin" -s "$serial" wait-for-device
attempt=0
while [ "$("$adb_bin" -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" != 1 ]; do
    attempt=$((attempt+1))
    if [ "$attempt" -ge 90 ]; then echo 'Emulator did not finish booting.' >&2; exit 3; fi
    sleep 2
done
"$adb_bin" -s "$serial" shell wm size 1280x800
"$adb_bin" -s "$serial" shell wm density 160
"$adb_bin" -s "$serial" install -r app/build/outputs/apk/debug/app-debug.apk
"$adb_bin" -s "$serial" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
"$adb_bin" -s "$serial" shell am instrument -w -e class com.example.hyundai_sun.GrandeurExperienceTest com.example.hyundai_sun.test/androidx.test.runner.AndroidJUnitRunner > "$output/instrumentation.log" 2>&1
"$adb_bin" -s "$serial" pull /sdcard/Android/data/com.example.hyundai_sun/files/grandeur-validation/. "$output/"
if ! grep -q 'OK (2 tests)' "$output/instrumentation.log"; then
    echo "UI checks failed; inspect $output/instrumentation.log" >&2; exit 4
fi
echo "Build, unit tests and two UI scenarios passed. Review screenshots in $output."
