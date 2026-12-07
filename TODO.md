# OpenPad MVP TODO

The MVP is done when I can walk a full session on the C2S using only
OpenPad, see live stats, and find the session in my history afterwards. KS Fit
should not be needed at any point.

Protocol details: [docs/how-it-works.md](docs/how-it-works.md).

## Principles (every item below is judged against these)

1. **Easy to use / good UI/UX.** One screen to walk. Connect → Start in at most two taps. It must be usable one-handed while walking, and nothing needs explaining.
2. **Small and quick.** No frameworks, no dependencies, no build step. Keep the app as small as practical; size is a goal, not a hard limit. First paint **< 1 s** on the phone, and controls respond instantly.
3. **Privacy.** Nothing leaves the phone. No accounts, analytics, CDNs, fonts or network calls of any kind. Local troubleshooting logs record **device and protocol events only, never personal details**.

## 0. Verify on the device (before writing BLE code)
- [ ] Force-stop KS Fit and confirm the C2S shows up in nRF Connect as `KS-AP-C2S`
- [ ] Read Supported Speed Range (`0x2AD4`) and note the min, max and step
- [ ] Subscribe to Treadmill Data (`0x2ACD`) and capture sample packets: stopped, walking, speed change
- [ ] Control Point (`0x2AD9`): confirm Request Control `00`, Start `07`, Set Speed `02 xx xx` and Stop `08 01` all return `80 xx 01`
- [ ] Confirm Fitness Machine Status (`0x2ADA`) events fire when using the physical remote
- [ ] If Start/Speed is rejected: capture KS Fit traffic with the HCI snoop log and record the minimal private-channel commands needed
- [ ] Save the captured packets as test fixtures in `test/fixtures/`

## 1. Connection
- [ ] "Connect" button opens the browser device picker (filter: FTMS `0x1826` / name prefix `KS-`)
- [ ] Connect to GATT, discover FTMS, subscribe to `0x2ACD`, `0x2ADA` and `0x2AD9`
- [ ] Send Request Control on connect, and re-send it on status `0xFF` (control lost)
- [ ] Show connection state: disconnected / connecting / connected
- [ ] Auto-reconnect with backoff after an unexpected disconnect
- [ ] Remember the last device so later connects need fewer taps

## 2. Controls
- [ ] **STOP**: largest button on screen, always enabled while connected, always sends `08 01`
- [ ] Start, beginning at the minimum speed
- [ ] Speed − / + using the device's step size, clamped to its reported range
- [ ] Wait for each command's response, then show success or the error reason (not supported / invalid / not permitted)
- [ ] Keep the UI in sync with the physical remote via `0x2ADA` events
- [ ] Vertical speed slider on the right edge (thumb side), with + / − at its ends
- [ ] 3 preset speed buttons (default 1.5 / 2.5 / 3.7): tap = start or switch to that speed, long-press = edit; saved on the phone only

## 3. Live stats
- [ ] Parse Treadmill Data using every flag field (`web/js/parse.js`, no BLE dependencies)
- [ ] Show current speed, distance, elapsed time and calories
- [ ] Show steps, if the C2S reports them anywhere
- [ ] Hide fields the device doesn't send instead of showing 0

## 4. Session history
- [ ] Start a session when the belt starts moving, end it when it stops (ignore short pauses)
- [ ] Save each session to IndexedDB: start time, duration, distance, calories, average and max speed
- [ ] History screen: list of sessions plus today's and this week's totals
- [ ] Export all sessions as CSV
- [ ] Delete a session

## 5. Safety
- [ ] Full-screen "DISCONNECTED: use the remote" banner whenever the link drops while the belt was moving
- [ ] Never send a speed above the device's reported maximum
- [ ] Send no commands on connect except Request Control
- [ ] Keep the screen awake during a session (Wake Lock API)

## 6. Troubleshooting log (local only)
- [ ] Ring buffer of the last ~500 entries, kept in IndexedDB on the phone and cleared on demand
- [ ] **Logs:** connection state changes, GATT errors, raw protocol bytes (control-point commands/responses, status events, treadmill data packets), app version, browser version
- [ ] **Never logs:** names, emails, location, Bluetooth addresses (shown masked: `XX:XX:XX:XX:14:FD`), session history, or anything typed by the user
- [ ] Timestamps relative to app start (`+12.4s`), not wall-clock dates
- [ ] "Copy log" / "Download log" button in a tucked-away settings screen. Sharing is always a manual action by me
- [ ] Unit test: the log writer rejects or masks anything that looks like an address, email or free text

## 7. App shell / install
- [ ] Single `index.html` + `js/` modules, no build step, no third-party code
- [ ] Content-Security-Policy `connect-src 'none'` plus self-only scripts and styles, so the app *cannot* make network requests
- [ ] No user profile: calories come from the treadmill, so there's no weight, age or height to store
- [ ] Phone-first layout with large touch targets, readable while walking
- [ ] Main screen: big live speed, START/STOP, − / +, distance/time/calories. History and settings one tap away
- [ ] Themes: OLED black (dark mode) and navy & amber (non-dark mode); Auto follows the system, with a manual override in Settings
- [ ] Haptic tap feedback on controls (Vibration API)
- [ ] `manifest.json` + icon so it can be added to the home screen and opened full screen
- [ ] Dev loop documented: local server + `adb reverse tcp:8000 tcp:8000` → `http://localhost:8000` on the phone
- [ ] Clear message when Web Bluetooth isn't available (wrong browser, or not HTTPS)

## 8. Tests
- [ ] Unit tests for the Treadmill Data, status and control-response parsers, using the captured fixtures
- [ ] Unit tests for command encoding (speed → bytes, clamping)
- [ ] Manual test checklist: connect, start, speed up/down, remote stop, disconnect mid-walk, reconnect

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
- [ ] Health Connect export (opt-in), maybe later

## Next session: first real-treadmill test (2026-12-06)

OpenPad 0.2.1 was installed for this test (0.2.2 now).

- [x] Settings → Developer → turn **Listen** on
- [x] Close KS Fit, open OpenPad → **Find treadmill** → tap **KS-AP-C2S**
- [ ] Belt stopped for 30 s (does anything arrive on the extra services?)
- [x] Walk: tap a preset, try the slider and + / −, change speed at least once
- [ ] Lock the phone and press **STOP** on the notification
- [ ] Belt stopped: Settings → Developer → **Read error code** (send once)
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

- [ ] Confirm what a remote press looks like over Bluetooth: a Fitness Machine Status (`0x2ADA`) "target speed changed" event, a Treadmill Data speed jump, or a `0x73` supplement event
- [ ] Optional "fine remote steps" setting: when the speed jumps by 0.5 mph without OpenPad asking, set it to the previous speed ± 0.1 instead (only works while connected; the belt starts toward the big step before the correction lands)
- [ ] Tell app commands apart from remote presses (compare with the last target OpenPad sent) so the correction never fights the app's own changes
- [ ] Log remote presses (masked, no personal data) to see how often the correction fires

## Research: device health (see docs/private-channel.md)
- [x] Listen-only logging + device info (Settings → Developer, both apps)
- [x] Recover the supplement protocol from KS Fit's Flutter code (groups 0x71–0x75, frame, checksum, property IDs)
- [x] Correct the C2S GATT table: supplement service is `24e2521c…0a00` (not `eed6d5cc…`, which was another device)
- [x] Run a listen session on the C2S and record what arrives: nothing on `ks.rx` or `ks.vendor.rx` over a 48 min walk (2026-12-06)
- [ ] Listen again while pressing the remote: do presses send anything on the extra services?
- [x] Native app: one **Read error code** (`72 00 01 05 78`) with the belt stopped: no reply until unlocked
- [x] Unlock (`71 00 05 …`) accepted by the C2S; after it, reads answer (error code 0). Reads now unlock automatically (2026-12-07)
- [ ] If error code / run time / current are readable without writes, show them in Settings

## Auto mode (TODO, see docs/private-channel.md and the ksfit repo's docs/auto-mode.md)
- [x] Recover auto mode from KS Fit: modeStatus = property 10 (bits 5–7 mode, bit 8 autoSupport); set auto = `72 01 03 0A 20 00 A0`
- [x] Read modeStatus on the C2S: `0x0000` (manual, autoSupport = 0) on 2026-12-07
- [ ] Find out where the user sees "Auto" in KS Fit for this pad (screenshot); KS Fit's code shows the switch only when autoSupport = 1
- [ ] If the remote has a mode key: switch to auto with it, then **Check auto mode** again. Does the value change?
- [ ] If autoSupport turns out to be 1 (e.g. after KS Fit's later queries: systemInfo, propertyList): add an Auto / Manual switch (a property *set*, belt stopped)
- [ ] Otherwise, consider an app-side hands-free mode (speed plans run by OpenPad)

## Health Connect (0.3.0)
- [x] Settings: On (out + in) / Send only / Off
- [x] Write each walk: session + steps + distance + calories, keyed by start time; back-fill past walks; delete with history
- [x] On: goal bar uses today's total steps from Health Connect (foreground reads, every 5 min)
- [ ] Check on the phone that Samsung Health shows OpenPad walks, and set OpenPad's priority for steps if the watch also counts treadmill steps

## Not in the MVP (later)
- Hosting over HTTPS for everyday use (GitHub Pages / Cloudflare Pages / Tailscale)
- Offline caching (service worker)
- Interval programmes and step or distance goals
- Charts
- ~~Native Android wrapper for Health Connect sync and screen-off operation~~ (done as a full native app)
