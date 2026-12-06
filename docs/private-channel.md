# KingSmith private channel (listen-only research)

The C2S exposes two GATT services beyond standard FTMS. KS Fit uses them for
data that FTMS does not cover. Its code contains fields named `voltage`,
`electricCurrent`, `errorCode` and `lastTotalTime`. We want those for device
health: rising motor current at a constant speed is an early sign of a dry belt
or a worn motor, and total run time tells us when the belt needs lubricating.

| Service | Characteristic | Properties | Notes |
|---|---|---|---|
| `eed6d5cc-c3b2-4d7b-8c6b-7acbf7965bb6` | `2fb6a5aa-1219-4129-bc97-dd4df70613cd` | write-without-response, notify | Main private channel |
| `e73e0001-ef1b-4e74-8291-2e4f3164f3b5` | `e73e0002-ef1b-4e74-8291-2e4f3164f3b5` | read | Unknown, read once |
| `0x180A` Device Information | model, firmware, hardware, software | read | Standard |

## Why not just sniff KS Fit?

We tried to capture KS Fit's traffic with Android's HCI snoop log (December
2026, Galaxy S25 Ultra). It was not possible without root:

- `adb bugreport` does not include the snoop log on this Samsung firmware.
- The `BTSNOOP_LOG_SUMMARY` in `dumpsys bluetooth_manager` holds only HCI
  commands and events. ACL data, which carries the GATT traffic, is stripped.
- The snoop log socket (TCP 8872) does not answer.
- Samsung SysDump (`*#9900#` → Copy to sdcard) creates `log/bluetooth/` but
  leaves it empty.

Other options are a hardware sniffer (nRF52840 dongle) or static analysis of
KS Fit's Flutter code (in progress; see below).

## Listen-only mode in OpenPad

Settings → Developer → **Listen to private channel**. When this is on, the next
connect will:

1. Read Device Information (model, firmware, hardware, software revision) and log
   it as `dev.info`. The serial number is deliberately **not** read.
2. Read `e73e0002` once and log it as `ks.info` (hex).
3. Subscribe to notifications on `2fb6a5aa` and log every packet as `ks.rx`
   (hex and length). Identical consecutive packets are collapsed into
   `ks.rx.repeat` counts so the 500-entry log isn't flooded.

**OpenPad never writes to the private channel.** It only subscribes and reads.
Sending unknown bytes to a motor controller could change settings or move the
belt, so writes stay out of scope until the protocol is understood.

**Permissions:** Web Bluetooth grants access per service when you pick the
device. After updating, tap **Connect** and choose the treadmill again; an
automatic reconnect reuses the old permission, which doesn't include the
private services. If they're missing, the log says `ks.unavailable`.

**Privacy:** the log still stays on the phone. Packets are stored as hex only,
and log strings are capped at 120 characters (about 40 bytes).

### Session plan

1. Turn the switch on and tap Connect (pick the C2S again).
2. Leave the belt stopped for 30 s. Does the treadmill send anything on its own?
3. Start at the lowest speed for 1 minute, then change speed once.
4. Stop. Copy the log from Settings.

What we learn:
- **Nothing arrives:** the treadmill only answers requests, so we need the
  request format from static analysis.
- **Packets arrive:** compare them across speeds. Fields that scale with speed
  or load are candidates for current and voltage.

## Static analysis of KS Fit (Flutter): findings

KS Fit 6.6.5 is built with Flutter / Dart 3.11.1. We recovered class, function
and enum names from `libapp.so` with [blutter](https://github.com/worawit/blutter).
Only protocol facts are recorded here; no KS Fit code is copied into OpenPad.

### 1. KS Fit never uses the C2S's private GATT services

None of the private UUIDs (`eed6d5cc…`, `2fb6a5aa…`, `e73e0001…`) appear
anywhere in the app. They are probably the Bluetooth chip vendor's own services
(firmware update or factory test), not a data channel. The listen-only mode
above may still show whether they send anything, but don't expect motor data
there.

### 2. KingSmith extends FTMS with "supplement" commands

The C2S code path is `WilinkDevice` with `FTMSSupplement`. Commands are byte
lists that end in an 8-bit checksum (sum of all bytes & 0xFF, from
`wrapSupplementCmd`), and they start with a group byte:

| Group | Functions | Shape (tentative) |
|---|---|---|
| `0xE4` | `readPropertyById`, `propertyList`, `setPropertyList`, `setLongPropertyById` | read: `E4 00 02 <id> <sum>`; set long: `E4 … 04 …` |
| `0xE2` | `systemInfo`, `unlockCmd` | system info: `E2 … 02 10 …`; unlock uses a random key |
| `0xEA` | `getActionList`, `excVoidAction`, `excUint16Action` | runs device actions; void `EA … 02 02`, uint16 `EA … 04 06 …` |

The transport is almost certainly the standard FTMS control point (`0x2AD9`),
using opcodes outside the FTMS range, with replies as indications. That is the
same characteristic OpenPad already uses. **Unverified:** the exact byte order
of the middle fields needs one device test.

### 3. Property IDs (`FTMSPropertyType`)

| ID | Name | ID | Name |
|---|---|---|---|
| 1 | unit | 8 | otherSwitch |
| 2 | autoStop | 9 | **readOnly** (bundle of read-only values) |
| 3 | realTimePace | 10 | modeStatus |
| 4 | **motorVersion** | 11 | maxSpeed |
| 5 | **errCode** | 12 | zoneTime |
| 6 | childLock | 13 | lightColor |
| 7 | maxLimitSpeed | 200 | customProgram |

### 4. Voltage, current and temperature

- `voltage` and `electricCurrent` exist, but only in KingSmith's **older
  key-value protocol** (header `0x81`, the `FE00` service on earlier
  WalkingPads; fields include `noloadStop`, `startupSpeed`, `sensitivity`).
  **The C2S doesn't expose `FE00`**, so these are likely unavailable on it,
  unless they're part of property 9 (`readOnly`).
- **There is no temperature field** in any protocol in the app.

### What this means for OpenPad

Realistic device-health data on the C2S:

| Data | How | Risk |
|---|---|---|
| Error code | read property 5 | Low (read) |
| Motor firmware version | read property 4 | Low (read) |
| Possibly more (run time, current) | read property 9 and decode | Low (read), format unknown |
| Motor temperature | not available | n/a |

Next step: one supervised test that sends a single **read** of property 5
(`errCode`) to the control point and logs the reply, with the belt stopped.
OpenPad must never send set or action commands (`E4` set, `E2` unlock, `EA`) to
a motor controller without fully understanding them.
