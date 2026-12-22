#!/usr/bin/env bash
# Fails if an APK declares any network permission. Run on the final APK, so it also
# catches anything the build-time manifest check could miss.
set -euo pipefail

apk="${1:?usage: check-apk-permissions.sh path/to/app.apk}"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
aapt2="$(ls "$sdk"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -n1)"
if [[ -z "$aapt2" ]]; then
  echo "::error::aapt2 not found under \$ANDROID_HOME/build-tools"
  exit 1
fi

perms="$("$aapt2" dump permissions "$apk")"
echo "Permissions declared by $(basename "$apk"):"
echo "$perms"

if grep -Eq "android\.permission\.(INTERNET|ACCESS_NETWORK_STATE|ACCESS_WIFI_STATE|CHANGE_NETWORK_STATE)" <<<"$perms"; then
  echo "::error::$(basename "$apk") declares a network permission. Earshot must stay offline."
  exit 1
fi
echo "OK: no network permissions."
