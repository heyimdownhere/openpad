# KingSmith extra services (research)

Standard FTMS gives us speed, distance, energy, time and steps. For device
health (error codes, motor current, run time) we need KingSmith's own
extensions. This page records what we know, what is still unverified, and how
OpenPad probes it safely.

## Corrections (2026-12-05)

Two things in the first version of this page were wrong:

1. **Wrong services.** It said the C2S's private services were `eed6d5cc…` and
   `e73e0001…`. Those belong to a *different* device in the phone's Bluetooth
   cache; the two tables were merged by mistake. The C2S's real table is below.
2. **Wrong group bytes.** It said supplement commands start with `0xE4`,
   `0xE2` and `0xEA`. Those were Dart's *tagged* integers (value × 2) read
   straight from the compiled code. The real bytes are half that: **`0x72`,
   `0x71` and `0x75`**. The reply parser in KS Fit confirms this: it compares
   untagged bytes against `0x71`…`0x75`.

## The C2S's GATT table

From the phone's GATT cache (`dumpsys bluetooth_manager`), the only cached
device with FTMS:

| Service | Characteristic | Properties | Notes |
|---|---|---|---|
| `0x1800`, `0x1801` | | | Generic Access / Attribute |
| `0x180A` | model, firmware, hardware, software | read | Device Information (OpenPad never reads the serial number) |
| **`0x1826`** | `0x2ACD`, `0x2AD9`, `0x2ADA`, … | | **FTMS: everything OpenPad needs** |
| **`24e2521c-f63b-48ed-85be-c5330a00fdf7`** | `…c5330b00fdf7` | notify | **KingSmith "FTMS supplement": replies and events** |
| | `…c5330d00fdf7` | write, write-without-response | **Supplement commands** |
| `5833ff01-9b8b-5191-6142-22a4536ef123` | `5833ff02…` write, `5833ff03…` notify | | Unknown, probably the Bluetooth chip vendor's (OTA / factory) |

KS Fit's code references exactly these supplement UUIDs (`…0b00`, `…0d00`,
plus `…0e00` / `…0f00` for another model).

## The supplement protocol (from KS Fit 6.6.5, Flutter)

Recovered with [blutter](https://github.com/worawit/blutter) from
`libapp.so` (Dart 3.11.1). Only protocol facts are recorded here; no KS Fit
code is copied. Classes: `WilinkDevice`, `FTMSSupplement`,
`WilinkDeviceSupplementExt`.

### Frame

```
[group] [0x00] [length] [payload …] [checksum]
checksum = (sum of all previous bytes) & 0xFF
```

The middle `0x00` and `length` are inferred from `readPropertyById`, which
builds `[0x72, 0x00, 0x01, id]` and appends the checksum.

| Group | Meaning | KS Fit functions | Parser |
|---|---|---|---|
| `0x71` | System | `systemInfo`, `unlockCmd` | `_parseSystemInfo` |
| `0x72` | Properties | `readPropertyById`, `propertyList`, `setPropertyList`, `setLongPropertyById` | `_parseProperties` |
| `0x73` | Events (treadmill → phone) | | `_parseEvent` (event code `0x50` seen) |
| `0x74` | OTA (firmware update) | `enterOTAMode`, `enterMotorOTAMode` | `_parseOTA` |
| `0x75` | Actions | `getActionList`, `excVoidAction`, `excUint16Action` | `FtmsActionExecutor` |

### Unlock

KS Fit logs `"supplement read: 过滤解锁前的数据"` ("filtering data received
before unlock"), so it ignores supplement replies until it has sent an unlock
command. Unlock is `0x71 0x05 …` with a 4-byte value from `Random.nextInt`,
so it doesn't look like a secret key. **We don't know whether the treadmill
itself requires the unlock before it answers reads.** If the read below gets no
reply, that's the likely reason.

### Property IDs (`FTMSPropertyType`)

| ID | Name | ID | Name |
|---|---|---|---|
| 1 | unit | 8 | otherSwitch |
| 2 | autoStop | 9 | **readOnly** (bundle of read-only values) |
| 3 | realTimePace | 10 | modeStatus |
| 4 | **motorVersion** | 11 | maxSpeed |
| 5 | **errCode** | 12 | zoneTime |
| 6 | childLock | 13 | lightColor |
| 7 | maxLimitSpeed | 200 | customProgram |

Read property 5 (error code): **`72 00 01 05 78`**.

### Voltage, current and temperature

- `voltage` and `electricCurrent` exist only in KingSmith's **older key-value
  protocol** (header `0x81` on the `FE00` service of earlier WalkingPads). The
  C2S doesn't expose `FE00`, so they're likely unavailable, unless they're part
  of property 9 (`readOnly`).
- **There is no temperature field** in any protocol in the app.

## How OpenPad probes it (safely)

**Rules:** OpenPad never sends set, unlock, OTA or action commands. The code
can't even build them: `Supplement.readProperty()` accepts only IDs 4, 5, 9 and 10,
and that is enforced by a unit test.

### 1. Listen-only (both apps)

Settings → Developer → **Listen** on. On the next connect, OpenPad:

1. Reads Device Information (model, firmware, hardware, software) → `dev.info`.
2. Subscribes to supplement notify (`…0b00`) → `ks.rx`, and vendor notify
   (`5833ff03`) → `ks.vendor.rx`. Identical consecutive packets are collapsed
   into `.repeat` counts.

It writes nothing. Web app: tap **Connect** and pick the treadmill again so
Chrome grants the extra services.

### 2. One read of the error code (native app only)

Settings → Developer → **Read error code (experimental)**. It only works when
connected with the belt stopped, and asks for confirmation. It sends
`72 00 01 05 78` once to `…0d00`, waits 2 s for a `0x72` reply on `…0b00`, and
logs `ks.reply` (with a checksum check) or `ks.noreply`.

### Test plan

1. Native app: turn **Listen** on, then connect.
2. Belt stopped, 30 s: does anything arrive on `ks.rx` or `ks.vendor.rx`?
3. Walk at the lowest speed for 1 minute and change speed once. Any `0x73` events?
4. Stop the belt. Tap **Read error code** once.
5. Settings → Copy log, and paste it into the next session.

What we learn:
- **A `72 …` reply:** decode the error code, then try 4 (motor version) and 9
  (read-only bundle).
- **No reply:** the treadmill probably wants the unlock first. Decide
  separately whether that's worth sending.
- **`73 50 …` events while walking:** these may carry the live values (current,
  run time) without any request.

### Results

- **2026-12-06, listen-only, 8 min + 48 min walks (OpenPad 0.2.1):** Device Information
  read fine: model `KS-C2S`, firmware `V74.02.26`, hardware `ST`, software
  `V0.0.6`. Both subscriptions succeeded (`ks.listening`), but **nothing
  arrived** on `ks.rx` or `ks.vendor.rx`: not with the belt stopped, not while
  walking, not on speed changes. So the supplement channel doesn't push data
  by itself; any health values would need a request. The remote wasn't pressed
  in this session. Error-code read not tried yet.

## Why we couldn't just sniff KS Fit

Android's HCI snoop log needs root on this Samsung (Galaxy S25 Ultra, December 2026):
`adb bugreport` omits it, the `BTSNOOP_LOG_SUMMARY` in `dumpsys` has no ACL
data, the snoop socket (TCP 8872) doesn't answer, and SysDump's copy leaves
`log/bluetooth/` empty. A hardware sniffer (nRF52840 dongle) would work.

## Auto mode check (OpenPad 0.2.3)

Settings → Developer → **Check auto mode** sends one read of property 10
(`modeStatus`): `72 00 01 0A 7D`, belt stopped. In the reply, bit 8 = auto mode
supported, and bits 5–7 = current mode (0 manual, 1 auto, 2 standby). The
result goes to the toast and the log (`ks.mode`). Switching modes would need a
property *set*, which OpenPad still can't build. The ksfit repo's
`docs/auto-mode.md` has the full analysis.

### 2026-12-07: reads unanswered, unlock added (debug builds only)

OpenPad Debug 0.2.3 sent `72 00 01 0a 7d` (modeStatus) and `72 00 01 05 78`
(errCode) with the belt stopped, subscribed to `…0b00`. **No reply** to either.
Most likely the C2S ignores reads until the unlock handshake. Debug builds now
have Settings → Developer → **Unlock + check auto mode**, which sends
`71 00 05 r k0..k3 cs` once (k = "-C2S" little-endian + r; see
`Supplement.unlock`). If the reply is `71 80 00 …` (accepted), it reads
modeStatus straight after. Set, OTA and action commands still can't be built.


### 2026-12-07: unlock works, C2S reports no auto mode

Same session, OpenPad Debug 0.2.3, belt stopped:

```
ks.tx  71 00 05 8d ba 43 32 53 85   unlock (r = 0x8d)
ks.rx  71 80 00 f1                  accepted
ks.tx  72 00 01 0a 7d               read modeStatus
ks.rx  72 80 04 0a 00 00 00 00      id 10, errCode 0, value 0x0000
ks.tx  72 00 01 05 78               read errCode
ks.rx  72 80 04 05 00 00 00 fb      id 5, errCode 0, value 0 (no fault)
```

- **The unlock is required.** Without it the C2S ignores reads; after it,
  replies arrive within ~100 ms.
- The handshake and the reply layout match the KS Fit analysis byte for byte
  (`72 80 len [id errCode lo hi] cs`).
- **modeStatus = 0x0000:** mode manual, and every capability bit is clear,
  including **autoSupport (bit 8) = 0**. The C2S (firmware V74.02.26) says it
  has no auto mode, and KS Fit wouldn't offer it on this treadmill either. Don't
  send the "set auto" command.
- Error code 0: no fault stored.

Since then (0.2.3 release): **Read error code** and **Check auto mode** send the
unlock automatically, once per connection, before the read. The debug-only
unlock button is gone.
