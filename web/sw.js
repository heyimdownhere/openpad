// Offline copy of the app. Network first, so a fresh deploy or a dev.sh edit
// shows at once; the cached copy is used only when the server can't be reached.
// Same-origin GETs only: nothing else is fetched or stored.
const CACHE = 'openpad-v1';
const ASSETS = [
  './', 'index.html', 'manifest.json', 'icon.svg', 'css/app.css',
  'js/app.js', 'js/ftms.js', 'js/goal.js', 'js/log.js', 'js/parse.js', 'js/plan.js',
  'js/remote.js', 'js/session.js', 'js/store.js', 'js/units.js',
];

self.addEventListener('install', (e) => {
  e.waitUntil(caches.open(CACHE).then((c) => c.addAll(ASSETS)).then(() => self.skipWaiting()));
});

self.addEventListener('activate', (e) => {
  e.waitUntil(caches.keys()
    .then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k))))
    .then(() => self.clients.claim()));
});

self.addEventListener('fetch', (e) => {
  const req = e.request;
  if (req.method !== 'GET' || new URL(req.url).origin !== self.location.origin) return;
  e.respondWith(fetch(req).then((res) => {
    if (res.ok) {
      const copy = res.clone();
      e.waitUntil(caches.open(CACHE).then((c) => c.put(req, copy)));
    }
    return res;
  }).catch(() => caches.match(req, { ignoreSearch: true })
    .then((hit) => hit || (req.mode === 'navigate' ? caches.match('./') : undefined))
    .then((hit) => hit || Response.error())));
});
