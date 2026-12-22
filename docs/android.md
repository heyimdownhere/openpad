# OpenPad for Android (native)

The everyday OpenPad app. It does everything the web app does and adds what a
browser can't: it keeps working with the screen off, puts STOP on the lock
screen, reconnects reliably and doesn't need a computer to load from.

The web app in `web/` stays as a quick testing tool (edit, refresh, done).

## Why native

| | Web app (Chrome) | Native app |
|---|---|---|
| Screen off / phone locked | Bluetooth drops, walk pauses | Keeps running (foreground service) |
| STOP without unlocking | No | Notification: **− · STOP · +** |
| Loads from | This PC over adb, or a host | The phone |
| Reconnect | Per-page permission, re-pick after changes | Remembers the treadmill, reconnects on launch |
| Connection lost mid-walk | In-page banner | Full-screen alarm + high-priority notification + vibration |
| Network access | Blocked by CSP | **No INTERNET permission at all** |
| Size | ~60 KB | ~2.1 MB APK (release, R8) |

## Principles, applied

1. **Easy to use.** Same layout as the chosen mockup (18): big speed, tiles, a
   right-hand speed rail, 3 presets (1.5 / 2.5 / 3.7 mph), giant START/STOP.
   Opening the app reconnects to the last treadmill; START is one tap away.
2. **Small and quick.** Kotlin + Jetpack Compose. The only libraries are
   AndroidX and kotlinx-coroutines (Google/JetBrains, no third parties).
   Storage is the platform's own SQLite and SharedPreferences. Release builds
   are minified with R8.
3. **Private.**
   - No `INTERNET` permission, so the OS blocks every network call.
   - `allowBackup=false` and data-extraction rules exclude everything, so
     nothing goes to Google Drive backup or device transfer.
   - Bluetooth scanning uses `neverForLocation`, so there's no location permission.
   - `dependenciesInfo` is disabled, so there's no Google-readable dependency
     blob in the APK.
   - The troubleshooting log uses the same scrubbing as the web app: no
     addresses, emails or long numbers, and relative timestamps.
   - Files leave the phone only through **Save…** (you pick where), or the
     clipboard.

## Permissions

| Permission | Why |
|---|---|
| Nearby devices (`BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT`) | Find and talk to the treadmill |
| Notifications | Show speed and − / STOP / + while walking; safety alerts |
| Foreground service (connected device) | Stay connected with the screen off |
| Vibrate | Alarm buzz when the connection drops or STOP is refused |

## Architecture

```
android/app/src/main/java/app/openpad/
├── ftms/Ftms.kt          Pure protocol: parse Treadmill Data / status / responses,
│                         encode commands, Supplement read frames (port of parse.js)
├── ftms/Units.kt         mph/km/h conversion and 0.1-step logic (port of units.js)
├── ble/ControlPoint.kt   Command queue + response matching + multi-method STOP
│                         (pure, unit-tested; port of command()/stop() in ftms.js)
├── ble/GattQueue.kt      One GATT operation at a time (Android requirement)
├── ble/Treadmill.kt      Connect, discover, subscribe, auto-reconnect with backoff
├── ble/Scanner.kt        Finds FTMS / "KS-" devices
├── session/              SessionTracker (port of session.js), totals, CSV,
│                         Plan.kt: hands-free plans (port of plan.js),
│                         Goal.kt: a goal for one walk (port of goal.js)
├── data/Store.kt         SQLite history + preferences
├── data/Backup.kt        Backup file: write, check, merge (pure)
├── log/AppLog.kt         Scrubbed ring-buffer log (port of log.js)
├── service/WalkService   Foreground service + notification controls + alerts
├── service/StopTile      Quick Settings STOP tile
├── Controller.kt         App state and actions (port of app.js)
├── MainActivity.kt       Permissions, navigation, alarm overlay, file export
└── ui/                   Compose screens: Walk, Connect, History, Settings
```

The protocol logic is a line-by-line port of the web code that was verified on
the C2S, and the unit tests are ported too (37 JVM tests, including the real C2S
byte captures and the STOP fallback cases).

### STOP, again

Same rules as the web app, enforced in `ControlPoint.stop()`:
pause `08 02` (what the C2S accepts) → stop `08 01` → control + pause →
control + stop → bare `08`. STOP is *urgent*: it cancels the in-flight command
and anything queued, and speed changes are refused for 5 s afterwards. If all
methods fail, you get the full-screen alarm and an alert notification.

The walk notification makes no sound, but isn't a "silent" one: Samsung hides
those on the lock screen (seen 2026-12-22). The notification's STOP runs the same code, and works from the lock screen
without unlocking. On Android 16+ the notification asks to be a Live Update
while the belt runs, which puts it at the top of the lock screen (the phone
decides whether to honour that).

If OpenPad was on screen when the phone locked mid-walk, the walk screen itself
shows over the lock screen when the display wakes, big STOP included. It goes
away when the walk is paused or saved, and History and Settings still need the
unlock.

The **Stop belt** Quick Settings tile (Settings → Lock screen STOP → Add to
Quick Settings) runs the same STOP from any app and from the lock screen, unless
the phone blocks Quick Settings while locked. With the belt stopped, a tap opens
OpenPad instead; it never starts the belt.

## Build and install

Requirements (already set up on this PC): JDK 21 in `~/tools/jdk`, Android SDK
in `~/Android/Sdk`.

```bash
cd android
./install.sh          # release build → install → launch (phone on adb)
./install.sh debug    # debug build
./install.sh test     # unit tests only
```

The phone needs USB debugging or **Wireless debugging** on (Developer options),
connected with `adb pair` / `adb connect`.

Release builds carry a baseline profile (`app/src/main/baseline-prof.txt`: all of
OpenPad's own code), so Android compiles it ahead of time instead of starting
interpreted. `install.sh` installs the APK together with its `.dm` profile file
(`adb install-multiple`), which applies it at install; an APK installed on its own
gets the same profile a little later from the embedded copy.

Release builds are signed with the **OpenPad release key** (since 0.2.3):
`~/.android-keys/openpad-release.jks`, with its passwords in
`~/.android-keys/openpad-release.properties`. Copy that file to
`android/keystore.properties` (gitignored). Without it, release builds stop
with an error instead of falling back to the debug key. An encrypted copy of both is in the private `tower-configs` repo under
`android-keys/` (passphrase in the password manager). Back up both files:
the phone only installs updates signed with the same key. Builds up to 0.2.2
used the shared Android debug key. So release APKs are re-signed with key
rotation (`android/sign-rotated.sh`, proof in `android/signing/`), which lets
them install over those old builds and keep the history. Run it on every
release APK before uploading:

```sh
cd android && ./gradlew assembleRelease && ./sign-rotated.sh OpenPad-x.y.z.apk
```

## First run

1. Open OpenPad → **Find treadmill** → allow *Nearby devices* and
   *Notifications*.
2. Close KS Fit first; the treadmill accepts one connection at a time.
3. Tap **KS-AP-C2S**. Next time, the app reconnects on launch.

## Demo mode

On the Connect screen, **Try the demo** runs the full app against a simulated
C2S, with no treadmill needed. It goes through the real Control Point code, and
the simulator answers like the C2S: 1.0–4.0 mph, the belt ramps about 0.3 mph
per second, stop (`08 01`) is refused and pause (`08 02`) is accepted. STOP,
presets, the rail and the lock-screen notification all behave as they would
for real. Demo walks are never saved to History. Tap **Exit** in the header to leave.

## Not yet (ideas)

- Health Connect export (opt-in; stays on the phone, but shares with other apps).
- Home-screen widget for STOP.
- Volume keys as − / + while the app is open.

## Hands-free plans

The C2S has no auto mode of its own (modeStatus `0x0000`), so OpenPad runs a
few built-in speed plans itself. Walk screen → **Plans** (header, shown while
connected) → pick one:

| Plan | Parts |
|---|---|
| Warm-up, steady, cool-down (30 min) | 5 min easy · 20 min steady · 5 min easy |
| Intervals (30 min) | 5 min easy · 5 × (3 min steady, 1 min brisk) · 5 min easy |
| Long walk (60 min) | 5 min easy · 50 min steady · 5 min easy |

Easy / steady / brisk are your three presets, so plans follow your own speeds
(edit a preset and the plan uses the new speed from its next part). Picking a
plan starts the belt if it's stopped. A card above the presets shows the part,
its speed and time left, what comes next, and **End**. Each new part buzzes
and shows a toast. At the end the belt stops (normal STOP) and the walk saves
as usual.

Control always goes back to you: **STOP** (screen or notification), − / +,
the rail, a preset or a remote press ends the plan at once; the belt keeps
its current speed except for STOP. Losing the link, or the belt stopping any
other way, ends it too. Plans are not remembered across app restarts. Logic:
`session/Plan.kt` ⇄ `web/js/plan.js`, tested in `PlanTest.kt` and
`web/test/plan.test.js`. Log lines: `plan.start id=`, `plan.end id= why=`,
`plan.done`.

## Walk to a goal

Walk screen → **Plans** → **Distance or steps**. Pick a distance (half miles or
half km) or today's step goal, what happens there (**Stop the belt** or **Just
tell me**), then **Start belt**. The last choice is remembered, so the usual
goal is three taps.

- **Distance** counts the whole walk, including what you walked before setting it.
- **Today's steps** uses the same total as the goal bar: with Health Connect on,
  steps from your phone and watch count too. If the total drops (midnight), the
  steps still missing when you set the goal decide, so the walk always ends.
- If the belt is stopped, it starts at the preset you pick. If it's moving, it
  keeps its speed: a goal never changes a speed.
- At the goal: buzz, message and a notification. **Stop the belt** uses the normal
  STOP; the belt takes about 10 s to slow down, so you end slightly past it.
- The things that end a plan end a goal too: **STOP**, − / +, the rail, a preset,
  a remote press, a lost link, the belt stopping. After that OpenPad leaves the
  belt alone. If the link drops, a notification says the belt won't stop at your
  goal. Set it again to carry on: the distance so far still counts.
- One at a time: a plan replaces a goal and the other way round. Goals aren't
  remembered across app restarts.

Logic: `session/Goal.kt` ⇄ `web/js/goal.js`, tested in `GoalTest.kt` and
`web/test/goal.test.js`. The web app has no daily step goal, so it only offers
distance. Log lines: `goal.start kind= stop=`, `goal.end kind= why=`,
`goal.reached`, `goal.nosteps`.

## Backup and restore

Settings → **Backup**. **Back up…** saves one text file where you choose;
**Restore…** (also on an empty History screen) reads it back, on this phone or
another. No permission is needed: Android's file picker hands over that one file.

- **In the file:** every saved walk, units, theme, presets, step goal and walk
  screen layout. **Not in it:** the treadmill's Bluetooth address and name, your
  weight, the Health Connect choice, the log, and a walk still in progress.
- The whole file is checked before anything is written. A damaged, cut-short or
  newer file is refused, and the message says why.
- Before writing, OpenPad says how many walks are new. New ones are added in one
  database transaction (all or none). Walks already in History are never changed,
  doubled or removed. Settings are only replaced if you tick the box (ticked for
  you when History is empty, as on a new phone).
- **CSV exports** can be restored too. A CSV has every number, but start times only
  to the minute and no time zone. Its walks are matched by time, distance, steps and
  start (allowing for another time zone), and marked `approx`.
- **Health Connect:** a restore sends nothing by itself. Walks from a backup keep
  their exact start, which is their Health Connect key (`openpad-<start>-<kind>`), so
  **Send all past walks** (or turning sync on) updates them instead of adding copies.
  Walks from a CSV are never sent: without the exact start they'd count twice.

Format and code: `data/Backup.kt`; the merge is `SessionStore.merge`. The
database is now version 2 (the `approx` column), so an older OpenPad can't open it.

## Remote steps

The physical remote changes speed by 0.5 mph per press (set in the treadmill's
firmware). Settings → **Remote steps → Fine** makes each press a 0.1 mph step
instead, while OpenPad is connected: when the treadmill reports a target it
didn't get from OpenPad, OpenPad sends the previous target ± 0.1. It only works
if the treadmill reports remote presses (FTMS status `0x05`) and lets OpenPad's
speed stand; the log shows `remote.press src=status` when it reports them. The
C2S reports them but puts its own step back, so on the C2S the choice is hidden. Details: [how-it-works.md](how-it-works.md#43-events-fitness-machine-status-0x2ada).

## Debug build for local testing

`./install.sh debug` builds **OpenPad Debug** (`app.openpad.debug`, version
`x.y.z-debug`, debug key). It installs next to the real app with its own data,
so testing never touches your walk history. Only one of the two can be
connected to the treadmill at a time.

## Health Connect (0.3.0)

Settings → **Health Connect** has three choices:

| Choice | Writes walks out | Reads today's steps in |
|---|---|---|
| **On** | yes | yes: the goal bar shows today's total from all apps and devices (Health Connect removes overlaps by its priority list), plus the walk in progress |
| **Send only** | yes | no: the goal bar counts treadmill steps only |
| **Off** (default) | no | no |

- Each saved walk becomes an exercise session (walking, "Treadmill walk") plus
  steps, distance and total calories. Record ids are `openpad-<start>-<kind>`,
  so writing again updates instead of duplicating. **Send all past walks**
  back-fills history, and turning sync on does this once automatically.
- Deleting a walk in History also deletes it from Health Connect.
- Reads happen only while OpenPad is on screen (Android allows foreground reads
  only): on resume, then every 5 minutes.
- The log records only that a sync happened (`hc.write records=4`,
  `hc.read ok=true`, `hc.backfill walks= ok=`), never values. The app still has no internet permission.
- Code: `health/Health.kt`. The permission rationale screen is
  `health/HealthPrivacyActivity.kt`.

