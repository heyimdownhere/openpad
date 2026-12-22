# OpenPad

A private, tracker-free controller for the KingSmith WalkingPad C2S
(`KS-AP-C2S`), using the standard Bluetooth Fitness Machine Service (FTMS).

- Start, stop and set speed from your phone, with 3 customisable presets
- Hands-free plans (warm-up / intervals / long walk) that change the speed for you
- Walk to a goal: a distance or today's steps; the belt stops there, or OpenPad just tells you
- Live speed, distance, time, calories and steps
- Workout history stored only on your device, with CSV export and a backup file you can restore (Android)
- No account, no analytics, no servers

## Two apps, one protocol

| | Use it for | Where |
|---|---|---|
| **Android app** | Everyday walking: works with the screen off, STOP on the lock screen, no internet permission | [`android/`](android/), see [docs/android.md](docs/android.md) |
| **Web app** | Quick testing and protocol experiments: edit, refresh, done (Chrome + Web Bluetooth) | [`web/`](web/), run `web/dev.sh` |

Both share the same protocol logic (`web/js/parse.js` ⇄
`android/.../ftms/Ftms.kt`), tested against real C2S byte captures.

```bash
cd android && ./install.sh          # build + install the Android app (phone on adb)
cd web && ./dev.sh                  # serve the web app to the phone at http://localhost:8000
cd web && npm test                  # web unit tests
cd android && ./install.sh test     # Android unit tests
```

## Principles

1. **Easy to use.** One screen, two taps to start walking, usable one-handed.
2. **Small and quick.** No third-party code. The web app is ~80 KB; the Android
   app is a ~2 MB APK.
3. **Private.** Nothing leaves the phone. Troubleshooting logs are local and never contain personal details.

## Docs

- [How it works](docs/how-it-works.md): KS Fit analysis, FTMS protocol, C2S quirks
- [Android app](docs/android.md): architecture, privacy, build and install
- [KingSmith extra services](docs/private-channel.md): the supplement protocol and device-health research
- [Design](docs/design/README.md): UI mockups and variations

## Safety

If Bluetooth disconnects, the belt keeps running. Keep the physical remote
within reach. The C2S refuses the standard FTMS stop command, so OpenPad stops
with pause, which it accepts, and raises a full-screen alarm if every stop
method is refused.

## Disclaimer

Not affiliated with KingSmith. Personal use only. "WalkingPad" and "KS Fit"
are trademarks of their respective owners.
