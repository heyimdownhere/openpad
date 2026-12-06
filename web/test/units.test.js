import { test } from 'node:test';
import assert from 'node:assert/strict';
import { speedIn, fromSpeed, distIn, stepSpeed } from '../js/units.js';
import { clampSpeed } from '../js/parse.js';

const C2S = { min: 1.6, max: 6.4, step: 0.1 }; // what the real C2S reports (1.0–4.0 mph)
const mph1 = (kmh) => Math.round(speedIn(kmh, 'mph') * 10) / 10;

test('conversions', () => {
  assert.equal(mph1(6.4), 4);
  assert.equal(mph1(1.6), 1);
  assert.equal(Math.round(fromSpeed(2.5, 'mph') * 100) / 100, 4.02);
  assert.equal(distIn(1609.344, 'mph'), 1);
  assert.equal(distIn(1500, 'kmh'), 1.5);
});

test('default mph presets land on the right displayed speeds', () => {
  for (const p of [1.5, 2.5, 3.7]) assert.equal(mph1(clampSpeed(fromSpeed(p, 'mph'), C2S)), p);
});

test('mph steps move 0.1 mph at a time and never get stuck', () => {
  let k = clampSpeed(fromSpeed(1.0, 'mph'), C2S);
  const seen = [];
  for (let i = 0; i < 30; i++) { k = stepSpeed(k, +1, 'mph', C2S); seen.push(mph1(k)); }
  assert.equal(seen[0], 1.1);
  assert.equal(seen.at(-1), 4);
  for (let i = 1; i < seen.length; i++) assert.ok(seen[i] >= seen[i - 1]);
  for (let i = 0; i < 30; i++) k = stepSpeed(k, -1, 'mph', C2S);
  assert.equal(mph1(k), 1);
});

test('km/h steps use the device step', () => {
  assert.equal(stepSpeed(3.2, +1, 'kmh', C2S), 3.3);
  assert.equal(stepSpeed(6.4, +1, 'kmh', C2S), 6.4);
});
