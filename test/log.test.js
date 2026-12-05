import { test } from 'node:test';
import assert from 'node:assert/strict';
import { createLog, scrub } from '../js/log.js';

function memStorage() {
  const m = new Map();
  return { getItem: (k) => m.get(k) ?? null, setItem: (k, v) => m.set(k, v) };
}
const mk = () => { let t = 0; const log = createLog({ storage: memStorage(), now: () => (t += 1000) }); return log; };

test('scrub masks Bluetooth addresses, emails and long numbers', () => {
  assert.equal(scrub('dev 58:18:62:3b:14:fd ok'), 'dev XX:XX:XX:XX:14:FD ok');
  assert.equal(scrub('mail me a.b@example.com'), 'mail me [redacted]');
  assert.equal(scrub('call 3125550123'), 'call [redacted]');
  assert.equal(scrub('x'.repeat(500)).length, 120);
});

test('protocol hex bytes survive scrubbing', () => {
  assert.equal(scrub('84 04 2c 01 5a 00 00'), '84 04 2c 01 5a 00 00');
});

test('log keeps only numbers, booleans and scrubbed short strings', () => {
  const log = mk();
  log.add('ble.state', { state: 'connected', n: 1.23456, ok: true, obj: { name: 'Sam' }, list: ['a'], 'bad key': 'x' });
  const [e] = log.entries();
  assert.equal(e.e, 'ble.state');
  assert.equal(e.state, 'connected');
  assert.equal(e.n, 1.235);
  assert.equal(e.ok, true);
  assert.ok(!('obj' in e) && !('list' in e) && !('bad key' in e));
});

test('event names must be simple identifiers', () => {
  const log = mk();
  log.add('user typed: hello@example.com');
  assert.equal(log.entries()[0].e, 'invalid.event');
});

test('timestamps are relative seconds, not dates', () => {
  const log = mk();
  log.add('a.b');
  const { t } = log.entries()[0];
  assert.ok(t < 1000, 'relative time');
  assert.match(log.text(), /^\+\d+\.\ds a\.b$/);
});

test('ring buffer is capped at 500 entries', () => {
  const log = mk();
  for (let i = 0; i < 520; i++) log.add('x.y', { i });
  const all = log.entries();
  assert.equal(all.length, 500);
  assert.equal(all[0].i, 20);
});
