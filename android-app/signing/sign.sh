#!/bin/bash
# Signs a release APK with the secret key, so that it installs over versions signed with the old public hobby key.
#
# usage: sign.sh <in.apk> <out.apk>      needs ANDROID_KEY = "<password>:<PKCS12 file as base64>" (made by new-key.ps1)
#
# Android 9 and newer accept the change through the signing lineage: old key -> new key. Afterwards they refuse anything
# that is signed with the old key only. Android 8 does not know lineages and keeps checking the old key.
set -euo pipefail
cd "$(dirname "$0")"
IN="$(cd - >/dev/null; realpath "$1")"; OUT="$(cd - >/dev/null; realpath -m "$2")"
[ -n "${ANDROID_KEY:-}" ] || { echo "ANDROID_KEY is not set"; exit 2; }
TOOLS="$(ls -d "${ANDROID_HOME:?}"/build-tools/*/ | sort -V | tail -1)"
TMP="$(mktemp -d)"; chmod 700 "$TMP"; trap 'rm -rf "$TMP"' EXIT

export NEW_PASS="${ANDROID_KEY%%:*}"
printf '%s' "${ANDROID_KEY#*:}" | tr -d '\r\n ' | base64 -d > "$TMP/new.p12"
OLD_PASS="$(sed -n 's/.*storePassword = "\(.*\)".*/\1/p' ../app/build.gradle.kts | head -1)"; export OLD_PASS
old=(--ks ../app/slengine-hobby.jks --ks-key-alias slengine --ks-pass env:OLD_PASS --key-pass env:OLD_PASS)
new=(--ks "$TMP/new.p12" --ks-type PKCS12 --ks-pass env:NEW_PASS --key-pass env:NEW_PASS)

"$TOOLS/apksigner" rotate --out "$TMP/lineage" --old-signer "${old[@]}" --new-signer "${new[@]}"
"$TOOLS/apksigner" sign --out "$OUT" --lineage "$TMP/lineage" --rotation-min-sdk-version 28 \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true --v4-signing-enabled false \
  "${old[@]}" --next-signer "${new[@]}" "$IN"

# Android 8 must see the old key, Android 9 and newer the new one. (Certificates are public.)
cert() { "$TOOLS/apksigner" verify --min-sdk-version "$1" --max-sdk-version "$2" --print-certs "$OUT" | sed -n 's/^.*certificate SHA-256 digest: //p' | sort -u; }
a="$(cert 26 27)"; b="$(cert 28 35)"
[ -n "$a" ] && [ -n "$b" ] && [ "$a" != "$b" ] || { echo "wrong signatures: '$a' '$b'"; exit 1; }
echo "Android 8:  $a"; echo "Android 9+: $b"
