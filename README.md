# OpenPad

A private, tracker-free controller for the KingSmith WalkingPad C2S
(`KS-AP-C2S`), using the standard Bluetooth Fitness Machine Service (FTMS).

- Start, stop and set speed from your phone
- Live speed, distance, time and calories
- Workout history stored only on your device, with CSV export
- No account, no analytics, no servers

It runs as a web app in Chrome on Android (Web Bluetooth) and can be added to
the home screen.

**How it works:** see [docs/how-it-works.md](docs/how-it-works.md).

## Status

Planning. The protocol has been identified (FTMS `0x1826` on the C2S) and the
app has not been written yet.

## Safety

If Bluetooth disconnects, the belt keeps running. Keep the physical remote
within reach.

## Disclaimer

Not affiliated with KingSmith. Personal use only. "WalkingPad" and "KS Fit"
are trademarks of their respective owners.
