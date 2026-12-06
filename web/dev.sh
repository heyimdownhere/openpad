#!/usr/bin/env bash
# Serve OpenPad locally and expose it to the phone as http://localhost:8000
# (localhost counts as a secure context, so Web Bluetooth works).
set -euo pipefail
PORT="${PORT:-8000}"
ADB="${ADB:-$(command -v adb || echo ~/tools/platform-tools/adb)}"
cd "$(dirname "$0")"
"$ADB" reverse "tcp:$PORT" "tcp:$PORT" && echo "Phone: open http://localhost:$PORT in Chrome"
exec python3 -m http.server "$PORT" --bind 127.0.0.1
