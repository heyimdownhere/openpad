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
if ! OUT=$("$ADB" install -r "$APK" 2>&1); then
  echo "$OUT"
  if grep -q UPDATE_INCOMPATIBLE <<<"$OUT"; then
    echo "The installed OpenPad is signed with a different key (0.2.2 and older used the debug key)."
    echo "Export your history first (History > Export CSV), then: $ADB uninstall app.openpad && ./install.sh"
  fi
  exit 1
fi
"$ADB" shell am start -n "$PKG/app.openpad.MainActivity" >/dev/null
echo "Installed and launched $PKG."
