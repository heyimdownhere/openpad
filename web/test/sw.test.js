// Offline cache (sw.js): every app file is cached, network first, offline fallback.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, readdirSync, existsSync } from 'node:fs';
import vm from 'node:vm';

const dir = new URL('../', import.meta.url);
const src = readFileSync(new URL('sw.js', dir), 'utf8');
const ORIGIN = 'http://localhost:8000';

// Runs sw.js against a fake worker scope; `online` decides whether fetch works.
function load(online = true) {
  const handlers = {};
  const store = new Map();
  const deleted = [];
  const key = (r) => new URL(typeof r === 'string' ? r : r.url, ORIGIN + '/').href;
  const cache = {
    addAll: async (list) => { for (const u of list) store.set(key(u), `cached:${u}`); },
    put: async (r, res) => { store.set(key(r), res); },
  };
  const ctx = {
    URL, Promise,
    self: { addEventListener: (t, f) => { handlers[t] = f; }, location: { origin: ORIGIN }, skipWaiting: async () => {}, clients: { claim: async () => {} } },
    caches: {
      open: async () => cache,
      keys: async () => ['openpad-v0', 'openpad-v1'],
      delete: async (k) => { deleted.push(k); return true; },
      match: async (r) => store.get(key(r).split('?')[0]),
    },
    fetch: async (r) => {
      if (!online) throw new TypeError('offline');
      return { ok: true, body: `net:${r.url}`, clone() { return { ...this, copy: true }; } };
    },
    Response: { error: () => 'error' },
  };
  vm.runInNewContext(src, ctx);
  async function fire(type, request) {
    let responded; const waits = [];
    handlers[type]({ request, respondWith: (p) => { responded = p; }, waitUntil: (p) => waits.push(p) });
    const res = await responded;
    await Promise.all(waits);
    return res;
  }
  return { fire, store, deleted, ctx };
}

const get = (path, mode = 'cors') => ({ method: 'GET', url: ORIGIN + path, mode });

test('caches every file the app loads, and only files that exist', () => {
  const list = JSON.parse(src.match(/const ASSETS = (\[[\s\S]*?\]);/)[1].replace(/'/g, '"').replace(/,\s*\]/, ']'));
  const need = ['index.html', 'manifest.json', 'icon.svg', ...readdirSync(new URL('css/', dir)).map((f) => `css/${f}`),
    ...readdirSync(new URL('js/', dir)).map((f) => `js/${f}`)];
  for (const f of need) assert.ok(list.includes(f), `${f} missing from sw.js ASSETS`);
  for (const f of list) if (f !== './') assert.ok(existsSync(new URL(f, dir)), `${f} in ASSETS does not exist`);
});

test('install fills the cache; activate drops old versions', async () => {
  const sw = load();
  await sw.fire('install');
  assert.equal(sw.store.get(`${ORIGIN}/js/app.js`), 'cached:js/app.js');
  await sw.fire('activate');
  assert.deepEqual(sw.deleted, ['openpad-v0']);
});

test('online: network answer is returned and stored', async () => {
  const sw = load(true);
  const res = await sw.fire('fetch', get('/js/plan.js'));
  assert.equal(res.body, `net:${ORIGIN}/js/plan.js`);
  assert.equal(sw.store.get(`${ORIGIN}/js/plan.js`).copy, true);
});

test('offline: cached copy, the app shell for pages, an error otherwise', async () => {
  const sw = load(false);
  await sw.fire('install');
  assert.equal(await sw.fire('fetch', get('/css/app.css?v=2')), 'cached:css/app.css');
  assert.equal(await sw.fire('fetch', get('/?from=home', 'navigate')), 'cached:./');
  assert.equal(await sw.fire('fetch', get('/nope.png')), 'error');
});

test('leaves other origins and non-GET requests alone', async () => {
  const sw = load();
  assert.equal(await sw.fire('fetch', { method: 'GET', url: 'https://example.com/x.js', mode: 'cors' }), undefined);
  assert.equal(await sw.fire('fetch', { method: 'POST', url: ORIGIN + '/x', mode: 'cors' }), undefined);
});
