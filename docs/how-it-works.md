# How OpenPad works

The C2S speaks a public Bluetooth standard, the Fitness Machine Service (FTMS), so OpenPad can
control it without KingSmith's app. This page covers the protocol, where the C2S departs from it,
and what the app does about that.

## Why not KS Fit

I looked at KS Fit 6.6.5 (`com.kingsmith.xiaojin`). To control a treadmill, it ships:

- analytics and tracking SDKs: Umeng (Alibaba), Tencent Bugly, Alipay security, Facebook and
  Firebase, plus push SDKs from Xiaomi, Huawei, Vivo, Oppo and Meizu
- permission requests for SMS, call log, phone calls, accounts, camera, location and system logs
  (the SMS and call-log code forwards notifications to their smartwatch)
- `QUERY_ALL_PACKAGES`, which lets it see every installed app
- live connections to servers in China

I found no proof that it sends personal data anywhere, but a belt doesn't need any of this to move.
The analysis files are kept out of this repo.

## What the treadmill exposes

It advertises itself as `KS-AP-C2S`. The list of services comes from the phone's Bluetooth cache
(`adb shell dumpsys bluetooth_manager`).

| Service | What it is | Used by OpenPad |
|---|---|---|
| `0x1800`, `0x1801` | Generic Access, Generic Attribute | no |
| `0x180A` | Device Information | only while Listen is on; never the serial number |
| **`0x1826`** | **Fitness Machine Service** | **yes, for everything that matters** |
| `24e2521c-f63b-48ed-85be-c5330a00fdf7` | KingSmith's "FTMS supplement" | optional, see [private-channel.md](private-channel.md) |
| `5833ff01-9b8b-5191-6142-22a4536ef123` | unknown, probably the Bluetooth chip vendor's | listen-only |

Inside the Fitness Machine Service:

| Characteristic | Name | Properties | What it does |
|---|---|---|---|
| `0x2ACC` | Fitness Machine Feature | read | what the machine supports (not used) |
| `0x2ACD` | **Treadmill Data** | notify | live numbers, about once a second |
| `0x2AD3` | Training Status | read, notify | idle, warming up, running… (not used) |
| `0x2AD4` | Supported Speed Range | read | minimum, maximum and step |
| `0x2AD5` | Supported Inclination Range | read | the C2S has no incline |
| `0x2AD7` | Supported Heart Rate Range | read | not used |
| `0x2AD9` | **Control Point** | write, indicate | commands: start, stop, set speed |
| `0x2ADA` | Machine Status | read, notify | events, such as a press on the remote |

Short UUIDs like `0x2ACD` stand for `00002acd-0000-1000-8000-00805f9b34fb`. The treadmill accepts
**one connection at a time**: while KS Fit is connected, OpenPad can't find it. Force-stop KS Fit.

## The protocol

All multi-byte numbers are little-endian.

### Live data (`0x2ACD`)

Every notification starts with 16 bits of flags that say which fields follow, always in this order:

| Bit | Fields | Type | Unit |
|---|---|---|---|
| 0, **when it's 0** | Speed | uint16 | 0.01 km/h |
| 1 | Average speed | uint16 | 0.01 km/h |
| 2 | Total distance | **uint24** | metres |
| 3 | Inclination, ramp angle | sint16, sint16 | 0.1 %, 0.1° |
| 4 | Elevation gain up, down | uint16, uint16 | 0.1 m |
| 5 | Pace | uint8 | 0.1 km/min |
| 6 | Average pace | uint8 | 0.1 km/min |
| 7 | Energy total, per hour, per minute | uint16, uint16, uint8 | kcal |
| 8 | Heart rate | uint8 | bpm |
| 9 | Metabolic equivalent | uint8 | 0.1 MET |
| 10 | Elapsed time | uint16 | seconds |
| 11 | Remaining time | uint16 | seconds |
| 12 | Force on belt, power | sint16, sint16 | N, W |
| **13** | **Step count (KingSmith's own, not in FTMS)** | uint24 | steps |

Bit 0 is inverted: speed is there when the bit is **0**. A machine may split one reading over several
notifications, so the app merges fields as they arrive.

For example, `84 04 2C 01 5A 00 00 05 00 FF FF FF 3C 00`:

- flags `0x0484`: speed (bit 0 is 0), distance, energy, elapsed time
- `2C 01` = 300, so 3.00 km/h
- `5A 00 00` = 90 m
- `05 00` = 5 kcal; `FF FF` and `FF` mean "not available" for per hour and per minute
- `3C 00` = 60 s

The C2S sends speed, distance, energy, elapsed time and steps.

### Commands (`0x2AD9`)

Write `[opcode, parameters…]`. The answer comes back as an indication on the same characteristic:
`[0x80, opcode, result]`.

| Opcode | Command | Parameter |
|---|---|---|
| `0x00` | Request control, needed first | none |
| `0x01` | Reset | none |
| `0x02` | Set target speed | uint16, 0.01 km/h |
| `0x03` | Set target inclination | sint16, 0.1 % (no use on the C2S) |
| `0x07` | Start or resume | none |
| `0x08` | Stop or pause | `0x01` stop, `0x02` pause |

Results: `01` ok, `02` not supported, `03` invalid value (such as a speed out of range), `04` failed,
`05` not permitted (usually: control wasn't requested).

A short session on the C2S:

```
subscribe  0x2AD9, 0x2ACD, 0x2ADA
read       0x2AD4        a0 00 80 02 0a 00: 1.60 to 6.40 km/h, step 0.10
write      00            request control      ← 80 00 01
write      07            start                ← 80 07 01
write      02 2C 01      speed 3.00 km/h      ← 80 02 01
write      08 01         stop                 ← 80 08 05  not permitted
write      08 02         pause                ← 80 08 01  the belt stops
```

### Events (`0x2ADA`)

| Opcode | Event |
|---|---|
| `0x01` | Reset |
| `0x02` | Stopped (`01`) or paused (`02`) by the user |
| `0x03` | Stopped by the safety key |
| `0x04` | Started or resumed by the user |
| `0x05` | Target speed changed (uint16, 0.01 km/h) |
| `0xFF` | Control lost: request it again |

The app follows these, so the remote and the phone stay in step.

## What the C2S does differently

Tested in December 2026 on firmware V74.02.26.

- The range is **1.6–6.4 km/h (1.0–4.0 mph)** in steps of 0.1 km/h.
- Start (`07`) works as in the standard. No private channel or mode change is needed.
- **Stop (`08 01`) is always refused** with "not permitted", even with control. Pause (`08 02`) is
  accepted, and the belt takes about 10 s to come to rest.
- Steps come in flag bit 13.
- **Every press of the remote** arrives at once as a `0x05` event. A press is 0.8 km/h (0.5 mph) on
  the firmware's own grid: 2.4 → 3.2 → 4.0. The step is fixed in the firmware, and KS Fit has no
  setting for it either.
- The treadmill goes to sleep by itself, and its counters can restart from zero mid-walk.

### The remote, and why there are no finer steps

OpenPad tells the remote's changes from its own (`RemoteWatch.kt`, `remote.js`): a `0x05` target it
didn't send recently, and that isn't on the way to one it did, is a press. It's logged as
`remote.press src=status from=… to=…` in km/h. For treadmills that send no such event, the belt
drifting off OpenPad's target is logged as `remote.press src=data dir=up|down`, and never acted on.
Each saved walk adds `remote.walk presses=n`.

Settings → Remote steps → **Fine** (off by default) turns a press into 0.1 mph (or 0.1 km/h): OpenPad
sends the old target plus or minus 0.1 instead, logged as `remote.fine from=… to=…`. The belt starts
toward the big step before the correction lands. It acts only on `src=status` presses while walking,
never while starting or stopping or within 5 s of STOP. After 8 fixes in 10 s it pauses itself
(`remote.fine.paused`) until the belt stops.

**It doesn't work on the C2S**, so it's hidden there and in the demo. Tested on 2026-12-13: the C2S
accepts the corrected speed (`80 02 01`), then 1–3.5 s later sends its own big-step target again, and
the belt settles there. It keeps its own target and steps from that, whatever OpenPad sets. OpenPad
takes that second event for an echo of its own command, because it lies between the old and new speed,
so it doesn't retry and never fights the treadmill. `fineSupported` decides by the treadmill's name.

## Connecting

1. Find a device that advertises `0x1826` or is named `KS-…`. In the web app, the browser's picker
   does this and needs a tap.
2. Read the speed range (`0x2AD4`), which sets the limits of the rail.
3. Subscribe to `0x2AD9`, `0x2ACD` and `0x2ADA`.
4. Request control. Nothing else is sent until you press something.

If the link drops, OpenPad retries after 1, 2, 4, 8, then every 15 seconds. It gives up after a
minute, unless the belt was moving when the link went.

A walk starts with the first speed above 0. It's saved once the belt has been still for a minute, if
it lasted at least 30 seconds.

## Safety

- **A lost connection doesn't stop the belt.** If it was moving, a full-screen warning says so. Keep
  the remote nearby.
- STOP is the largest button on the screen. It tries pause, stop, control + pause, control + stop,
  then a bare `08`, until one is accepted. It cancels any speed change still waiting and blocks new
  ones for 5 s. If all five are refused, a full-screen alarm tells you to use the remote.
- OpenPad never sends a speed above the treadmill's own maximum. START begins at the minimum speed;
  a preset, plan or goal starts at its own.

## The web app

It uses Web Bluetooth, which Chrome on Android has, and needs a secure page: HTTPS, or `localhost`,
which is why `dev.sh` uses `adb reverse`. History lives in the browser's IndexedDB. `sw.js` keeps an
offline copy, network first.

With the screen off, Chrome drops the Bluetooth connection. That, and STOP on the lock screen, is why
the everyday app is [native Android](android.md).

## Legal note

OpenPad implements a public Bluetooth SIG standard (*Fitness Machine Service 1.0*) and contains no code
or assets from KS Fit or KingSmith. The few KingSmith-specific bytes it knows are protocol facts,
described in my own words. It's for personal use with a device you own. "KingSmith", "WalkingPad" and
"KS Fit" are trademarks of their owners and are used here only to describe compatibility.
