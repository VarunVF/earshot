#!/usr/bin/env bash
# One-time setup for signed releases.
#
# Creates a release signing key (or uses one you already have) and stores it as the four
# GitHub Actions secrets the Release workflow needs. You type the password; it is never
# written to disk, shown on screen, or kept in your shell history.
#
# Usage:
#   scripts/setup-release-signing.sh                    # make a new key in ~/earshot-signing
#   scripts/setup-release-signing.sh path/to/key.jks    # use an existing key instead
#
# In a fork, set EARSHOT_REPO=you/earshot so the secrets go to your repo.
# Android only installs an update signed with the same key, so back the key up.
#
# Needs: keytool (comes with any JDK), base64, and the GitHub CLI signed in (gh auth status).
set -euo pipefail

repo="${EARSHOT_REPO:-VarunVF/earshot}"
existing="${1:-}"

for tool in keytool gh base64; do
  command -v "$tool" >/dev/null || { echo "Missing '$tool'. Install it and run this again."; exit 1; }
done
gh auth status >/dev/null 2>&1 || { echo "The GitHub CLI isn't signed in. Run 'gh auth login' first."; exit 1; }

ask_password() {
  local prompt="$1" first second
  while true; do
    read -rsp "$prompt: " first; echo
    if [[ ${#first} -lt 6 ]]; then echo "Use at least 6 characters."; continue; fi
    [[ "${2:-}" == "once" ]] && { KEY_PW="$first"; return; }
    read -rsp "Type it again: " second; echo
    [[ "$first" == "$second" ]] && { KEY_PW="$first"; return; }
    echo "Those didn't match. Try again."
  done
}

if [[ -n "$existing" ]]; then
  keystore="$(cd "$(dirname "$existing")" && pwd)/$(basename "$existing")"
  [[ -f "$keystore" ]] || { echo "No file at $keystore"; exit 1; }
  read -rp "Key alias inside $(basename "$keystore"): " alias_name
  ask_password "Keystore password" once
  export KEY_PW
  if ! keytool -list -keystore "$keystore" -storepass:env KEY_PW -alias "$alias_name" >/dev/null 2>&1; then
    echo "Couldn't open that key with this alias and password. Nothing was changed."
    exit 1
  fi
else
  dir="${EARSHOT_SIGNING_DIR:-$HOME/earshot-signing}"
  keystore="$dir/earshot-release.jks"
  alias_name="earshot"
  if [[ -e "$keystore" ]]; then
    echo "A key already exists at $keystore. Reusing it rather than overwriting it."
    ask_password "Its keystore password" once
    export KEY_PW
    keytool -list -keystore "$keystore" -storepass:env KEY_PW -alias "$alias_name" >/dev/null 2>&1 \
      || { echo "That password doesn't open $keystore. Nothing was changed."; exit 1; }
  else
    mkdir -p "$dir"
    chmod 700 "$dir"
    echo "Creating a new release signing key at $keystore"
    echo "Choose a strong password and save it in your password manager first."
    ask_password "New keystore password"
    export KEY_PW
    # PKCS12 keystores use one password for the store and the key.
    keytool -genkeypair -keystore "$keystore" -storetype PKCS12 -alias "$alias_name" \
      -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Earshot" \
      -storepass:env KEY_PW -keypass:env KEY_PW >/dev/null
    chmod 600 "$keystore"
    echo "Key created."
  fi
fi

echo "Saving the four secrets to github.com/$repo ..."
base64 -w0 "$keystore" | gh secret set KEYSTORE_BASE64 --repo "$repo"
printf '%s' "$KEY_PW" | gh secret set KEYSTORE_PASSWORD --repo "$repo"
printf '%s' "$KEY_PW" | gh secret set KEY_PASSWORD --repo "$repo"
gh secret set KEY_ALIAS --repo "$repo" --body "$alias_name"

fingerprint="$(keytool -list -v -keystore "$keystore" -storepass:env KEY_PW -alias "$alias_name" \
  | sed -n 's/^[[:space:]]*SHA256: //p' | head -n1)"
unset KEY_PW

cat <<EOF

Done. Secrets saved: KEYSTORE_BASE64, KEYSTORE_PASSWORD, KEY_PASSWORD, KEY_ALIAS.

Keep these two things safe. Without them, installed copies of Earshot can never be updated:
  1. The key file:  $keystore
     Back it up somewhere other than this computer (password manager attachment, USB drive).
  2. The password you just typed, in your password manager.

Certificate SHA-256 fingerprint (public; lets anyone check a release was signed by you):
  $fingerprint
EOF
