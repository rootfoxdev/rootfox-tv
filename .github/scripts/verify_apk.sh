#!/usr/bin/env bash
# Fails the build if a library sneaks a removed permission back in, or if the APK is not what it says it is.
set -euo pipefail
apk="$1"
tools="$ANDROID_HOME/build-tools/$(ls "$ANDROID_HOME/build-tools" | sort -V | tail -1)"
permissions="$("$tools/aapt2" dump permissions "$apk")"
echo "$permissions"
for p in MANAGE_EXTERNAL_STORAGE REQUEST_INSTALL_PACKAGES UPDATE_PACKAGES_WITHOUT_USER_ACTION QUERY_ALL_PACKAGES AD_ID; do
  if grep -q "$p" <<<"$permissions"; then echo "::error::$p is back in the APK"; exit 1; fi
done
"$tools/aapt2" dump badging "$apk" | grep -E "^package|application-label:|leanback|banner"
"$tools/apksigner" verify --print-certs "$apk" | grep -E "certificate (DN|SHA-256)"
