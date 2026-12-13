// Hands-free plans: positions, part changes, the end. Mirrors android PlanTest.kt.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { PLANS, planAt, planSeconds, PlanRunner } from '../js/plan.js';

const p = { id: 't', name: 'Test', about: '', parts: [{ preset: 0, seconds: 60 }, { preset: 2, seconds: 30 }, { preset: 1, seconds: 60 }] };

test('built-in plans start and end easy and have sensible lengths', () => {
  assert.deepEqual(PLANS.map((x) => planSeconds(x) / 60), [30, 30, 60]);
  for (const plan of PLANS) {
    assert.equal(plan.parts[0].preset, 0);
    assert.equal(plan.parts.at(-1).preset, 0);
    assert.ok(plan.parts.every((x) => x.preset >= 0 && x.preset <= 2 && x.seconds > 0));
  }
  assert.equal(new Set(PLANS.map((x) => x.id)).size, PLANS.length);
});

test('position inside the plan', () => {
  const a = planAt(p, 0);
  assert.equal(a.index, 0); assert.equal(a.partLeft, 60); assert.equal(a.totalLeft, 150); assert.deepEqual(a.next, { preset: 2, seconds: 30 });
  const b = planAt(p, 60);
  assert.equal(b.index, 1); assert.equal(b.partLeft, 30); assert.equal(b.totalLeft, 90);
  const c = planAt(p, 149);
  assert.equal(c.index, 2); assert.equal(c.partLeft, 1); assert.equal(c.next, null);
  assert.equal(planAt(p, 150), null);
  assert.equal(planAt(p, -5).index, 0);
});

test('runner reports each new part once, then done', () => {
  const r = new PlanRunner();
  assert.equal(r.tick(0), null);
  assert.equal(r.start(p, 1000).index, 0);
  assert.ok(r.active);
  assert.equal(r.tick(2000), null);
  assert.equal(r.tick(60999), null);
  const next = r.tick(61000).next;
  assert.equal(next.index, 1); assert.equal(next.part.preset, 2);
  assert.equal(r.tick(62000), null);
  assert.equal(r.tick(91000).next.index, 2);
  assert.deepEqual(r.tick(151000), { done: true });
  assert.ok(!r.active);
  assert.equal(r.tick(152000), null);
});

test('a late tick jumps straight to the current part', () => {
  const r = new PlanRunner();
  r.start(p, 0);
  assert.equal(r.tick(100000).next.index, 2);
});

test('ending stops the plan', () => {
  const r = new PlanRunner();
  r.start(p, 0);
  assert.equal(r.end(), p);
  assert.ok(!r.active);
  assert.equal(r.end(), null);
  assert.equal(r.tick(70000), null);
  assert.equal(r.position(70000), null);
});
