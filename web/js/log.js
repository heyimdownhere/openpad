// Local troubleshooting log. Records device/protocol events only.
// Never stores personal details: event names are restricted to a fixed
// shape, values must be numbers/booleans/short strings, and strings are
// scrubbed of Bluetooth addresses, emails and long free text.
// Timestamps are seconds since app start, not wall-clock dates.

const MAX_ENTRIES = 500;
const MAX_STR = 120;
const KEY = 'openpad.log';
const EVENT_RE = /^[a-z][a-z0-9]*(\.[a-z0-9]+)*$/;
const MAC_RE = /\b([0-9a-f]{2}[:-]){5}([0-9a-f]{2})\b/gi;
const EMAIL_RE = /[^\s@]+@[^\s@]+\.[^\s@]+/g;
const LONG_DIGITS_RE = /\d{7,}/g; // phone numbers, ids

export function scrub(s) {
  return String(s)
    .replace(MAC_RE, (m) => 'XX:XX:XX:XX:' + m.slice(-5).replace('-', ':').toUpperCase())
    .replace(EMAIL_RE, '[redacted]')
    .replace(LONG_DIGITS_RE, '[redacted]')
    .slice(0, MAX_STR);
}

function clean(detail) {
  const out = {};
  if (!detail || typeof detail !== 'object') return out;
  for (const [k, v] of Object.entries(detail).slice(0, 12)) {
    if (!/^[a-zA-Z][a-zA-Z0-9]{0,23}$/.test(k)) continue;
    if (typeof v === 'number') out[k] = Number.isFinite(v) ? Math.round(v * 1000) / 1000 : null;
    else if (typeof v === 'boolean') out[k] = v;
    else if (typeof v === 'string') out[k] = scrub(v);
    // objects, arrays, functions etc. are dropped
  }
  return out;
}

export function createLog({ storage = globalThis.localStorage, now = () => performance.now() } = {}) {
  const t0 = now();
  let entries = [];
  try { entries = JSON.parse(storage?.getItem(KEY) || '[]'); } catch { entries = []; }
  let saveTimer = null;
  const save = () => {
    saveTimer = null;
    try { storage?.setItem(KEY, JSON.stringify(entries)); } catch { /* storage full/unavailable */ }
  };

  const log = {
    add(event, detail) {
      if (!EVENT_RE.test(event)) event = 'invalid.event';
      entries.push({ t: Math.round((now() - t0) / 100) / 10, e: event, ...clean(detail) });
      if (entries.length > MAX_ENTRIES) entries.splice(0, entries.length - MAX_ENTRIES);
      if (!saveTimer) saveTimer = setTimeout(save, 500);
    },
    entries: () => entries.slice(),
    clear() { entries = []; save(); },
    text() {
      return entries
        .map(({ t, e, ...d }) => {
          const extra = Object.entries(d).map(([k, v]) => `${k}=${v}`).join(' ');
          return `${e === 'app.start' ? '\n' : ''}+${t.toFixed(1)}s ${e}${extra ? ' ' + extra : ''}`;
        })
        .join('\n')
        .trim();
    },
    flush: save,
  };
  return log;
}
