import { test } from 'node:test';
import assert from 'node:assert/strict';
import { parseTreadmillData, parseSpeedRange, parseControlResponse, parseStatus, clampSpeed, cmd, toHex } from '../js/parse.js';

const hex = (s) => s.split(' ').map((b) => parseInt(b, 16));

test('treadmill data: documented example (speed, distance, energy, elapsed)', () => {
  const d = parseTreadmillData(hex('84 04 2c 01 5a 00 00 05 00 ff ff ff 3c 00'));
  assert.deepEqual(d, { speed: 3, distance: 90, energy: 5, elapsed: 60 });
});

test('treadmill data: bit 0 set means no speed field', () => {
  const d = parseTreadmillData(hex('05 00 10 27 00'));
  assert.equal(d.speed, undefined);
  assert.equal(d.distance, 10000);
});

test('treadmill data: speed only', () => {
  assert.deepEqual(parseTreadmillData(hex('00 00 f4 01')), { speed: 5 });
});

test('treadmill data: incline, elevation, pace, HR, MET, remaining, force/power', () => {
  // flags: bits 3,4,5,6,8,9,11,12 = 0x1b78
  const d = parseTreadmillData(hex('78 1b 00 00 ce ff 05 00 0a 00 14 00 0c 0b 48 1e 2c 01 f6 ff 64 00'));
  assert.equal(d.speed, 0);
  assert.equal(d.incline, -5);
  assert.equal(d.ramp, 0.5);
  assert.equal(d.elevationUp, 1);
  assert.equal(d.elevationDown, 2);
  assert.equal(d.pace, 1.2);
  assert.equal(d.avgPace, 1.1);
  assert.equal(d.heartRate, 72);
  assert.equal(d.met, 3);
  assert.equal(d.remaining, 300);
  assert.equal(d.force, -10);
  assert.equal(d.power, 100);
});

test('treadmill data: truncated packet keeps complete fields only', () => {
  assert.deepEqual(parseTreadmillData(hex('04 00 2c 01 5a 00')), { speed: 3 });
  assert.deepEqual(parseTreadmillData([0x00]), {});
});

test('speed range', () => {
  assert.deepEqual(parseSpeedRange(hex('32 00 58 02 0a 00')), { min: 0.5, max: 6, step: 0.1 });
  assert.equal(parseSpeedRange([1, 2]), null);
});

test('control point responses', () => {
  assert.deepEqual(parseControlResponse(hex('80 07 01')), { opcode: 7, result: 1, ok: true, text: 'ok' });
  assert.equal(parseControlResponse(hex('80 02 05')).text, 'not permitted');
  assert.equal(parseControlResponse(hex('02 00 01')), null);
});

test('machine status events', () => {
  assert.deepEqual(parseStatus(hex('02 01')), { type: 'stopped' });
  assert.deepEqual(parseStatus(hex('02 02')), { type: 'paused' });
  assert.deepEqual(parseStatus(hex('04')), { type: 'started' });
  assert.deepEqual(parseStatus(hex('05 2c 01')), { type: 'targetSpeed', speed: 3 });
  assert.deepEqual(parseStatus(hex('ff')), { type: 'controlLost' });
  assert.equal(parseStatus(hex('42')).type, 'unknown');
});

test('commands encode correctly', () => {
  assert.equal(toHex(cmd.requestControl()), '00');
  assert.equal(toHex(cmd.start()), '07');
  assert.equal(toHex(cmd.stop()), '08 01');
  assert.equal(toHex(cmd.setSpeed(3)), '02 2c 01');
});

test('speed is clamped to the device range and step', () => {
  const r = { min: 0.5, max: 6, step: 0.1 };
  assert.equal(clampSpeed(9, r), 6);
  assert.equal(clampSpeed(0, r), 0.5);
  assert.equal(clampSpeed(2.34, r), 2.3);
  assert.equal(clampSpeed(0.1 + 0.2, { min: 0, max: 6, step: 0.1 }), 0.3);
  assert.equal(toHex(cmd.setSpeed(12, r)), '02 58 02'); // never above max
});

// Real packets captured from the KingSmith WalkingPad C2S (KS-AP-C2S).
test('C2S fixture: speed, distance, energy, elapsed and KingSmith step count (bit 13)', () => {
  assert.deepEqual(parseTreadmillData(hex('84 24 fa 00 7c 06 00 74 00 00 00 00 64 0b 04 0e 00')),
    { speed: 2.5, distance: 1660, energy: 116, energyPerHour: 0, energyPerMin: 0, elapsed: 2916, steps: 3588 });
  const stopped = parseTreadmillData(hex('84 24 00 00 7c 06 00 74 00 00 00 00 67 0b 08 0e 00'));
  assert.equal(stopped.speed, 0);
  assert.equal(stopped.steps, 3592);
});

test('C2S fixture: speed range is 1.0–4.0 mph expressed in km/h', () => {
  assert.deepEqual(parseSpeedRange(hex('a0 00 80 02 0a 00')), { min: 1.6, max: 6.4, step: 0.1 });
});

test('C2S fixture: stop refused, pause accepted', () => {
  assert.equal(parseControlResponse(hex('80 08 05 01')).text, 'not permitted');
  assert.equal(parseControlResponse(hex('80 08 01 02')).ok, true);
  assert.deepEqual(parseStatus(hex('02 02')), { type: 'paused' });
});
