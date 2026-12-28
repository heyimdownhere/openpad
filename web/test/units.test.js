import { test } from 'node:test';
import assert from 'node:assert/strict';
import { toMph, toKmh, toMiles, stepSpeed } from '../js/units.js';
import { clampSpeed } from '../js/parse.js';

const C2S = { min: 1.6, max: 6.4, step: 0.1 }; // what the real C2S reports (1.0–4.0 mph)
const mph1 = (kmh) => Math.round(toMph(kmh) * 10) / 10;

test('conversions', () => {
  assert.equal(mph1(6.4), 4);
  assert.equal(mph1(1.6), 1);
  assert.equal(Math.round(toKmh(2.5) * 100) / 100, 4.02);
  assert.equal(toMiles(1609.344), 1);
});

test('mph values land on the right displayed speeds', () => {
  for (const p of [1.5, 2.5, 3.7]) assert.equal(mph1(clampSpeed(toKmh(p), C2S)), p);
});

test('mph steps move 0.1 mph at a time and never get stuck', () => {
  let k = clampSpeed(toKmh(1.0), C2S);
  const seen = [];
  for (let i = 0; i < 30; i++) { k = stepSpeed(k, +1, C2S); seen.push(mph1(k)); }
  assert.equal(seen[0], 1.1);
  assert.equal(seen.at(-1), 4);
  for (let i = 1; i < seen.length; i++) assert.ok(seen[i] >= seen[i - 1]);
  for (let i = 0; i < 30; i++) k = stepSpeed(k, -1, C2S);
  assert.equal(mph1(k), 1);
});

test('steps stop at the treadmill\'s limits', () => {
  assert.equal(stepSpeed(6.4, +1, C2S), 6.4);
  assert.equal(stepSpeed(1.6, -1, C2S), 1.6);
});
