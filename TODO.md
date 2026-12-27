# To do

## Try on the treadmill

- [ ] The basics once through: connect, start, presets, rail, lock-screen STOP, remote stop, walking out of range, reconnect
- [ ] Walk a plan. Do the speed changes land on time, and does the STOP at the end feel right?
- [ ] A 0.5 mi goal with **Stop the belt**. Does it stop, and how far past the goal?
- [ ] A goal, then a remote press; a goal, then STOP. The goal must end and OpenPad must leave the belt alone
- [ ] A goal with **Just tell me** and the screen off. Does the notification show and buzz while the belt keeps going?
- [ ] Listen (Settings → Developer) with the belt stopped for 30 s, and again while pressing the remote. Does anything arrive on the extra services?

## Try on the phone

- [ ] Update over the real app and check History is complete (the database moved to version 2)
- [ ] Back up, restore the same file (nothing new), then restore it in OpenPad Debug (all walks)
- [ ] With Health Connect on: after a restore, **Send all past walks** must not change the day's step total
- [ ] "Use my weight" grants READ_WEIGHT and WRITE_ACTIVE_CALORIES_BURNED, and OpenHealth's Active cal box picks up walks
- [ ] Put OpenPad first for distance and calories in Health Connect too (steps are done)

## Decide

- [ ] Show the treadmill's error code in Settings? Every read needs the unlock handshake first, which is a write, though it changes no setting. Run time and motor current aren't among the properties KS Fit reads. Show it anyway, or close this

## Auto mode

The C2S says it has none ([docs/private-channel.md](docs/private-channel.md)). What's left to check:

- [ ] Where does KS Fit show "Auto" for this pad (screenshot)? Its code shows the switch only when the treadmill reports support
- [ ] If the remote has a mode key: switch to auto with it, then **Check auto mode** again. Does the value change?
- [ ] If support ever reads 1 (say, after KS Fit's later queries, `systemInfo` and `propertyList`), add an Auto / Manual switch: a property write, belt stopped

## Later, maybe

- Host the web app over HTTPS
- Charts
- A home-screen widget for STOP
- Volume keys as − / + while the app is open
