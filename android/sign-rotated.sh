#!/usr/bin/env bash
# Re-sign a release APK so it also installs over the old debug-signed OpenPad (0.2.2 and
# older) and keeps its data: Android key rotation (APK signature scheme v3) with the proof
# in signing/lineage-debug-to-release (old Android debug key -> OpenPad release key).
# Usage: ./sign-rotated.sh <out.apk>   (after ./gradlew assembleRelease)
set -euo pipefail
cd "$(dirname "$0")"
OUT=${1:?usage: sign-rotated.sh out.apk}
BT=$(ls -d "$HOME"/Android/Sdk/build-tools/* | sort -V | tail -1)
DEBUG_KS=${DEBUG_KS:-$HOME/.android/debug.keystore}
set -a; . <(grep -E "^(storeFile|storePassword|keyAlias|keyPassword)=" keystore.properties); set +a
"$BT/apksigner" sign --out "$OUT" \
  --ks "$DEBUG_KS" --ks-pass pass:android --ks-key-alias androiddebugkey --key-pass pass:android \
  --next-signer --ks "$storeFile" --ks-pass env:storePassword --ks-key-alias "$keyAlias" --key-pass env:keyPassword \
  --lineage signing/lineage-debug-to-release \
  app/build/outputs/apk/release/app-release.apk
"$BT/apksigner" verify --print-certs "$OUT" | grep DN
