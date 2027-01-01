# OpenPad

A private controller for the KingSmith WalkingPad C2S treadmill. It talks to the treadmill
directly over Bluetooth, so you don't need the KS Fit app, an account or a server.

Open the app, tap START and walk. You get a big speed number, distance, time, calories and
steps, a speed rail under your thumb, three presets you can change, and a very large STOP
button that also works from the lock screen. Speeds are in mph (or km/h).

It can also:

- run a hands-free plan that changes the speed for you (warm-up and cool-down, intervals, a long walk)
- walk to a distance or to today's step goal, then stop the belt or just tell you
- keep your walks on the phone, export them as CSV, and back up and restore them
- save walks to Health Connect, if you turn that on

## Install

The everyday app is the Android one, for Android 13 and up. With the phone connected over adb:

```bash
cd android && ./install.sh
```

A release build needs the signing key; [docs/android.md](docs/android.md) covers that, the debug
build, and every feature in detail. No treadmill nearby? The Connect screen has a demo.

There's also a small web page for testing the connection: live readings, START, STOP, − and +, a
typed speed in mph, and the log. Edit, refresh, done. It runs in Chrome on Android, and `dev.sh`
serves it to the phone at `http://localhost:8000`. Walks saved in the browser by older versions of
it are no longer shown.

```bash
cd web && ./dev.sh
```

Run the tests with `cd android && ./install.sh test` and `cd web && npm test`.

## Safety

**If Bluetooth disconnects, the belt keeps running.** Keep the treadmill's remote within reach.

The C2S refuses the standard Bluetooth stop command, so OpenPad stops the belt with pause, which
it accepts. If the treadmill refuses every way of stopping, a full-screen alarm tells you to use
the remote.

## Privacy

Nothing leaves the phone unless you export it. The Android app has no internet permission, and the
web page blocks all outside connections. There are no analytics and no third-party code beyond
Google's and JetBrains' own Android libraries. The troubleshooting log stays on the phone and
holds Bluetooth events only, with addresses masked.

## How the code is laid out

`android/` is Kotlin and Compose, `web/` is plain JavaScript with no build step. The protocol code
is written once in each language and has to stay in sync (`Ftms.kt` and `parse.js`, `Treadmill.kt`
and `ftms.js`, and so on). Both sides are tested against bytes captured from a real C2S.

Anything added should keep the app easy to use one-handed while walking, small and quick, and private.

- [How it works](docs/how-it-works.md): the Bluetooth protocol and the C2S's quirks
- [Android app](docs/android.md): features, privacy, building and signing
- [KingSmith's extra services](docs/private-channel.md): what else the treadmill can be asked
- [Design](docs/design/README.md): walk screen mockups
- [To do](TODO.md)

## Disclaimer

Not affiliated with KingSmith. Personal use only. "WalkingPad" and "KS Fit" are trademarks of
their respective owners.

## Licence

GPL-3.0. See [LICENSE](LICENSE).
