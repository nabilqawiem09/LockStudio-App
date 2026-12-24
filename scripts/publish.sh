#!/usr/bin/env bash
# Verify the signed APK and publish it as the release the in-app updater reads.
# DRY_RUN=1 stops before anything is published.
set -euo pipefail
apk=app/build/outputs/apk/release/app-release.apk
tools="$ANDROID_HOME/build-tools/35.0.0"

report="$("$tools/apksigner" verify --print-certs "$apk")"
cert="$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' <<< "$report" | head -n1)"
xml="$("$tools/aapt" dump xmltree "$apk" AndroidManifest.xml)"
code="$(($(sed -n 's/.*android:versionCode([^)]*)=(type 0x10)\(0x[0-9a-fA-F]*\).*/\1/p' <<< "$xml" | head -n1)))"
version="$(sed -n 's/.*android:versionName([^)]*)="\([^"]*\)".*/\1/p' <<< "$xml" | head -n1)"
[ -n "$cert" ] && [ "$code" -gt 0 ] && [ -n "$version" ]
sha="$(sha256sum "$apk" | cut -d' ' -f1)"

notes="$(mktemp)"
cat > "$notes" <<EOF
Commit: ${GITHUB_SHA:-local}
VersionCode: $code
VersionName: $version
APK SHA256: $sha
Signing mode: stable
Signing certificate: $cert

Download app-debug.apk from the Assets section.
EOF
cat "$notes"
[ -z "${DRY_RUN:-}" ] || exit 0

# An update must keep the same signer and raise the version code.
# A missing release is fine; any other lookup error stops the publish.
if previous="$(gh api "repos/$GITHUB_REPOSITORY/releases/latest" --jq .body 2> lookup.err)"; then
  old_cert="$(sed -n 's/^Signing certificate: //p' <<< "$previous" | tr -d '\r' | head -n1)"
  old_code="$(sed -n 's/^VersionCode: //p' <<< "$previous" | tr -d '\r' | head -n1)"
  [ "$old_cert" = "$cert" ] || { echo "Signing key changed; refusing to publish" >&2; exit 1; }
  [ "$code" -gt "$old_code" ] || { echo "Version code $code is not above $old_code" >&2; exit 1; }
elif ! grep -q 'HTTP 404' lookup.err; then
  cat lookup.err >&2; exit 1
fi

# Installed versions look for this asset name.
cp "$apk" app-debug.apk
gh release create "v$version" app-debug.apk --repo "$GITHUB_REPOSITORY" --target "$GITHUB_SHA" \
  --title "LockStudio $version" --notes-file "$notes" --latest
