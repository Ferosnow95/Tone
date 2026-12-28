#!/usr/bin/env bash
# Signs a built APK with the release key and the proof that it replaces the old one.
set -euo pipefail
apk=$1 props=$2
here=$(cd "$(dirname "$0")/.." && pwd)
get() { grep "^$1=" "$props" | cut -d= -f2-; }
signer=${APKSIGNER:-$(ls -d "${ANDROID_HOME:?}"/build-tools/*/apksigner | sort -V | tail -1)}
export TONE_STORE_PASS TONE_KEY_PASS
TONE_STORE_PASS=$(get storePassword) TONE_KEY_PASS=$(get keyPassword)
"$signer" sign --min-sdk-version 29 --rotation-min-sdk-version 28 \
    --v1-signing-enabled false --v2-signing-enabled false --v3-signing-enabled true --v4-signing-enabled false \
    --lineage "$here/app/signing/lineage.bin" \
    --ks "$(dirname "$props")/$(get storeFile)" --ks-key-alias "$(get keyAlias)" \
    --ks-pass env:TONE_STORE_PASS --key-pass env:TONE_KEY_PASS "$apk"
"$signer" verify --min-sdk-version 29 "$apk"
