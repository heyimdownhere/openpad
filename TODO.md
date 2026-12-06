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
- [ ] Parse Treadmill Data using every flag field (`js/parse.js`, no BLE dependencies)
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

## Research: device health (see docs/private-channel.md)
- [x] Listen-only logging of KingSmith's private channel + device info (Settings → Developer)
- [ ] Run a listen session on the C2S and record what arrives
- [x] Recover the private packet format from KS Fit's Flutter code (property IDs, command groups, checksum)
- [ ] Verify a single read of property 5 (errCode) on the device, belt stopped
- [ ] If voltage / current / error codes / total run time are readable without writes, show them in Settings

## Not in the MVP (later)
- Hosting over HTTPS for everyday use (GitHub Pages / Cloudflare Pages / Tailscale)
- Offline caching (service worker)
- Interval programmes and step or distance goals
- Charts
- Native Android wrapper for Health Connect sync and screen-off operation
