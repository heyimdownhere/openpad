#!/usr/bin/env bash
# Build OpenPad and install it on the phone over adb (USB or wireless debugging).
#   ./install.sh            release build (small, optimized)
#   ./install.sh debug      debug build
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
else
  ./gradlew --console=plain assembleRelease
  APK=app/build/outputs/apk/release/app-release.apk
fi
ls -lh "$APK"
"$ADB" install -r "$APK"
"$ADB" shell am start -n app.openpad/.MainActivity >/dev/null
echo "Installed and launched OpenPad."
