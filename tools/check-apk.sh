#!/usr/bin/env bash
# Fails the build if the APK asks for anything unexpected or could leak data.
set -euo pipefail
BT=$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)
perms=$("${BT}aapt2" dump permissions "$1" | grep -oP "uses-permission: name='\K[^']+" | sort)
echo "Permissions:"; echo "$perms"
allowed='^(android\.permission\.(HIDE_OVERLAY_WINDOWS|USE_BIOMETRIC|USE_FINGERPRINT)|com\.itbutik\.passvault(\.test)?\.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION)$'
extra=$(echo "$perms" | grep -vE "$allowed" || true)
[ -z "$extra" ] || { echo "::error::Unexpected permission: $extra"; exit 1; }
manifest=$("${BT}aapt2" dump xmltree "$1" --file AndroidManifest.xml)
grep -q 'allowBackup.*=false' <<<"$manifest" || { echo "::error::Cloud backup is not turned off"; exit 1; }
if grep -q 'debuggable.*=true' <<<"$manifest"; then echo "::error::APK is debuggable"; exit 1; fi
"${BT}zipalign" -c -P 16 4 "$1" || { echo "::error::Not aligned for 16 KB pages"; exit 1; }
"${BT}apksigner" verify "$1"
echo "APK is fine: $(du -h "$1" | cut -f1)"
