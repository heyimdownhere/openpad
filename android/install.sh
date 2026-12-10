#!/usr/bin/env bash
# Build OpenPad and install it on the phone over adb (USB or wireless debugging).
#   ./install.sh            release build (small, optimized)
#   ./install.sh debug      debug build: separate app "OpenPad Debug" (app.openpad.debug), debug key
#   ./install.sh test       run the unit tests only
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-$HOME/tools/jdk}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
ADB="${ADB:-$(command -v adb || echo "$HOME/tools/platform-tools/adb")}"
MODE="${1:-release}"

if [ "$MODE" = test ]; then exec ./gradlew --console=plain testDebugUnitTest; fi

if [ "$MODE" = debug ]; then
  ./gradlew --console=plain assembleDebug
  APK=app/build/outputs/apk/debug/app-debug.apk
  PKG=app.openpad.debug   # installs next to the real app as "OpenPad Debug"
else
  ./gradlew --console=plain assembleRelease
  APK=app/build/outputs/apk/release/app-release.apk
  PKG=app.openpad
fi
ls -lh "$APK"
# Release builds come with a baseline profile (.dm): installing it next to the APK lets
# Android compile OpenPad ahead of time right away, so even the first launch is quick.
DM="$(dirname "$APK")/baselineProfiles/0/$(basename "${APK%.apk}").dm"   # 0 = Android 12+
OK=1
if [ -f "$DM" ]; then
  if ! OUT=$("$ADB" install-multiple -r "$APK" "$DM" 2>&1); then
    if grep -q UPDATE_INCOMPATIBLE <<<"$OUT"; then OK=0
    else
      echo "$OUT"; echo "Installing with the profile failed; trying the plain APK."
      OUT=$("$ADB" install -r "$APK" 2>&1) || OK=0
    fi
  fi
else
  OUT=$("$ADB" install -r "$APK" 2>&1) || OK=0
fi
if [ "$OK" = 0 ]; then
  echo "$OUT"
  if grep -q UPDATE_INCOMPATIBLE <<<"$OUT"; then
    echo "The installed OpenPad is signed with a different key (0.2.2 and older used the Android debug key)."
    echo "Don't uninstall: that deletes your walk history. Install a key-rotated APK instead, it updates in place:"
    echo "  PATH=$JAVA_HOME/bin:\$PATH ./sign-rotated.sh OpenPad-rotated.apk && $ADB install -r OpenPad-rotated.apk"
    echo "For any other key change, add a rotation step with apksigner (see docs/android.md, Build and install)."
  fi
  exit 1
fi
"$ADB" shell am start -n "$PKG/app.openpad.MainActivity" >/dev/null
echo "Installed and launched $PKG."
