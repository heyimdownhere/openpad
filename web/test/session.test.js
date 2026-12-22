import { test } from 'node:test';
import assert from 'node:assert/strict';
import { SessionTracker } from '../js/session.js';
import { toCSV, totals } from '../js/store.js';

function clock() { const c = { t: 0, now: () => c.t }; return c; }

test('session starts on movement and ends after the grace period', () => {
  const c = clock(); const ended = [];
  const s = new SessionTracker({ now: c.now, grace: 60_000, onEnd: (x) => ended.push(x) });
  assert.equal(s.update({ speed: 0, distance: 0 }), null, 'no session while stopped');
  for (let i = 0; i <= 120; i++) { c.t = i * 1000; s.update({ speed: 3.6, distance: i, energy: Math.floor(i / 20) }); }
  c.t = 121_000; s.update({ speed: 0, distance: 120 });
  c.t = 150_000; assert.equal(s.tick(), null, 'short pause does not end it');
  c.t = 181_000; const done = s.tick();
  assert.ok(done);
  assert.equal(ended.length, 1);
  assert.equal(done.seconds, 121);
  assert.equal(done.distance, 120);
  assert.equal(done.energy, 6);
  assert.equal(done.maxSpeed, 3.6);
  assert.equal(s.current, null);
});

test('counter resets mid-walk are accumulated, not lost', () => {
  const c = clock();
  const s = new SessionTracker({ now: c.now });
  const seq = [0, 50, 100, 0, 30]; // treadmill distance resets to 0 after 100
  seq.forEach((d, i) => { c.t = i * 10_000; s.update({ speed: 3, distance: d }); });
  assert.equal(s.summary().distance, 130);
});

test('distance is integrated from speed when the device sends none', () => {
  const c = clock();
  const s = new SessionTracker({ now: c.now });
  for (let i = 0; i <= 100; i++) { c.t = i * 1000; s.update({ speed: 3.6 }); } // 1 m/s
  assert.equal(s.summary().distance, 100);
  assert.equal(s.summary().energy, null);
});

test('very short sessions are discarded', () => {
  const c = clock(); const ended = [];
  const s = new SessionTracker({ now: c.now, grace: 1000, onEnd: (x) => ended.push(x) });
  c.t = 0; s.update({ speed: 2 });
  c.t = 5000; s.update({ speed: 0 });
  c.t = 7000; assert.equal(s.tick(), null);
  assert.equal(ended.length, 0);
});

test('CSV export and totals', () => {
  const day = new Date(2026, 11, 5, 8, 30).getTime();
  const rows = [
    { start: day, seconds: 1800, distance: 2500, energy: 120, avgSpeed: 5, maxSpeed: 5.5 },
    { start: day - 86_400_000, seconds: 600, distance: 800, energy: null, avgSpeed: 4.8, maxSpeed: 5 },
  ];
  assert.equal(toCSV(rows),
    'start,duration_s,distance_m,distance_mi,steps,kcal,avg_kmh,max_kmh,avg_mph\n' +
    '2026-12-04 08:30,600,800,0.50,,,4.8,5,2.98\n' +
    '2026-12-05 08:30,1800,2500,1.55,,120,5,5.5,3.11\n');
  assert.deepEqual(totals(rows, day - 1000), { seconds: 1800, distance: 2500, energy: 120, steps: 0, count: 1 });
});

test('held walk does not save on its own and carries on when the belt restarts', () => {
  const c = clock(); const ended = [];
  const s = new SessionTracker({ now: c.now, grace: 60_000, onEnd: (x) => ended.push(x) });
  for (let i = 0; i <= 60; i++) { c.t = i * 1000; s.update({ speed: 3.6, distance: i }); }
  assert.equal(s.hold(), false, "can't hold while walking");
  c.t = 61_000; s.update({ speed: 0, distance: 60 });
  assert.equal(s.msUntilSave(), 59_000);
  assert.ok(s.hold()); assert.ok(s.held); assert.equal(s.msUntilSave(), null);
  c.t = 3 * 3600_000; assert.equal(s.tick(), null); s.update({ speed: 0, distance: 0 });
  assert.equal(ended.length, 0);
  for (let i = 1; i <= 30; i++) { c.t = 3 * 3600_000 + i * 1000; s.update({ speed: 3.6, distance: i }); }
  assert.equal(s.held, false, 'walking clears the hold');
  c.t += 1000; s.update({ speed: 0, distance: 30 });
  c.t += 60_000; const done = s.tick();
  assert.equal(ended.length, 1); assert.equal(done.seconds, 91); assert.equal(done.distance, 90);
});

test('walk closed mid-walk comes back paused and saves after the grace', () => {
  const c = clock(); const ended = [];
  const a = new SessionTracker({ now: c.now, grace: 60_000 });
  for (let i = 0; i <= 40; i++) { c.t = i * 1000; a.update({ speed: 3.6, distance: i }); }
  const snap = a.snapshot(); // the page closes here with the belt moving
  const b = new SessionTracker({ now: c.now, grace: 60_000, onEnd: (x) => ended.push(x) });
  c.t = 50_000; assert.ok(b.restore(snap));
  assert.equal(b.held, false); assert.equal(b.msUntilSave(), 50_000);
  assert.deepEqual(b.summary(), a.summary(), "the dead time isn't counted");
  c.t = 99_000; assert.equal(b.tick(), null);
  c.t = 100_000; assert.equal(b.tick().seconds, 40); assert.equal(ended.length, 1);
});

test('walk closed mid-walk carries on if the belt is still moving', () => {
  const c = clock();
  const a = new SessionTracker({ now: c.now, grace: 60_000 });
  for (let i = 0; i <= 40; i++) { c.t = i * 1000; a.update({ speed: 3.6, distance: i }); }
  const b = new SessionTracker({ now: c.now, grace: 60_000 });
  c.t = 45_000; assert.ok(b.restore(a.snapshot()));
  c.t = 46_000; b.update({ speed: 3.6, distance: 46 });
  c.t = 47_000; const s = b.update({ speed: 3.6, distance: 47 });
  assert.equal(s.seconds, 41); assert.equal(s.distance, 47);
});

test('held walk survives a snapshot and restore', () => {
  const c = clock();
  const a = new SessionTracker({ now: c.now });
  for (let i = 0; i <= 40; i++) { c.t = i * 1000; a.update({ speed: 3.6, distance: i, steps: i * 2 }); }
  c.t = 41_000; a.update({ speed: 0, distance: 40, steps: 80 }); a.hold();
  const b = new SessionTracker({ now: c.now });
  assert.ok(b.restore(a.snapshot()));
  assert.ok(b.held); assert.deepEqual(b.summary(), a.summary());
  b.update({ speed: 0, distance: 0 }); // counter reset after restore still works
  assert.equal(new SessionTracker().restore('junk'), false);
});
