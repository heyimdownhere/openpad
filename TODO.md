# OpenPad MVP TODO

The MVP is done when I can walk a full session on the C2S using only
OpenPad, see live stats, and find the session in my history afterwards. KS Fit
should not be needed at any point.

Protocol details: [docs/how-it-works.md](docs/how-it-works.md).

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

## 6. App shell / install
- [ ] Single `index.html` + `js/` modules, no build step
- [ ] Phone-first layout with large touch targets, readable while walking
- [ ] `manifest.json` + icon so it can be added to the home screen and opened full screen
- [ ] Dev loop documented: local server + `adb reverse tcp:8000 tcp:8000` → `http://localhost:8000` on the phone
- [ ] Clear message when Web Bluetooth isn't available (wrong browser, or not HTTPS)

## 7. Tests
- [ ] Unit tests for the Treadmill Data, status and control-response parsers, using the captured fixtures
- [ ] Unit tests for command encoding (speed → bytes, clamping)
- [ ] Manual test checklist: connect, start, speed up/down, remote stop, disconnect mid-walk, reconnect

## Not in the MVP (later)
- Hosting over HTTPS for everyday use (GitHub Pages / Cloudflare Pages / Tailscale)
- Offline caching (service worker)
- Interval programmes and step or distance goals
- Charts
- Native Android wrapper for Health Connect sync and screen-off operation
