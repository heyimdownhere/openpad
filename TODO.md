# OpenPad MVP TODO

The MVP is done when I can walk a full session on the C2S using only
OpenPad, see live stats, and find the session in my history afterwards. KS Fit
should not be needed at any point.

Protocol details: [docs/how-it-works.md](docs/how-it-works.md).

## Principles (every item below is judged against these)

1. **Easy to use / good UI/UX.** One screen to walk. Connect → Start in at most two taps. It must be usable one-handed while walking, and nothing needs explaining.
2. **Small and quick.** No frameworks, no dependencies, no build step. Keep the app as small as practical; size is a goal, not a hard limit. First paint **< 1 s** on the phone, and controls respond instantly.
3. **Privacy.** Nothing leaves the phone. No accounts, analytics, CDNs, fonts or network calls of any kind. Local troubleshooting logs record **device and protocol events only, never personal details**.

## Web app plan (sections 0–8): done
Tidied 2026-12-07; the full original checklist is in git history (before this commit).
- [x] Device verified on the real C2S (2026-12-06): FTMS data, control point, speed range, status events, device info
- [x] Connection: picker (FTMS / `KS-`), Request Control (re-sent on control lost), state display, auto-reconnect, remembered device
- [x] Controls: STOP always available, start at minimum speed, − / + clamped to the device range, presets (long-press to edit), speed rail
- [x] Live stats parsed from every Treadmill Data flag (`web/js/parse.js`), unknown fields hidden
- [x] History in IndexedDB with today/week totals, CSV export, delete
- [x] Safety: "Connection lost" banner while the belt was moving, speed capped at the device maximum, Wake Lock
- [x] Local troubleshooting log: relative timestamps, masked addresses, Copy / Download, unit-tested
- [x] Shell: no build step, CSP `connect-src 'none'`, OLED / Navy themes, haptics, manifest, `dev.sh` (adb reverse), no-Bluetooth message
- [x] Tests: parser, encoding, session, STOP and log unit tests (`web/test/`)

## Android app (docs/android.md)
- [x] Kotlin + Compose project in `android/`, release APK ~2.1 MB, no INTERNET permission
- [x] Port protocol, units, session, log and STOP logic from the web app, with 37 JVM unit tests
- [x] Walk screen (mockup 18): speed, tiles, speed rail, 3 presets (long-press to edit), START/STOP
- [x] Connect: scan for FTMS / `KS-` devices, remember the treadmill, reconnect on launch
- [x] Foreground service: stays connected with the screen off; notification − / STOP / + (lock screen)
- [x] Safety: full-screen alarm + high-priority notification + vibration on link loss or refused STOP
- [x] History (SQLite) with today/week totals, delete, CSV export via the system file picker
- [x] Settings: units, theme (Auto / OLED / Navy), log Copy / Save / Clear, Developer tools
- [x] No backups (`allowBackup=false`, extraction rules exclude everything)
- [x] Demo mode: simulated C2S (real STOP path, walks not saved); verified on the phone
- [x] Installed on the phone (release build); fixed invisible default text colour
- [ ] Run the manual checklist on the real treadmill: connect, start, presets, rail, lock-screen STOP, remote stop, walk out of range, reconnect
- [x] Health Connect sync (0.3.0)

## Next session: first real-treadmill test (2026-12-06)

OpenPad 0.2.1 was installed for this test (0.2.2 now).

- [x] Settings → Developer → turn **Listen** on
- [x] Close KS Fit, open OpenPad → **Find treadmill** → tap **KS-AP-C2S**
- [ ] Belt stopped for 30 s (does anything arrive on the extra services?)
- [x] Walk: tap a preset, try the slider and + / −, change speed at least once
- [x] Lock the phone and press **STOP** on the notification: works on the S25 Ultra since 0.5.1 (2026-12-22); before that the notification was "silent" and Samsung hid it there. The Quick Settings tile works too
- [x] Belt stopped: Settings → Developer → **Read error code** (send once): no reply until the unlock; with it, error code 0 (2026-12-07, docs/private-channel.md)
- [x] Settings → Troubleshooting log → **Copy**, and paste it to Claude to decode

Results (8 min + 48 min walks): the extra services stayed silent; device info read fine
(KS-C2S, firmware V74.02.26, hardware ST, software V0.0.6). Two bugs found and
fixed in 0.2.2: a second STOP tap while the belt was slowing sent four refused
stop commands, and after the treadmill went to sleep the app kept reconnecting
every 15 s with its notification up (now gives up after 60 s if the belt is
stopped).

## Remote control

The physical remote changes speed by 0.5 mph per press. That step is set in the
treadmill firmware; KS Fit has no setting for it either.

- [x] Confirm what a remote press looks like over Bluetooth: a Fitness Machine Status (`0x2ADA`) "target speed changed" event, a Treadmill Data speed jump, or a `0x73` supplement event. Both apps now log `remote.press src=status` (a target event OpenPad didn't send) or `src=data` (the belt left OpenPad's target on its own): press the remote a few times mid-walk, then copy the log
  - **Answer (2026-12-13, C2S firmware V74.02.26):** a Fitness Machine Status target-speed event (`05 xx xx`) arrives at once for every press, so presses log as `src=status`. Each press is 0.8 km/h on the firmware's grid (2.4 → 3.2 → 4.0)
- [x] Optional "fine remote steps" setting: when the speed jumps by 0.5 mph without OpenPad asking, set it to the previous speed ± 0.1 instead (only works while connected; the belt starts toward the big step before the correction lands). Settings → Remote steps → Normal / Fine, both apps, off by default. Acts only on `src=status` presses, only while walking (not starting, stopping or just after STOP), and pauses itself after 8 fixes in 10 s until the belt stops
- [x] Try Fine on the C2S: does each press now move 0.1 mph? (If the log shows only `src=data` presses, the C2S doesn't report presses and Fine can't work)
  - **Answer (2026-12-13): no.** The correction is accepted (`80 02 01 … ok`), but 1–3.5 s later the C2S sends its own target again (the big-step value) and the belt settles there. It keeps its own target and steps from it, not from what OpenPad set. OpenPad also mistakes that second event for an echo of its own command, because it lies between the old and the new speed, so it doesn't retry (that's fine: it shouldn't fight the treadmill)
- [x] Fine is hidden on the C2S (and in the demo) in both apps: Settings → Remote steps only explains the 0.5 mph step. Other treadmills still get the choice (`fineSupported` in `RemoteWatch.kt` ⇄ `web/js/remote.js`)
- [x] Tell app commands apart from remote presses (compare with the last target OpenPad sent) so the correction never fights the app's own changes (`RemoteWatch.kt` ⇄ `web/js/remote.js`: echoes of recent commands and values on the way to them are OpenPad's own)
- [x] Log remote presses (masked, no personal data) to see how often the correction fires: `remote.press src= from= to=` (km/h) per press, `remote.walk presses=` per saved walk

## Research: device health (see docs/private-channel.md)
- [x] Listen-only logging + device info (Settings → Developer, both apps)
- [x] Recover the supplement protocol from KS Fit's Flutter code (groups 0x71–0x75, frame, checksum, property IDs)
- [x] Correct the C2S GATT table: supplement service is `24e2521c…0a00` (not `eed6d5cc…`, which was another device)
- [x] Run a listen session on the C2S and record what arrives: nothing on `ks.rx` or `ks.vendor.rx` over a 48 min walk (2026-12-06)
- [ ] Listen again while pressing the remote: do presses send anything on the extra services?
- [x] Native app: one **Read error code** (`72 00 01 05 78`) with the belt stopped: no reply until unlocked
- [x] Unlock (`71 00 05 …`) accepted by the C2S; after it, reads answer (error code 0). Reads now unlock automatically (2026-12-07)
- [ ] If error code / run time / current are readable without writes, show them in Settings. Answer so far: **no**. Every read needs the unlock handshake first (a write, though it changes no setting), and run time / current aren't among the properties KS Fit reads (1–13). Your call: show the error code anyway (one unlock + read, belt stopped), or close this

## Auto mode (TODO, see docs/private-channel.md and the ksfit repo's docs/auto-mode.md)
- [x] Recover auto mode from KS Fit: modeStatus = property 10 (bits 5–7 mode, bit 8 autoSupport); set auto = `72 01 03 0A 20 00 A0`
- [x] Read modeStatus on the C2S: `0x0000` (manual, autoSupport = 0) on 2026-12-07
- [ ] Find out where the user sees "Auto" in KS Fit for this pad (screenshot); KS Fit's code shows the switch only when autoSupport = 1
- [ ] If the remote has a mode key: switch to auto with it, then **Check auto mode** again. Does the value change?
- [ ] If autoSupport turns out to be 1 (e.g. after KS Fit's later queries: systemInfo, propertyList): add an Auto / Manual switch (a property *set*, belt stopped)
- [x] Otherwise, an app-side hands-free mode: walk screen → **Plans** (both apps). Three built-in plans (warm-up/steady/cool-down 30 min, intervals 30 min, long walk 60 min) built from your three presets; STOP, − / +, the rail, a preset or a remote press ends the plan; the belt stops at the end. See docs/android.md, Hands-free plans
- [ ] Walk a plan on the C2S: do the speed changes land on time, and does the end STOP feel right?

## Walk goals and backup
- [x] Walk to a goal (both apps): a distance, or today's step goal (Android only); stop the belt or just tell you. See docs/android.md, Walk to a goal
- [x] Backup file with walks and settings, and restore that only adds (Android); CSV exports can be restored too. See docs/android.md, Backup and restore
- [ ] On the C2S: a 0.5 mi goal with **Stop the belt**. Does it stop, and how far past the goal?
- [ ] On the C2S: a goal, then a remote press, and a goal, then STOP. The goal must end and OpenPad must leave the belt alone
- [ ] On the C2S: **Just tell me** with the screen off. Does the notification show and buzz, and does the belt keep going?
- [ ] On the phone: update over the real app and check History is still complete (the database changed to version 2)
- [ ] On the phone: back up, restore the same file (nothing new), then restore in OpenPad Debug (all walks)
- [ ] On the phone, Health Connect on: after a restore, **Send all past walks** must not change the day's step total

## Health Connect (0.3.0)
- [x] Settings: On (out + in) / Send only / Off
- [x] Write each walk: session + steps + distance + calories, keyed by start time; back-fill past walks; delete with history
- [x] On: goal bar uses today's total steps from Health Connect (foreground reads, every 5 min)
- [x] Set OpenPad first in Health Connect's steps priority (2026-12-08; the day total went from 3,125 to 10,641)
- [x] 0.4.0: calories from your Health Connect weight (ACSM walking equation) instead of the treadmill's default; each walk also saves active calories
- [ ] Check on the phone that "Use my weight" grants READ_WEIGHT and WRITE_ACTIVE_CALORIES_BURNED and that OpenHealth's Active cal box picks up walks
- [ ] Move OpenPad first for Distance and calories in Health Connect too

## Not in the MVP (later)
- Hosting over HTTPS for everyday use (GitHub Pages / Cloudflare Pages / Tailscale)
- ~~Offline caching (service worker)~~ (done: `web/sw.js`, network first, cached copy when the server can't be reached)
- ~~Interval programmes~~ (done as hands-free plans); ~~step or distance goals for a single walk~~ (done, see Walk goals and backup)
- Charts
- ~~Native Android wrapper for Health Connect sync and screen-off operation~~ (done as a full native app)
