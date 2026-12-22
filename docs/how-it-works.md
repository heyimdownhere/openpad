# How OpenPad works

OpenPad is a small, private replacement for the KS Fit app. It controls a
KingSmith WalkingPad **C2S** directly over Bluetooth Low Energy. It has no
account, no analytics SDKs and no servers: workout data stays on the phone
unless you export it.

This document explains what we found, how the treadmill's Bluetooth protocol
works, and how the app uses it.

---

## 1. Background: why not just use KS Fit?

We analysed KS Fit 6.6.5 (`com.kingsmith.xiaojin`). The analysis files are in
`~/projects/ksfit/` and are deliberately **not** part of this repo. To control
a treadmill, the app ships:

- Analytics and tracking SDKs: Umeng (Alibaba), Tencent Bugly, Alipay security
  SDK, Facebook, Firebase, and push SDKs from Xiaomi, Huawei, Vivo, Oppo and
  Meizu.
- Permission requests for SMS, call log, phone calls, accounts, camera,
  location and system logs. The SMS and call-log code forwards notifications to
  their smartwatch.
- `QUERY_ALL_PACKAGES`, which lets it see every installed app.
- Live connections to servers in China.

We found no proof that it exfiltrates personal data. But none of this is
needed to make a belt move, so we went around the app.

**Important:** OpenPad contains **no KS Fit code**. The treadmill speaks a
public Bluetooth standard (FTMS, below), and OpenPad is written from that
specification. Reading the decompiled app only told us *which* protocol to
use.

---

## 2. What the treadmill exposes

The phone had already cached the treadmill's GATT table (its list of
Bluetooth services) from KS Fit sessions. We read it with
`adb shell dumpsys bluetooth_manager`.

- **Advertised name:** `KS-AP-C2S`
- **Address:** ends in `14:FD`

| Service UUID | Name | Used by OpenPad? |
|---|---|---|
| `0x1800` | Generic Access (device name) | no |
| `0x1801` | Generic Attribute | no |
| `0x180A` | Device Information (model, firmware, manufacturer) | read once, for display |
| **`0x1826`** | **Fitness Machine Service (FTMS)** | **yes: this is everything we need** |
| `24e2521c-f63b-48ed-85be-c5330a00fdf7` | KingSmith "FTMS supplement" (`…0b00` notify, `…0d00` write) | listen-only, plus one experimental read ([private-channel.md](private-channel.md)) |
| `5833ff01-9b8b-5191-6142-22a4536ef123` | Unknown, probably the Bluetooth chip vendor's | listen-only |

> **Correction (2026-12-05):** an earlier version of this table listed
> `e73e0001…` and `eed6d5cc…` as the C2S's private services. Those came from
> a *different* device in the phone's GATT cache. The C2S's own table is the
> one above.

### FTMS characteristics on the C2S

| UUID | Name | Properties | What it does |
|---|---|---|---|
| `0x2ACC` | Fitness Machine Feature | read | Bitmask of what the machine supports |
| `0x2ACD` | **Treadmill Data** | notify | Live stats about once a second: speed, distance, time, calories, steps… |
| `0x2AD3` | Training Status | read, notify | Idle / warming up / running / cooling down… |
| `0x2AD4` | Supported Speed Range | read | Min speed, max speed, step size |
| `0x2AD5` | Supported Inclination Range | read | Exposed but the C2S has no incline (expected to be 0–0) |
| `0x2AD7` | Supported Heart Rate Range | read | Unused |
| `0x2AD9` | **Fitness Machine Control Point** | write, indicate | **Commands**: start, stop, set speed |
| `0x2ADA` | Fitness Machine Status | read, notify | Events such as "stopped by user (remote)" or "speed changed" |

FTMS is defined by the Bluetooth SIG in the *Fitness Machine Service 1.0*
specification. Zwift, Kinomap and other apps use the same standard to talk to
treadmills and bikes.

---

## 3. Bluetooth LE in 60 seconds

- The treadmill is a **peripheral** that advertises its name. The phone is the
  **central** and connects to it.
- After connecting, data is organised as **services**, which contain
  **characteristics**. Each has a UUID. Short ones like `0x2ACD` expand to
  `00002acd-0000-1000-8000-00805f9b34fb`.
- You can **read** a characteristic, **write** to it, or **subscribe** to it.
  A *notify* subscription pushes updates to you. *Indicate* does the same but
  the phone acknowledges each update.
- **Only one central can be connected at a time.** KS Fit must be fully
  closed (force-stop it) or the C2S will not be visible.

---

## 4. The protocol in detail

All multi-byte numbers are **little-endian**.

### 4.1 Reading live data: Treadmill Data (`0x2ACD`)

Every notification starts with a 16-bit **flags** field. The flags say which
fields follow, in this fixed order:

| Flag bit | Field(s) present | Type | Unit |
|---|---|---|---|
| bit 0 **= 0** | Instantaneous Speed | uint16 | 0.01 km/h |
| 1 | Average Speed | uint16 | 0.01 km/h |
| 2 | Total Distance | **uint24** | metres |
| 3 | Inclination, Ramp Angle | sint16, sint16 | 0.1 %, 0.1° |
| 4 | Positive / Negative Elevation Gain | uint16, uint16 | 0.1 m |
| 5 | Instantaneous Pace | uint8 | 0.1 km/min |
| 6 | Average Pace | uint8 | 0.1 km/min |
| 7 | Total Energy, Energy/hour, Energy/min | uint16, uint16, uint8 | kcal |
| 8 | Heart Rate | uint8 | bpm |
| 9 | Metabolic Equivalent | uint8 | 0.1 MET |
| 10 | Elapsed Time | uint16 | seconds |
| 11 | Remaining Time | uint16 | seconds |
| 12 | Force on Belt, Power Output | sint16, sint16 | N, W |

Bit 0 is inverted ("More Data"). When it is **0**, the speed field **is**
present. A machine may split one reading across several notifications, so the
parser merges fields as they arrive.

Example: `84 04 2C 01 5A 00 00 05 00 FF FF FF 3C 00` decodes to

- flags `0x0484`: bit 0 = 0, so speed is present; bit 2 = distance; bit 7 =
  energy; bit 10 = elapsed time
- speed `2C 01` = 300 → **3.00 km/h**
- distance `5A 00 00` = **90 m**
- energy `05 00` = **5 kcal** total. `FF FF` and `FF` mean "not available" for
  kcal/hour and kcal/min.
- elapsed time `3C 00` = **60 s**

> The C2S may report **step count** in a manufacturer-specific way, or not at
> all. FTMS has no step field. If KS Fit shows steps, they may come from the
> private channel. We will check on the real device (see §7).

### 4.2 Sending commands: Control Point (`0x2AD9`)

Write `[opcode, parameters…]`. The treadmill replies with an **indication** on
the same characteristic: `[0x80, opcode, result]`.

| Opcode | Command | Parameter |
|---|---|---|
| `0x00` | **Request Control** (must be sent first) | none |
| `0x01` | Reset | none |
| `0x02` | **Set Target Speed** | uint16, 0.01 km/h |
| `0x03` | Set Target Inclination | sint16, 0.1 % (not useful on the C2S) |
| `0x07` | **Start or Resume** | none |
| `0x08` | **Stop or Pause** | uint8: `0x01` = stop, `0x02` = pause |

| Result code | Meaning |
|---|---|
| `0x01` | Success |
| `0x02` | Op code not supported |
| `0x03` | Invalid parameter (for example, speed out of range) |
| `0x04` | Operation failed |
| `0x05` | Control not permitted (you forgot Request Control) |

**Typical session:**

```
subscribe  0x2AD9 (indications), 0x2ACD, 0x2ADA (notifications)
read       0x2AD4                 → e.g. min 0.50 km/h, max 6.00 km/h, step 0.10
write      0x2AD9  00             → request control      ← 80 00 01
write      0x2AD9  07             → start                ← 80 07 01
write      0x2AD9  02 2C 01       → set speed 3.00 km/h  ← 80 02 01
…live 0x2ACD notifications…
write      0x2AD9  08 01          → stop                 ← 80 08 01
```

### 4.3 Events: Fitness Machine Status (`0x2ADA`)

These are the treadmill telling *us* that something changed, for example when
you use the physical remote:

| Opcode | Event |
|---|---|
| `0x01` | Reset |
| `0x02` | Stopped or paused by user (param `0x01` stop / `0x02` pause) |
| `0x04` | Started or resumed by user |
| `0x05` | Target speed changed (uint16, 0.01 km/h) |
| `0xFF` | Control permission lost (re-send Request Control) |

The app's UI follows these events, so the remote and the phone stay in sync.

**Remote presses.** Both apps tell the remote's speed changes apart from their
own (`RemoteWatch.kt` ⇄ `web/js/remote.js`). A `0x05` target that OpenPad
didn't send recently, and that isn't on the way to one it sent, is a press:
logged as `remote.press src=status from=… to=…` (km/h). If the treadmill sends
no such event, the belt moving away from OpenPad's target while OpenPad sent
nothing is logged as `remote.press src=data dir=up|down` (log only, never acted
on). Each saved walk adds `remote.walk presses=n`. The C2S (firmware V74.02.26)
sends `0x05` at once for every press, so its presses log as `src=status`; each
is 0.8 km/h on the firmware's own grid (2.4 → 3.2 → 4.0).

**Fine remote steps** (Settings → Remote steps → Fine, off by default): when a
`src=status` press arrives while walking, OpenPad sends the previous target
± 0.1 mph (or 0.1 km/h) instead, logged as `remote.fine from=… to=…`. The belt
starts toward the remote's 0.5 mph step before the correction lands. It never
acts on `src=data`, while starting or stopping, or within 5 s of STOP, and it
pauses itself (`remote.fine.paused`) after 8 fixes in 10 s until the belt
stops. **Not offered on the C2S** (nor in the demo): tested 2026-12-13, it
accepts the corrected speed, then 1–3.5 s later sends its own big-step target
again and the belt settles there. The firmware keeps its own target and steps
from it, whatever OpenPad set (`fineSupported` decides by the treadmill's name).

---

## 5. App design

### Platform: a web app using Web Bluetooth (PWA)

Chrome on Android supports the Web Bluetooth API. OpenPad can therefore be a
single web page that you "Add to Home screen". It then launches like a normal
app.

- **No app store, no Android SDK, no signing.** It's one HTML/JS file.
- **Fully local.** No backend. Workout history lives in the browser's
  IndexedDB, with CSV export.
- **Requires a secure context.** The page must load over HTTPS or from
  `localhost`.
  - Development: run a local server and `adb reverse tcp:8000 tcp:8000`. The
    phone then opens `http://localhost:8000`, which counts as secure.
  - Everyday use: host the static files anywhere with HTTPS, such as GitHub
    Pages, Cloudflare Pages or your own Tailscale node. There are no secrets in
    the code.

**Update:** the everyday app is now native Android (Kotlin), for screen-off
operation and lock-screen STOP. The web app stays as a quick testing tool.
See [android.md](android.md).

### Structure

```
openpad/
├── android/            Native app (everyday use), see docs/android.md
├── web/                Web Bluetooth app (quick testing)
│   ├── index.html      UI: big START / STOP, speed rail, presets, live stats
│   ├── js/ftms.js      Bluetooth layer: connect, subscribe, encode commands
│   ├── js/parse.js     Pure functions: decode Treadmill Data / status / responses
│   ├── js/store.js     IndexedDB session history + CSV export
│   ├── sw.js           Offline copy: network first, cached files when offline
│   └── test/           Node unit tests using captured byte samples
└── docs/
```

Both apps keep the protocol code free of Bluetooth calls (`parse.js`,
`Ftms.kt`), so it is unit-tested on the computer with real byte captures,
without the treadmill.

### Connection flow

1. The user taps **Connect**. `navigator.bluetooth.requestDevice({ filters:
   [{ services: [0x1826] }, { namePrefix: 'KS-' }] })`. The browser's device
   picker is a required user gesture.
2. `gatt.connect()`, then get service `0x1826`.
3. Read the speed range (`0x2AD4`) to set the slider limits.
4. Subscribe to `0x2ACD`, `0x2ADA` and `0x2AD9`.
5. Send **Request Control** (`0x00`).
6. Enable the controls. Record a session from the first speed above 0 until
   stop.
7. If the connection drops, auto-reconnect with backoff. **The belt keeps
   running on its own when Bluetooth disconnects.**

---

## 6. Safety

- **A lost connection does not stop the belt.** Keep the physical remote
  nearby. The app shows a full-screen "DISCONNECTED: use the remote" banner.
- STOP is the largest button on screen and always enabled while connected.
  **The C2S refuses FTMS stop (`08 01`) with "not permitted"**, so STOP sends
  pause (`08 02`) first, which the C2S accepts, then falls back through stop,
  control + pause, control + stop and bare `08`. If every one is refused, a
  full-screen alarm tells you to use the remote. STOP also cancels any queued
  speed change and blocks new ones for 5 s.
- The app never sends a speed above the treadmill's reported maximum, and it
  starts at the minimum speed.
- No commands are sent automatically on connect, apart from Request Control.

---

## 7. Open questions to verify on the device (answered)

Answers from testing on the C2S (December 2026):

1. **Start `07` works**; no private channel or mode change needed.
2. Speed range is **1.6–6.4 km/h (1.0–4.0 mph)**, step 0.1.
3. Data includes speed, distance, energy, elapsed time and a **step count**
   in flag bit 13 (a KingSmith extension).
4. **Stop `08 01` is refused; pause `08 02` works** (see §6).

Original notes:

Tools: **nRF Connect** (free Android app) lets us poke the treadmill by hand
before writing code. Force-stop KS Fit first.

1. Does the C2S accept FTMS **Start** (`07`), or does it need its private
   channel (`eed6d5cc…`) or a mode change first? Some WalkingPads only take
   remote speed commands in "manual" mode.
2. Exact speed range from `0x2AD4`. We expect 0.5–6.0 km/h for the C2S.
3. Which Treadmill Data flags it sends. Is there elapsed time, energy, steps?
4. Does it emit `0x2ADA` events when the physical remote is used?

If (1) fails, the fallback is to observe what KS Fit writes to the private
characteristic. We can log BLE traffic with Android's *Bluetooth HCI snoop
log*, open it in Wireshark, and replicate only the minimal commands needed.

---

## 8. Roadmap

1. **v0.1:** Connect, live stats, start/stop, speed control. Verify on the C2S.
2. **v0.2:** Session history (IndexedDB), daily totals, CSV export.
3. **v0.3:** Installable PWA (manifest, icon, offline cache: done, `web/sw.js`), hosted over HTTPS (not yet).
4. **v0.2 native:** Android app with screen-off operation, lock-screen
   controls and on-device history ([android.md](android.md)).
5. **Later, optional:** Health Connect export, simple programmes (intervals,
   step goals).

---

## 9. Legal note

OpenPad implements a public Bluetooth SIG standard and contains no code or
assets from KS Fit or KingSmith. The few KingSmith-specific bytes it knows
(see private-channel.md) are protocol facts, described in our own words. It is for personal use with a device you
own. "KingSmith", "WalkingPad" and "KS Fit" are trademarks of their owners
and are used here only to describe compatibility.
