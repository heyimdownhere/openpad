import { test } from 'node:test';
import assert from 'node:assert/strict';
import { RemoteWatch, MAX_FIXES, fineSupported } from '../js/remote.js';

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

// ---- fine remote steps (C2S range 1.6–6.4 km/h; 2.0 mph = 3.22, 2.5 mph = 4.02) ----
const c2s = { min: 1.6, max: 6.4, step: 0.1 };
const near = (a, b) => assert.ok(Math.abs(a - b) < 1e-9, `${a} ≉ ${b}`);

test('fine step: a 0.5 mph press up becomes 0.1 mph from the old target', () => {
  const { w, events, later } = setup();
  w.sent(3.22); later(10000);
  near(w.fineStep(w.onTarget(4.02), 'mph', c2s), 3.4);
  assert.equal(events.at(-1), 'remote.fine from=4.02 to=3.4');
});

test('fine step: down, and in km/h', () => {
  const { w, later } = setup();
  w.sent(3.22); later(10000);
  near(w.fineStep(w.onTarget(2.41), 'mph', c2s), 3.1);
  w.reset(); w.sent(3.2); later(10000);
  near(w.fineStep(w.onTarget(2.4), 'kmh', c2s), 3.1);
});

test("fine step: the fix's own echo is not another press", () => {
  const { w, later } = setup();
  w.sent(3.22); later(10000);
  const fix = w.fineStep(w.onTarget(4.02), 'mph', c2s);
  w.sent(fix); later(200);
  assert.equal(w.onTarget(fix), null);
  assert.equal(w.onTarget(4.02), null);
  assert.equal(w.presses, 1);
});

test('fine step: nothing to fix for small steps or an unknown target', () => {
  const { w, later } = setup();
  w.sent(3.2); later(10000);
  assert.equal(w.fineStep(w.onTarget(3.3), 'kmh', c2s), null);
  assert.equal(w.fineStep({ from: null, to: 4.02 }, 'mph', c2s), null);
});

test('fine step: pauses after too many fixes, until the belt stops', () => {
  const { w, events, later } = setup();
  let from = 2.0;
  for (let i = 0; i < MAX_FIXES; i++) {
    assert.notEqual(w.fineStep({ from, to: from + 0.8 }, 'kmh', c2s), null);
    from += 0.1; later(100);
  }
  assert.equal(w.fineStep({ from, to: from + 0.8 }, 'kmh', c2s), null);
  assert.ok(events.at(-1).startsWith('remote.fine.paused'));
  w.reset();
  assert.notEqual(w.fineStep({ from: 2.0, to: 2.8 }, 'kmh', c2s), null);
});

test('fine steps are hidden on the C2S', () => {
  assert.equal(fineSupported('KS-AP-C2S'), false);
  assert.equal(fineSupported('KS-AP-R1'), true);
  assert.equal(fineSupported(undefined), true);
});
