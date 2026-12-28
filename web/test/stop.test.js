import { test } from 'node:test';
import assert from 'node:assert/strict';
import { Treadmill } from '../js/ftms.js';
import { toHex } from '../js/parse.js';

// Fake control point: answers each write with an indication, per a rule table.
function fakeTreadmill(rules) {
  const sent = [];
  const tm = new Treadmill({ add() {} });
  tm.chars.cp = {
    async writeValueWithResponse(bytes) {
      const hex = toHex(bytes);
      sent.push(hex);
      const result = rules[hex] ?? 0x01;
      if (result === 'silent') return;
      queueMicrotask(() => tm.onResponse(Uint8Array.of(0x80, bytes[0], result)));
    },
  };
  return { tm, sent };
}

test('C2S case (verified on device): pause is sent first and is a single command', async () => {
  const { tm, sent } = fakeTreadmill({ '08 01': 0x05 });
  assert.equal(await tm.stop(), 'pause');
  assert.deepEqual(sent, ['08 02']);
});

test('firmware that refuses pause falls back to stop', async () => {
  const { tm, sent } = fakeTreadmill({ '08 02': 0x02 });
  assert.equal(await tm.stop(), 'stop');
  assert.deepEqual(sent, ['08 02', '08 01']);
});

test('control + stop is enough when control had been lost', async () => {
  let controlled = false;
  const { tm, sent } = fakeTreadmill({});
  const write = tm.chars.cp.writeValueWithResponse;
  tm.chars.cp.writeValueWithResponse = async (b) => {
    if (b[0] === 0x00) controlled = true;
    if (b[0] === 0x08 && b[1] !== 0x01 || (b[0] === 0x08 && !controlled)) {
      sent.push(toHex(b));
      queueMicrotask(() => tm.onResponse(Uint8Array.of(0x80, 0x08, 0x05)));
      return;
    }
    return write(b);
  };
  assert.equal(await tm.stop(), 'control+stop');
});

test('all refused → rejects so the app can raise the alarm', async () => {
  const { tm, sent } = fakeTreadmill({ '08 01': 0x05, '08 02': 0x05, '08': 0x02 });
  await assert.rejects(tm.stop(), { message: 'not supported' });
  assert.deepEqual(sent, ['08 02', '08 01', '00', '08 02', '00', '08 01', '08']);
});

test('stop cancels queued speed changes', async () => {
  const { tm, sent } = fakeTreadmill({ '02 fa 00': 'silent' }); // speed command hangs
  const speed = tm.setSpeed(2.5).catch((e) => e.message);
  const queued = tm.setSpeed(3.0).catch((e) => e.message);
  await new Promise((r) => setTimeout(r, 5));
  assert.equal(await tm.stop(), 'pause');
  assert.equal(await speed, 'superseded');
  assert.equal(await queued, 'cancelled by stop');
  assert.ok(!sent.includes('02 2c 01'), 'queued 3.0 km/h never sent');
});
