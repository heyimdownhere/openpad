// FTMS (Bluetooth Fitness Machine Service) encode/decode.
// Pure functions: no Bluetooth or DOM access, so they run under Node tests.
// All multi-byte values are little-endian. See docs/how-it-works.md §4.

export const UUID = {
  service: 0x1826,
  treadmillData: 0x2acd,
  speedRange: 0x2ad4,
  controlPoint: 0x2ad9,
  machineStatus: 0x2ada,
};

export const OP = {
  requestControl: 0x00,
  reset: 0x01,
  setSpeed: 0x02,
  start: 0x07,
  stopPause: 0x08,
  response: 0x80,
};

export const RESULT_TEXT = {
  0x01: 'ok',
  0x02: 'not supported',
  0x03: 'invalid value',
  0x04: 'failed',
  0x05: 'not permitted',
};

const asView = (v) =>
  v instanceof DataView ? v : new DataView(Uint8Array.from(v).buffer);

export const toHex = (v) => {
  const d = asView(v);
  let s = '';
  for (let i = 0; i < d.byteLength; i++) s += (i ? ' ' : '') + d.getUint8(i).toString(16).padStart(2, '0');
  return s;
};

// Field table for Treadmill Data (0x2ACD), in wire order.
// [flag bit, field reader]. Bit 0 is inverted: speed is present when it is 0.
const NA16 = 0xffff, NA8 = 0xff;
const FIELDS = [
  [0, (r, o) => { o.speed = r.u16() / 100; }],
  [1, (r, o) => { o.avgSpeed = r.u16() / 100; }],
  [2, (r, o) => { o.distance = r.u24(); }],
  [3, (r, o) => { o.incline = r.s16() / 10; o.ramp = r.s16() / 10; }],
  [4, (r, o) => { o.elevationUp = r.u16() / 10; o.elevationDown = r.u16() / 10; }],
  [5, (r, o) => { o.pace = r.u8() / 10; }],
  [6, (r, o) => { o.avgPace = r.u8() / 10; }],
  [7, (r, o) => {
    const t = r.u16(), h = r.u16(), m = r.u8();
    if (t !== NA16) o.energy = t;
    if (h !== NA16) o.energyPerHour = h;
    if (m !== NA8) o.energyPerMin = m;
  }],
  [8, (r, o) => { o.heartRate = r.u8(); }],
  [9, (r, o) => { o.met = r.u8() / 10; }],
  [10, (r, o) => { o.elapsed = r.u16(); }],
  [11, (r, o) => { o.remaining = r.u16(); }],
  [12, (r, o) => { o.force = r.s16(); o.power = r.s16(); }],
  // Not in FTMS 1.0: KingSmith (C2S) reports a step count here.
  [13, (r, o) => { o.steps = r.u24(); }],
];
const SIZE = { 0: 2, 1: 2, 2: 3, 3: 4, 4: 4, 5: 1, 6: 1, 7: 5, 8: 1, 9: 1, 10: 2, 11: 2, 12: 4, 13: 3 };

function reader(d, start = 0) {
  let i = start;
  return {
    get left() { return d.byteLength - i; },
    u8: () => d.getUint8(i++),
    u16: () => { const v = d.getUint16(i, true); i += 2; return v; },
    s16: () => { const v = d.getInt16(i, true); i += 2; return v; },
    u24: () => { const v = d.getUint16(i, true) | (d.getUint8(i + 2) << 16); i += 3; return v; },
  };
}

/** Decode a Treadmill Data notification into only the fields it contains. */
export function parseTreadmillData(value) {
  const d = asView(value);
  if (d.byteLength < 2) return {};
  const flags = d.getUint16(0, true);
  const r = reader(d, 2);
  const out = {};
  for (const [bit, read] of FIELDS) {
    const present = bit === 0 ? !(flags & 1) : flags & (1 << bit);
    if (!present) continue;
    if (r.left < SIZE[bit]) break; // truncated packet: keep what we have
    read(r, out);
  }
  return out;
}

/** Supported Speed Range (0x2AD4) → km/h. */
export function parseSpeedRange(value) {
  const d = asView(value);
  if (d.byteLength < 6) return null;
  return {
    min: d.getUint16(0, true) / 100,
    max: d.getUint16(2, true) / 100,
    step: d.getUint16(4, true) / 100 || 0.1,
  };
}

/** Control Point indication: [0x80, request opcode, result]. */
export function parseControlResponse(value) {
  const d = asView(value);
  if (d.byteLength < 3 || d.getUint8(0) !== OP.response) return null;
  const result = d.getUint8(2);
  return { opcode: d.getUint8(1), result, ok: result === 1, text: RESULT_TEXT[result] || `code ${result}` };
}

/** Fitness Machine Status (0x2ADA). */
export function parseStatus(value) {
  const d = asView(value);
  if (d.byteLength < 1) return { type: 'unknown' };
  const op = d.getUint8(0);
  switch (op) {
    case 0x01: return { type: 'reset' };
    case 0x02: return { type: d.byteLength > 1 && d.getUint8(1) === 2 ? 'paused' : 'stopped' };
    case 0x03: return { type: 'stopped', safety: true };
    case 0x04: return { type: 'started' };
    case 0x05: return d.byteLength >= 3 ? { type: 'targetSpeed', speed: d.getUint16(1, true) / 100 } : { type: 'unknown', op };
    case 0xff: return { type: 'controlLost' };
    default: return { type: 'unknown', op };
  }
}

/** km/h, until the treadmill reports its own range. */
export const DEFAULT_RANGE = { min: 0.5, max: 6, step: 0.1 };

/** Round to the device step and clamp to its range. */
export function clampSpeed(kmh, range) {
  const { min, max, step } = range || DEFAULT_RANGE;
  const stepped = Math.round(kmh / step) * step;
  return Math.round(Math.min(max, Math.max(min, stepped)) * 100) / 100;
}

export const cmd = {
  requestControl: () => Uint8Array.of(OP.requestControl),
  start: () => Uint8Array.of(OP.start),
  stop: () => Uint8Array.of(OP.stopPause, 0x01),
  pause: () => Uint8Array.of(OP.stopPause, 0x02),
  setSpeed: (kmh, range) => {
    const v = Math.round(clampSpeed(kmh, range) * 100);
    return Uint8Array.of(OP.setSpeed, v & 0xff, v >> 8);
  },
};
