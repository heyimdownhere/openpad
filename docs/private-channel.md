# KingSmith's extra services

FTMS gives speed, distance, energy, time and steps. For anything else, such as error codes, you have
to ask KingSmith's own service, the "FTMS supplement". This is what's known about it and what the C2S
answered.

The short version: the C2S answers reads after an unlock handshake. It reports no fault, and no auto
mode. It sends nothing on this service by itself. With both questions answered, the code that asked them
is gone from OpenPad, which now only listens. To get it back, look for `Supplement` and `readProperty` in
commit `4d8a0a3`, the one before the removal, or in version 0.5.2 (`ea00ba2`).

## The services

| Service | Characteristic | Properties |
|---|---|---|
| `24e2521c-f63b-48ed-85be-c5330a00fdf7` (supplement) | `…c5330b00fdf7` | notify: replies and events |
| | `…c5330d00fdf7` | write, write without response: commands |
| `5833ff01-9b8b-5191-6142-22a4536ef123` (probably the chip vendor's, for updates or the factory) | `5833ff02…` | write |
| | `5833ff03…` | notify |

KS Fit's code uses exactly these supplement UUIDs, plus `…0e00` and `…0f00` for another model. If you
come across `eed6d5cc…` or `e73e0001…`: those belong to a different device, not the C2S.

## The protocol

Recovered from KS Fit 6.6.5 (Flutter) by running [blutter](https://github.com/worawit/blutter) on
`libapp.so` (Dart 3.11.1), then confirmed on the treadmill. Only protocol facts are recorded here; no
KS Fit code is copied. The classes to look at are `WilinkDevice`, `FTMSSupplement` and
`WilinkDeviceSupplementExt`.

Every frame is

```
[group] [0x00] [length] [payload…] [checksum]      checksum = sum of the bytes before it & 0xFF
```

| Group | Meaning | KS Fit functions | Parser |
|---|---|---|---|
| `0x71` | System | `systemInfo`, `unlockCmd` | `_parseSystemInfo` |
| `0x72` | Properties | `readPropertyById`, `propertyList`, `setPropertyList`, `setLongPropertyById` | `_parseProperties` |
| `0x73` | Events from the treadmill | | `_parseEvent` (code `0x50` seen in the code) |
| `0x74` | Firmware update | `enterOTAMode`, `enterMotorOTAMode` | `_parseOTA` |
| `0x75` | Actions | `getActionList`, `excVoidAction`, `excUint16Action` | `FtmsActionExecutor` |

A trap when reading the compiled code: Dart stores small integers doubled, so these groups show up there
as `0xE2`, `0xE4` and `0xEA`.

### Unlock

`71 00 05 r k0 k1 k2 k3 cs`, where `r` is a random byte and `k` is the last four characters of the
Bluetooth name (`-C2S`) read as a little-endian number, plus `r`. The reply `71 80 00 …` means
accepted. It changes no setting. **Without it the C2S ignores reads**; after it, replies come within
about 100 ms.

### Properties

A read is `72 00 01 id cs`. The reply is `72 80 len`, then `id errCode lo hi` for each property, then
the checksum. An errCode of 0 means the read worked.

| ID | Name | ID | Name |
|---|---|---|---|
| 1 | unit | 8 | otherSwitch |
| 2 | autoStop | 9 | **readOnly** (a bundle of read-only values) |
| 3 | realTimePace | 10 | **modeStatus** |
| 4 | **motorVersion** | 11 | maxSpeed |
| 5 | **errCode** | 12 | zoneTime |
| 6 | childLock | 13 | lightColor |
| 7 | maxLimitSpeed | 200 | customProgram |

In modeStatus (`_setPropertyToBlueModel` in KS Fit), bits 5–7 are the mode (0 manual, 1 auto, 2 standby, 3 course, 4 program) and bit 8 says
whether auto mode is supported. Switching to auto would be a write, `72 01 03 0A 20 00 A0`.

There's no temperature in any protocol in the app. `voltage` and `electricCurrent` exist only in
KingSmith's older protocol (header `0x81`, on the `FE00` service of earlier WalkingPads), which the C2S
doesn't have. Unless they're part of property 9, they aren't available.

## Listening

Settings → Developer → **Listen** in the Android app, or the Listen switch in the web app. OpenPad writes
nothing to these services. On the next connect it reads the model, firmware, hardware and software versions
(`dev.info` in the log; never the serial number) and records whatever arrives on the two notify
characteristics as `ks.rx` and `ks.vendor.rx`. Identical packets in a row become a `.repeat` count. In the
web app, tap **Connect** and pick the treadmill again, so Chrome grants access to the extra services.

## Asking, if it's ever needed again

The removed code sent only the unlock (once per connection) and reads of properties 4, 5, 9 and 10, with
the belt stopped, after a confirmation, and waited 2 s for the reply. It couldn't build a set, firmware or
action command. Keep it that way.

## What the C2S answered

**2026-12-06, listening** over walks of 8 and 48 minutes: model `KS-C2S`, firmware `V74.02.26`,
hardware `ST`, software `V0.0.6`. Both subscriptions worked, but nothing arrived on either, whether
the belt was stopped, moving or changing speed. The remote wasn't pressed in this session.

**2026-12-07, reads** with the belt stopped. Without the unlock there was no reply. With it:

```
ks.tx  71 00 05 8d ba 43 32 53 85   unlock (r = 0x8d)
ks.rx  71 80 00 f1                  accepted
ks.tx  72 00 01 0a 7d               read modeStatus
ks.rx  72 80 04 0a 00 00 00 00      id 10, errCode 0, value 0x0000
ks.tx  72 00 01 05 78               read errCode
ks.rx  72 80 04 05 00 00 00 fb      id 5, errCode 0, value 0: no fault
```

modeStatus is all zeros: manual mode, auto not supported. KS Fit wouldn't offer auto on this treadmill
either, so don't send it the "set auto" command. The ksfit repo's `docs/auto-mode.md` has the full
analysis. OpenPad's own [hands-free plans](android.md#hands-free-plans) do the job instead.

## Why not just sniff KS Fit

Android's Bluetooth snoop log needs root on this phone (Galaxy S25 Ultra, December 2026). `adb
bugreport` leaves it out, the `BTSNOOP_LOG_SUMMARY` in `dumpsys` has no ACL data, the snoop socket (TCP
8872) doesn't answer, and SysDump's copy leaves `log/bluetooth/` empty. A hardware sniffer, such as an
nRF52840 dongle, would work.
