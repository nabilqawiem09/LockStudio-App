#!/usr/bin/env bash
# Build the release APK with the signing bundle from the SIGNING_BUNDLE secret.
set -euo pipefail
[ -n "${SIGNING_BUNDLE:-}" ] || { echo "LOCKSTUDIO_SIGNING_BUNDLE is not set" >&2; exit 1; }

field() { jq -er --arg k "$1" '.[$k] | strings | select(length > 0)' <<< "$SIGNING_BUNDLE"; }
key_b64="$(field key_base64)"
LOCKSTUDIO_SIGNING_STORE_PASSWORD="$(field store_password)"
LOCKSTUDIO_SIGNING_KEY_ALIAS="$(field key_alias)"
LOCKSTUDIO_SIGNING_KEY_PASSWORD="$(field key_password)"
if [ -n "${GITHUB_ACTIONS:-}" ]; then
  printf '::add-mask::%s\n' "$key_b64" "$LOCKSTUDIO_SIGNING_STORE_PASSWORD" "$LOCKSTUDIO_SIGNING_KEY_PASSWORD"
fi

umask 077
LOCKSTUDIO_SIGNING_FILE="$(mktemp)"
trap 'rm -f "$LOCKSTUDIO_SIGNING_FILE"' EXIT
base64 --decode <<< "$key_b64" > "$LOCKSTUDIO_SIGNING_FILE"
unset SIGNING_BUNDLE key_b64
export LOCKSTUDIO_SIGNING_FILE LOCKSTUDIO_SIGNING_STORE_PASSWORD LOCKSTUDIO_SIGNING_KEY_ALIAS LOCKSTUDIO_SIGNING_KEY_PASSWORD
./gradlew :app:assembleRelease --no-daemon --stacktrace
