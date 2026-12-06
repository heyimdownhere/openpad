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

## Static analysis of KS Fit (Flutter)

KS Fit's app logic is compiled Dart (`lib/arm64-v8a/libapp.so`). The plan is to
recover class and function names with a Dart AOT decompiler, then find the code
that builds and parses packets for the private channel. Findings will go here.
