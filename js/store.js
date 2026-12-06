// Session history in IndexedDB, on this device only.

const DB = 'openpad', STORE = 'sessions';

function open() {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open(DB, 1);
    req.onupgradeneeded = () => req.result.createObjectStore(STORE, { keyPath: 'start' });
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

async function tx(mode, fn) {
  const db = await open();
  return new Promise((resolve, reject) => {
    const t = db.transaction(STORE, mode);
    const result = fn(t.objectStore(STORE));
    t.oncomplete = () => { db.close(); resolve(result?.result ?? result); };
    t.onerror = () => { db.close(); reject(t.error); };
  });
}

export const store = {
  add: (s) => tx('readwrite', (os) => os.put(s)),
  remove: (start) => tx('readwrite', (os) => os.delete(start)),
  all: async () => (await tx('readonly', (os) => os.getAll())).sort((a, b) => b.start - a.start),
};

/** Totals for sessions that started at or after `since` (ms). */
export function totals(sessions, since) {
  return sessions
    .filter((s) => s.start >= since)
    .reduce((t, s) => ({ seconds: t.seconds + s.seconds, distance: t.distance + s.distance, energy: t.energy + (s.energy || 0), steps: t.steps + (s.steps || 0), count: t.count + 1 }),
      { seconds: 0, distance: 0, energy: 0, steps: 0, count: 0 });
}

export function startOfDay(ms) { const d = new Date(ms); d.setHours(0, 0, 0, 0); return d.getTime(); }
export function startOfWeek(ms) { // Monday
  const d = new Date(startOfDay(ms));
  d.setDate(d.getDate() - ((d.getDay() + 6) % 7));
  return d.getTime();
}

export function toCSV(sessions) {
  const pad = (n) => String(n).padStart(2, '0');
  const local = (ms) => { const d = new Date(ms); return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`; };
  const rows = [['start', 'duration_s', 'distance_m', 'distance_mi', 'steps', 'kcal', 'avg_kmh', 'max_kmh', 'avg_mph']];
  for (const s of [...sessions].sort((a, b) => a.start - b.start)) {
    rows.push([local(s.start), s.seconds, s.distance, (s.distance / 1609.344).toFixed(2), s.steps ?? '', s.energy ?? '', s.avgSpeed, s.maxSpeed, (s.avgSpeed / 1.609344).toFixed(2)]);
  }
  return rows.map((r) => r.join(',')).join('\n') + '\n';
}
