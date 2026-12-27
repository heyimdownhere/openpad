# OpenPad for Android

The everyday app, for Android 13 and up. Beyond what a web page can do, it keeps the connection with
the screen off, puts STOP on the lock screen, reconnects by itself, and has no internet permission.

## First run

1. Close KS Fit; the treadmill accepts one connection at a time.
2. Open OpenPad, tap **Find treadmill**, and allow *Nearby devices* and *Notifications*.
3. Tap **KS-AP-C2S**. From then on OpenPad reconnects when you open it, and START is one tap away.

**Try the demo** on the Connect screen runs the whole app against a simulated C2S: 1.0–4.0 mph, a belt
that ramps about 0.3 mph per second, stop refused and pause accepted, through the same command code as
the real one. Demo walks aren't saved. **Exit** in the header leaves it.

## Walking

The walk screen has today's step goal, your stats, a speed rail with − and +, three presets (1.5, 2.5
and 3.7 mph to start with) and START/STOP. Hold a preset to change it. ✎, or a long press on the stats,
changes which stats show and in what order.

When the belt stops mid-walk, the walk saves itself after a minute. **Pause** keeps it open so you can
carry on later, and **Finish** saves it now. Walks shorter than 30 seconds aren't kept. The walk in
progress is written to the phone every few seconds, so a crash or an update doesn't lose it.

### STOP

[How STOP works](how-it-works.md#safety) is the same everywhere. You can reach it from:

- the walk screen. If OpenPad was open when the phone locked mid-walk, this screen shows over the lock
  screen, STOP included. History and Settings still need the unlock, and it goes away once the walk is
  paused or saved.
- the notification (− · STOP · +), without unlocking. It makes no sound, but it isn't a "silent" one,
  because Samsung hides those on the lock screen (seen 2026-12-22). On Android 16 and up it asks to be a
  Live Update while the belt runs, which puts it at the top; the phone decides.
- the **Stop belt** Quick Settings tile, from any app or the lock screen, unless your phone blocks Quick
  Settings while locked. Add it in Settings → Lock screen STOP. With the belt stopped a tap opens
  OpenPad; it never starts the belt.

If the connection drops while the belt moves, or STOP is refused, you get a full-screen alarm, an alert
notification and a buzz.

### Hands-free plans

The C2S has no auto mode, so OpenPad changes the speed itself. **Plans**, in the header while connected:

- **Warm-up, steady, cool-down** (30 min): 5 easy, 20 steady, 5 easy
- **Intervals** (30 min): 5 easy, then 5 times 3 steady and 1 brisk, then 5 easy
- **Long walk** (60 min): 5 easy, 50 steady, 5 easy

Easy, steady and brisk are your three presets; change one and the plan uses it from its next part.
Picking a plan starts the belt if it's stopped. A card shows the part, its time left and what's next,
and each new part buzzes. At the end the belt stops and the walk saves as usual.

You can take back control at any time: STOP, − / +, the rail, a preset, **End** or a press on the remote
ends the plan. The belt keeps its speed, except after STOP. A lost connection or a belt that stops some
other way ends it too, and so does restarting the app.

### Walk to a goal

**Plans** → **Distance or steps**. Pick a distance (in half miles or half kilometres) or today's step
goal, whether to **Stop the belt** there or **Just tell me**, then **Start belt**. Your last choice is
remembered.

- A distance counts the whole walk, including what you walked before setting it.
- Today's steps are the same total as the goal bar, so with Health Connect on, steps from your phone and
  watch count too. If the total drops (at midnight, say), the steps that were missing when you set the
  goal decide, so the goal is still reached.
- A stopped belt starts at the preset you pick. A moving one keeps its speed; a goal never changes it.
- At the goal you get a buzz, a message and a notification. With **Stop the belt**, you end slightly past
  it, because the belt takes about 10 s to slow down.
- Whatever ends a plan ends a goal, and from then on OpenPad leaves the belt alone. If the connection
  drops, a notification warns that the belt won't stop at your goal. Set the goal again to carry on; the
  distance so far still counts.

Only one plan or goal runs at a time.

### Remote steps

The remote changes speed by 0.5 mph per press, fixed in the treadmill's firmware. On treadmills that
allow it, Settings → Remote steps → **Fine** makes that 0.1 mph while OpenPad is connected. The C2S puts
its own step back, so the choice is hidden there.
[Details](how-it-works.md#the-remote-and-why-there-are-no-finer-steps).

## History, backup and restore

History has your walks, totals for today and this week, and CSV export. Settings → **Backup** saves one
text file where you choose, and **Restore** (also on an empty History screen) reads it back on this
phone or another.

- The file has every saved walk, plus units, theme, presets, step goal and walk screen layout. It leaves
  out the treadmill's Bluetooth address and name, your weight, the Health Connect choice, the log, and a
  walk still in progress.
- The whole file is checked before anything is written. One that's damaged, cut short or from a newer
  version is refused, with the reason.
- Restoring only adds, all or nothing. Walks you already have are never changed, removed or doubled. Your
  settings are replaced only if you tick the box, which is ticked for you when History is empty.
- CSV exports can be restored too. They hold start times only to the minute and no time zone, so walks
  are matched by time, distance, steps and start, allowing for another time zone.

The format is described in `data/Backup.kt`. The database is at version 2 since backups came in, and an
older OpenPad can't open it.

## Health Connect

Settings → **Health Connect**, off by default. It stays on the phone, but your other health apps can
read what's in it.

- **On** saves each walk to Health Connect, and fills the goal bar with today's steps from all your apps
  and devices plus the walk in progress.
- **Send only** saves walks; the goal bar counts treadmill steps only.

A walk becomes an exercise session with steps, distance and calories. Records are keyed by the walk's
start (`openpad-<start>-<kind>`), so sending one again updates it. Turning sync on sends your past walks
once, and **Send all past walks** does it again. Deleting a walk in History deletes it there too.

If you allow OpenPad to read your weight, calories are worked out from it (the ACSM walking equation)
instead of the treadmill's assumed average, and each walk also saves its active calories.

Health Connect counts overlapping steps once, by its own priority list, so put OpenPad first there.

A restore sends nothing by itself. Walks from a backup keep their exact start, so **Send all past walks**
updates them instead of adding copies. Walks from a CSV are never sent: without the exact start they'd
count twice.

Android only allows reading while OpenPad is on screen: when you open it, then every 5 minutes. The log
records that a sync happened, never the numbers.

## Privacy and permissions

- There's no `INTERNET` permission, so Android itself blocks any network use.
- Nothing goes into Google's backup or a device transfer (`allowBackup=false`, and the extraction rules
  exclude everything). The APK leaves out Google's dependency block.
- The log has no Bluetooth addresses, emails or long numbers, and its times are seconds since the app
  started.
- Files leave the app only when you save or copy them.

| Permission | Why |
|---|---|
| Nearby devices | find and talk to the treadmill; marked `neverForLocation`, so no location permission |
| Notifications, promoted notifications | speed and controls while walking, goals, safety alerts |
| Foreground service (connected device) | stay connected with the screen off |
| Vibrate | alarms, goals and new plan parts |
| Health Connect | only what you turn on: write walks, read steps and weight |

## Build and install

You need a JDK (21, in `~/tools/jdk`) and the Android SDK (`~/Android/Sdk`); set `JAVA_HOME` and
`ANDROID_HOME` if yours are elsewhere. Turn on USB or wireless debugging on the phone and connect it with
`adb pair` / `adb connect`.

```bash
cd android
./install.sh          # release build, install, launch
./install.sh debug    # "OpenPad Debug", next to the real app
./install.sh test     # unit tests only
```

The debug build (`app.openpad.debug`) has its own data, so testing never touches your walk history. Only
one of the two can be connected to the treadmill at a time.

`install.sh` also installs the baseline profile (`app/src/main/baseline-prof.txt`), so Android compiles
OpenPad ahead of time and even the first launch is quick. An APK installed on its own gets the same
profile a little later.

### Signing keys

Both builds are signed with OpenPad's own keys, and stop with an error if the one they need is missing.
The release key is `~/.android-keys/openpad-release.jks`, with its passwords in
`~/.android-keys/openpad-release.properties`. Copy that file to `android/keystore.properties`, which is
gitignored; the debug key goes in the same file as `debug.*` entries.

**Back up both files.** The phone only installs updates signed with the same key. An encrypted copy is in
the private `tower-configs` repo under `android-keys/`, with the passphrase in the password manager.

Builds up to 0.2.2 used the shared Android debug key. To install over those and keep the history,
release APKs are re-signed with key rotation (the proof is in `android/signing/`). Do this for every
release APK before uploading it:

```bash
cd android && ./gradlew assembleRelease && ./sign-rotated.sh OpenPad-x.y.z.apk
```

## The code

Everything is in `android/app/src/main/java/app/openpad/`. It uses Kotlin, Compose, AndroidX and
kotlinx-coroutines, with the platform's own SQLite and SharedPreferences for storage. A release APK is
under 3 MB.

```
ftms/        the protocol, units and 0.1 steps (parse.js, units.js)
ble/         Treadmill: connect, subscribe, reconnect    ControlPoint: commands and STOP
             GattQueue: one Bluetooth operation at a time (Android's rule)
             RemoteWatch: presses on the remote          Scanner: finds treadmills
session/     walks, plans, goals, calories, totals, CSV (session.js, plan.js, goal.js, store.js)
data/        SQLite history and settings, the backup file
health/      Health Connect
log/         the troubleshooting log (log.js)
service/     the walk notification, and the Quick Settings tile
ui/          the screens
Controller   app state and actions (app.js)
MainActivity permissions, navigation, file dialogs, the alarm
```

The names in brackets are the web app's versions. A change to one belongs in the other, and the unit
tests are mirrored too.
