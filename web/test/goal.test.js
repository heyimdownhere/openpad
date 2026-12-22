// Goals for one walk. Mirrors android GoalTest.kt.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { GoalRunner, goalDistance } from '../js/goal.js';

const mile = { kind: 'distance', amount: 1609, stop: true };
const steps = { kind: 'steps', amount: 8000, stop: true };
const walk = (w = {}) => ({ distance: 0, steps: null, seconds: 0, stepsToday: 0, ...w });

test('distance counts the whole walk and is reached once', () => {
  const r = new GoalRunner();
  assert.equal(r.tick(walk()), null);
  assert.ok(r.start(mile, walk({ distance: 609 })));
  assert.equal(r.position(walk({ distance: 609 })).left, 1000);
  assert.equal(r.tick(walk({ distance: 1608 })), null);
  assert.equal(r.tick(walk({ distance: 1611 })), 'reached');
  assert.ok(!r.active);
  assert.equal(r.tick(walk({ distance: 1700 })), null);
});

test("a goal that is already reached doesn't start", () => {
  const r = new GoalRunner();
  assert.equal(r.start(mile, walk({ distance: 1609 })), false);
  assert.ok(!r.active);
  assert.equal(r.start(steps, walk({ stepsToday: 9000 })), false);
  assert.equal(r.position(walk()), null);
});

test("step goal counts today's steps", () => {
  const r = new GoalRunner();
  assert.ok(r.start(steps, walk({ stepsToday: 6000 })));
  assert.deepEqual(r.position(walk({ steps: 1000, seconds: 600, stepsToday: 7000 })), { left: 1000, progress: 0.875 });
  assert.equal(r.tick(walk({ steps: 1500, seconds: 900, stepsToday: 8100 })), 'reached');
});

test("step goal still ends when today's total drops at midnight", () => {
  const r = new GoalRunner();
  r.start(steps, walk({ steps: 400, seconds: 300, stepsToday: 7900 }));
  assert.equal(r.position(walk({ steps: 450, seconds: 330, stepsToday: 450 })).left, 50);
  assert.equal(r.tick(walk({ steps: 500, seconds: 360, stepsToday: 500 })), 'reached');
});

test('step goal ends when the treadmill sends no steps', () => {
  const r = new GoalRunner();
  r.start(steps, walk({ seconds: 10, stepsToday: 100 }));
  assert.equal(r.tick(walk({ seconds: 39, stepsToday: 100 })), null);
  assert.equal(r.tick(walk({ seconds: 40, stepsToday: 100 })), 'noSteps');
  assert.ok(!r.active);
});

test('ending stops the goal', () => {
  const r = new GoalRunner();
  r.start(mile, walk());
  assert.equal(r.end(), mile);
  assert.equal(r.end(), null);
  assert.equal(r.tick(walk({ distance: 5000 })), null);
});

test('distances are picked in halves of the shown unit', () => {
  assert.equal(goalDistance(1609, 0, 'mph'), 1609);
  assert.equal(goalDistance(1609, +1, 'mph'), 2414);
  assert.equal(goalDistance(805, -1, 'mph'), 805);
  assert.equal(goalDistance(1609, 0, 'kmh'), 1500);
  assert.equal(goalDistance(20000, +1, 'kmh'), 20000);
  let m = 805;
  for (let i = 0; i < 39; i++) m = goalDistance(m, +1, 'mph');
  assert.equal(m, 32187);
});
