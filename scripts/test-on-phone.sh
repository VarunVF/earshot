#!/usr/bin/env bash
# Installs Earshot on the phone or emulator that's connected, and uses it the way a person would.
# This removes the Earshot that's on the phone, with its library and notes, so use an emulator or a spare phone.
#
#   scripts/test-on-phone.sh earshot.apk phone-tests.apk [folder for pictures]
set -euo pipefail

apk="$1"
tests="$2"
out="${3:-phone-test-results}"
app=io.github.varunvf.player
package=io.github.varunvf.player.phone

mkdir -p "$out"
adb wait-for-device
# Another app's "isn't responding" message would cover Earshot. What goes wrong with Earshot itself is read from the log.
adb shell settings put global hide_error_dialogs 1
adb shell settings put secure show_ime_with_hard_keyboard 0

adb uninstall "$app" >/dev/null 2>&1 || true
adb uninstall "$package" >/dev/null 2>&1 || true
adb install "$apk"
adb install "$tests"

# "am instrument" succeeds even when tests fail, so its words are checked too.
adb shell am instrument -w -e app "$app" ${ONLY:+-e class "$ONLY"} "$package/androidx.test.runner.AndroidJUnitRunner" | tee "$out/results.txt"
adb pull "/sdcard/Android/data/$package/files/." "$out" >/dev/null || true
if ! grep -q '^OK (' "$out/results.txt"; then
  echo "::error::Earshot didn't pass its tests on Android. The pictures and log are in the phone-tests files of this run."
  exit 1
fi
