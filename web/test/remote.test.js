import { test } from 'node:test';
import assert from 'node:assert/strict';
import { RemoteWatch } from '../js/remote.js';

// Remote presses vs OpenPad's own speed changes (speeds in km/h; 0.5 mph ≈ 0.8 km/h).
// Same cases as android RemoteWatchTest.kt.
function setup() {
  let clock = 100000;
  const events = [];
  const log = { add: (e, d) => events.push(`${e} ${Object.entries(d).map(([k, v]) => `${k}=${v}`).join(' ')}`) };
  const w = new RemoteWatch(log, () => clock);
  return { w, events, later: (ms) => (clock += ms) };
}

test("echo of OpenPad's own command is not a press", () => {
  const { w, events, later } = setup();
  w.sent(3.22); later(300);
  assert.equal(w.onTarget(3.22), null);
  assert.equal(w.presses, 0);
  assert.deepEqual(events, []);
});

test("target OpenPad didn't send is a remote press", () => {
  const { w, events, later } = setup();
  w.sent(3.22); later(10000);
  assert.deepEqual(w.onTarget(4.02), { from: 3.22, to: 4.02 });
  assert.equal(w.target, 4.02);
  assert.deepEqual(events, ['remote.press src=status from=3.22 to=4.02']);
});

test('press soon after a command is still told apart by its value', () => {
  const { w, later } = setup();
  w.sent(3.22); later(500);
  assert.equal(w.onTarget(3.22), null);
  assert.ok(w.onTarget(4.02));
  assert.equal(w.presses, 1);
});

test("values on the way to the app's target are not presses", () => {
  const { w, later } = setup();
  w.sent(2.0); later(10000);
  w.sent(4.0); later(1000);
  assert.equal(w.onTarget(3.0), null);
  assert.equal(w.target, 4.0);
});

test('the same target reported twice counts once', () => {
  const { w, later } = setup();
  w.sent(3.22); later(10000);
  w.onTarget(4.02);
  assert.equal(w.onTarget(4.02), null);
  assert.equal(w.presses, 1);
});

test('refused command restores the previous target', () => {
  const { w, later } = setup();
  w.sent(3.22); later(10000);
  w.sent(4.0);
  w.failed(4.0);
  assert.equal(w.target, 3.22);
  assert.equal(w.fromApp(4.0), false);
});

test('unknown target: press is logged without a from', () => {
  const { w, events } = setup();
  assert.deepEqual(w.onTarget(3.22), { from: null, to: 3.22 });
  assert.deepEqual(events, ['remote.press src=status from=? to=3.22']);
});

test('zero target is never a press', () => {
  const { w, later } = setup();
  w.sent(3.22); later(10000);
  assert.equal(w.onTarget(0), null);
});

test('data path: belt leaving the target with no command is logged once', () => {
  const { w, events, later } = setup();
  w.sent(3.22); later(10000);
  for (const v of [3.22, 3.22, 3.5, 3.8, 4.02, 4.02]) { w.onSpeed(v); later(1000); }
  assert.deepEqual(events, ['remote.press src=data from=3.22 dir=up']);
  assert.equal(w.target, 4.02);
  assert.equal(w.takeCount(), 1);
  assert.equal(w.presses, 0);
});

test("data path: belt ramping toward the app's target is not a press", () => {
  const { w, events, later } = setup();
  w.sent(2.0); later(10000);
  for (const v of [2.0, 2.0]) { w.onSpeed(v); later(1000); }
  w.sent(4.0);
  for (const v of [2.3, 2.6, 2.9, 3.2, 3.5, 3.8, 4.0, 4.0]) { w.onSpeed(v); later(1000); }
  assert.deepEqual(events, []);
});

test('data path: quiet after start, then adopts the settled speed', () => {
  const { w, events, later } = setup();
  w.started();
  for (const v of [0.5, 1.0, 1.6, 1.6]) { w.onSpeed(v); later(1000); }
  assert.equal(w.target, 1.6);
  assert.deepEqual(events, []);
});

test('belt at zero forgets the target', () => {
  const { w } = setup();
  w.sent(3.22);
  w.onSpeed(0);
  assert.equal(w.target, null);
});

test('status after a data-path change is not counted twice', () => {
  const { w, later } = setup();
  w.sent(3.22); later(10000);
  for (const v of [3.22, 3.22, 3.6]) { w.onSpeed(v); later(1000); }
  w.onTarget(4.02);
  assert.equal(w.presses, 1);
});

test("a late repeat of a press, on the way back to OpenPad's new speed, is not another press", () => {
  const { w, later } = setup();
  w.sent(3.22); later(10000);
  assert.ok(w.onTarget(4.02));
  w.sent(3.4); later(200);
  assert.equal(w.onTarget(3.4), null);
  assert.equal(w.onTarget(4.02), null);
  assert.equal(w.presses, 1);
});
