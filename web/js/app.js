// The page: connect, watch the readings, start, stop and set the speed.
import { Treadmill } from './ftms.js';
import { clampSpeed, DEFAULT_RANGE } from './parse.js';
import { createLog } from './log.js';
import { toMph, toKmh, toMiles, stepSpeed } from './units.js';

const VERSION = '0.2.3';
const LISTEN_KEY = 'openpad.listenPrivate';
const $ = (id) => document.getElementById(id);
const log = createLog();
log.add('app.start', { v: VERSION, chrome: (navigator.userAgent.match(/Chrome\/(\d+)/) || [])[1] || 'other' });

const tm = new Treadmill(log);
tm.listenPrivate = localStorage.getItem(LISTEN_KEY) === '1';

let reading = {};      // latest merged treadmill data
let speed = 0;         // belt speed in km/h
let target = null;     // speed the user is asking for
let touchedAt = 0;     // last time the user changed target (don't overwrite it from data)
let startedAt = 0;     // last START press, to show STOP while the belt spins up
let speedTimer;
let stopHoldUntil = 0; // after STOP, refuse speed changes for a moment
let stopping = false;  // a STOP is on its way
let stoppingUntil = 0; // STOP accepted; the belt is slowing down
let typed = false;     // a speed was typed but not sent yet: don't overwrite it
let leaving = false;   // the user asked to disconnect

const running = () => speed > 0 || Date.now() - startedAt < 6000;

// ---------- helpers ----------
const click = (id, fn) => $(id).addEventListener('click', fn);
/** A click with a short buzz. */
const tap = (id, fn) => click(id, () => { navigator.vibrate?.(12); fn(); });

let toastTimer;
function toast(msg) {
  $('toast').textContent = msg;
  $('toast').hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => ($('toast').hidden = true), 2500);
}

function showBanner(title, text, reconnecting) {
  $('banner-title').textContent = title;
  $('banner-text').textContent = text;
  $('banner-sub').hidden = !reconnecting;
  $('banner').hidden = false;
}

const fmtMph = (kmh) => toMph(kmh).toFixed(1);
function fmtTime(s) {
  const pad = (n) => String(n).padStart(2, '0');
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60);
  return h ? `${h}:${pad(m)}:${pad(s % 60)}` : `${m}:${pad(s % 60)}`;
}

// With the screen off, Chrome drops the connection: keep it on while the belt runs.
let wake = null, wakeWanted = false;
async function keepAwake(on) {
  wakeWanted = on;
  if (!on) { wake?.release(); wake = null; return; }
  if (wake || !navigator.wakeLock || document.visibilityState !== 'visible') return;
  try {
    const lock = await navigator.wakeLock.request('screen');
    if (wake || !wakeWanted) return lock.release();
    wake = lock;
    lock.addEventListener('release', () => { if (wake === lock) wake = null; });
  } catch { /* denied */ }
}

// ---------- render ----------
// Runs on every packet and once a second, so it writes to the page only when something changed.
function text(id, v) { const el = $(id); if (el.textContent !== v) el.textContent = v; }

function render() {
  const connected = tm.state === 'connected';
  const isRunning = running();
  $('dot').className = 'dot ' + (connected ? 'on' : tm.state === 'connecting' ? 'busy' : '');
  text('conn-text', connected ? tm.device.name || 'Connected' : tm.state === 'connecting' ? 'Connecting…' : tm.wanted ? 'Reconnecting…' : 'Not connected');
  text('b-connect', connected ? 'Disconnect' : tm.wanted ? 'Cancel' : 'Connect');

  text('speed', fmtMph(speed));
  text('state', speed > 0 && Date.now() < stoppingUntil ? 'Stopping…' : speed > 0 ? 'Walking' : isRunning ? 'Starting…' : 'Stopped');
  const { distance, elapsed, energy, steps } = reading;
  text('distance', distance == null ? '–' : `${toMiles(distance).toFixed(2)} mi`);
  text('elapsed', elapsed == null ? '–' : fmtTime(elapsed));
  text('energy', energy == null ? '–' : `${energy} kcal`);
  text('steps', steps == null ? '–' : steps.toLocaleString());

  const canAdjust = connected && isRunning;
  for (const id of ['b-down', 'b-up', 'mph', 'b-set']) $(id).disabled = !canAdjust;
  if (!typed) $('mph').value = fmtMph(target ?? (speed || range().min));
  text('range', tm.range ? `${fmtMph(tm.range.min)} to ${fmtMph(tm.range.max)}` : '');

  text('b-main', isRunning ? 'STOP' : 'START');
  $('b-main').className = 'btn huge ' + (isRunning ? 'stop' : 'go');
  $('b-main').disabled = !connected && !isRunning;
  keepAwake(isRunning);
  renderLog();
}

function renderLog() {
  const view = $('log-view'), now = log.text() || '(empty)';
  if (view.textContent === now) return;
  const atEnd = view.scrollHeight - view.scrollTop - view.clientHeight < 20;
  view.textContent = now;
  if (atEnd) view.scrollTop = view.scrollHeight;
}

setInterval(render, 1000);

// ---------- controls ----------
const range = () => tm.range || DEFAULT_RANGE;

tap('b-connect', async () => {
  if (tm.wanted) {
    if (running() && !confirm('The belt is moving. Disconnect anyway?')) return;
    leaving = true;
    tm.disconnect();
    if (tm.state === 'disconnected') left(); // it was between two tries
    return render();
  }
  try { await tm.pick(); } catch (e) {
    if (e.name !== 'NotFoundError') toast(e.message.length < 80 ? e.message : "Couldn't connect");
  }
});

/** Disconnected on purpose: forget the belt. After a lost link its last speed stays, since it may still be moving. */
function left() { leaving = false; speed = 0; target = null; startedAt = 0; reading = {}; clearTimeout(speedTimer); }

tap('b-main', async () => {
  if (running()) return emergencyStop();
  stopHoldUntil = 0;
  startedAt = Date.now();
  render();
  try {
    await tm.start();
    if (tm.range) { target = tm.range.min; await tm.setSpeed(tm.range.min); }
  } catch (e) {
    startedAt = 0; render();
    toast(e.message === 'not supported' ? "Treadmill didn't accept START. Use its button, then control speed here." : 'Start: ' + e.message);
  }
});

async function emergencyStop() {
  clearTimeout(speedTimer);
  stopHoldUntil = Date.now() + 5000;
  startedAt = 0; touchedAt = 0; typed = false;
  tm.remote.reset();
  // A STOP is already on its way or was accepted and the belt is slowing
  // (the C2S takes ~10 s): sending more only gets "not permitted" back.
  if (stopping || Date.now() < stoppingUntil) {
    log.add('stop.skip', { why: stopping ? 'sending' : 'slowing' });
    return render();
  }
  render();
  stopping = true;
  try {
    const method = await tm.stop();
    stoppingUntil = Date.now() + 20000;
    if (method !== 'pause') toast('Stopped (' + method + ')');
  } catch (e) {
    navigator.vibrate?.([300, 100, 300, 100, 300]);
    showBanner('Treadmill refused STOP', 'Use the remote or the treadmill’s own button NOW. OpenPad tried every stop command and the treadmill rejected them all (' + e.message + ').');
  } finally {
    stopping = false;
    render();
  }
}

/** Ask for a speed. A run of − / + presses waits 250 ms and sends only where it ends. */
function changeSpeed(kmh, wait = 250) {
  typed = false;
  if (Date.now() < stopHoldUntil) return;
  target = clampSpeed(kmh, tm.range);
  touchedAt = Date.now();
  render();
  clearTimeout(speedTimer);
  const send = () => tm.setSpeed(target).catch((e) => toast('Speed: ' + e.message));
  wait ? (speedTimer = setTimeout(send, wait)) : send();
}
const nudge = (dir) => changeSpeed(stepSpeed(target ?? (speed || range().min), dir, tm.range));
tap('b-up', () => nudge(+1));
tap('b-down', () => nudge(-1));
$('speed-form').addEventListener('submit', (e) => {
  e.preventDefault();
  const mph = $('mph').valueAsNumber;
  $('mph').blur(); // puts the keyboard away
  if (mph > 0 && running()) changeSpeed(toKmh(mph), 0);
  typed = false;
  render();
});
$('mph').addEventListener('input', () => (typed = true));
click('b-banner', () => ($('banner').hidden = true));

// ---------- treadmill events ----------
tm.beltMoving = () => speed > 0;
tm.addEventListener('gaveup', () => {
  toast('Treadmill not found, stopped trying. It may be asleep.');
  render();
});
tm.addEventListener('state', ({ detail: { state } }) => {
  if (state !== 'connected') tm.remote.reset();
  if (state === 'connected') $('banner').hidden = true;
  if (state === 'disconnected') {
    if (tm.wanted && speed > 0) {
      showBanner('Connection lost', 'The belt may still be moving. Use the remote or the treadmill’s button to stop it.', true);
    }
    if (leaving) left();
  }
  render();
});

tm.addEventListener('data', ({ detail: d }) => {
  Object.assign(reading, d);
  if (d.speed != null) {
    speed = d.speed;
    if (speed === 0) stoppingUntil = 0;
    if (Date.now() >= stoppingUntil) tm.remote.onSpeed(speed);
    if (speed > 0 && Date.now() - touchedAt > 2000) target = speed;
  }
  render();
});

tm.addEventListener('status', ({ detail: ev }) => {
  if (ev.type === 'stopped' || ev.type === 'paused') { startedAt = 0; tm.remote.reset(); }
  if (ev.type === 'started') { startedAt = Date.now(); stoppingUntil = 0; tm.remote.started(); }
  if (ev.type === 'targetSpeed') {
    const press = tm.remote.onTarget(ev.speed);
    if (press || Date.now() - touchedAt > 2000) target = ev.speed;
  }
  render();
});

// ---------- log ----------
click('b-log-copy', async () => {
  try { await navigator.clipboard.writeText(log.text()); toast('Log copied'); } catch { toast("Couldn't copy"); }
});
click('b-log-save', () => {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob([log.text()], { type: 'text/plain' }));
  a.download = 'openpad-log.txt';
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 1000);
});
click('b-log-clear', () => { log.clear(); render(); });
$('listen').checked = tm.listenPrivate;
$('listen').addEventListener('change', (e) => {
  tm.listenPrivate = e.target.checked;
  localStorage.setItem(LISTEN_KEY, tm.listenPrivate ? '1' : '0');
  log.add('ks.listen', { on: tm.listenPrivate });
  toast(tm.listenPrivate ? 'On: reconnect to start listening' : 'Off');
  render();
});
document.addEventListener('visibilitychange', render);
addEventListener('pagehide', () => log.flush());

// ---------- boot ----------
$('ver').textContent = VERSION;
if (Treadmill.supported) {
  tm.restore().catch(() => {});
} else {
  $('b-connect').disabled = true;
  $('no-bt').hidden = false;
  log.add('app.nobluetooth');
}
render();
// Offline copy (sw.js, network first). After load, so it never delays first paint.
if ('serviceWorker' in navigator) {
  addEventListener('load', () => navigator.serviceWorker.register('sw.js').catch(() => {}));
}
