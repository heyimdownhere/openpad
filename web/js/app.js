import { Treadmill } from './ftms.js';
import { clampSpeed } from './parse.js';
import { createLog } from './log.js';
import { SessionTracker } from './session.js';
import { store, totals, startOfDay, startOfWeek, toCSV } from './store.js';
import { speedIn, fromSpeed, distIn, speedLabel, distLabel, stepSpeed } from './units.js';
import { PLANS, PART_NAMES, planSeconds, PlanRunner } from './plan.js';
import { GoalRunner, goalDistance, DEFAULT_GOAL_M } from './goal.js';
import { fineSupported } from './remote.js';

const VERSION = '0.2.3';
const $ = (id) => document.getElementById(id);
const log = createLog();
log.add('app.start', { v: VERSION, chrome: (navigator.userAgent.match(/Chrome\/(\d+)/) || [])[1] || 'other' });

const tm = new Treadmill(log);
tm.listenPrivate = localStorage.getItem('openpad.listenPrivate') === '1';
const ui = {
  view: 'connect',
  speed: 0,          // last reported belt speed
  target: null,      // speed the user is asking for
  touchedAt: 0,      // last time the user changed target (don't overwrite it from data)
  startedAt: 0,      // last START press, to show STOP while the belt spins up
  reading: {},       // latest merged treadmill data
  lastSummary: null,
};

// ---------- helpers ----------
const buzz = () => navigator.vibrate?.(12);
let toastTimer;
function toast(msg) {
  const t = $('toast');
  t.textContent = msg; t.hidden = false;
  clearTimeout(toastTimer); toastTimer = setTimeout(() => (t.hidden = true), 2500);
}
const fmtTime = (s) => {
  s = Math.max(0, Math.round(s || 0));
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), x = String(s % 60).padStart(2, '0');
  return h ? `${h}:${String(m).padStart(2, '0')}:${x}` : `${m}:${x}`;
};
let unit = localStorage.getItem('openpad.units') === 'kmh' ? 'kmh' : 'mph';
const fmtDist = (m) => distIn(m, unit).toFixed(2);
const fmtSpeed = (kmh) => speedIn(kmh, unit).toFixed(1);
const running = () => ui.speed > 0 || Date.now() - ui.startedAt < 6000;

// ---------- navigation ----------
let prevView = 'connect';
function show(view) {
  if (view !== ui.view && (view === 'history' || view === 'settings')) prevView = ui.view === 'history' || ui.view === 'settings' ? prevView : ui.view;
  ui.view = view;
  for (const v of ['connect', 'walk', 'history', 'settings']) $('v-' + v).hidden = v !== view;
  if (view === 'history') renderHistory();
  if (view === 'settings') renderSettings();
}
document.querySelectorAll('[data-go]').forEach((b) => b.addEventListener('click', () => show(b.dataset.go)));
document.querySelectorAll('[data-back]').forEach((b) => b.addEventListener('click', () => show(tm.state === 'connected' ? 'walk' : prevView)));

// ---------- session tracking ----------
const tracker = new SessionTracker({
  onEnd: async (s) => {
    ui.lastSummary = s;
    dropWalk();
    const presses = tm.remote.takeCount();
    if (presses) log.add('remote.walk', { presses });
    log.add('session.saved');
    releaseWake();
    try { await store.add(s); } catch (e) { log.add('store.error', { msg: e.message }); }
  },
});
setInterval(() => { tracker.tick(); planTick(); goalTick(); syncWalk(); render(); }, 1000);

// The walk in progress is kept in localStorage (every few seconds, and at once when it starts,
// stops, is held or ends) so closing or reloading the page can't lose it.
// The key name dates from when only held walks were kept.
const HELD_KEY = 'openpad.heldWalk';
const WALK_SAVE_MS = 5000;
let walkKey = null; let walkSavedAt = 0;
function dropWalk() { localStorage.removeItem(HELD_KEY); walkKey = null; }
function syncWalk() {
  const s = tracker.current;
  if (!s) { if (walkKey !== null || localStorage.getItem(HELD_KEY)) dropWalk(); return; }
  const key = `${s.held}|${s.lastSpeed > 0}|${s.start}`;
  if (key === walkKey && Date.now() - walkSavedAt < WALK_SAVE_MS) return;
  try { localStorage.setItem(HELD_KEY, tracker.snapshot()); walkKey = key; walkSavedAt = Date.now(); }
  catch (e) { log.add('store.error', { msg: e.message }); }
}
if (localStorage.getItem(HELD_KEY)) {
  // A walk that wasn't held comes back paused; it saves to History once its pause runs out.
  const ok = tracker.restore(localStorage.getItem(HELD_KEY));
  log.add('session.restore', { ok, held: tracker.held });
  if (!ok) localStorage.removeItem(HELD_KEY);
}
function holdWalk() {
  if (running()) return toast('Stop the belt first');
  if (!tracker.hold()) return;
  log.add('session.hold');
  syncWalk();
  render();
}
function finishWalk() {
  if (!tracker.current) return;
  if (running()) return toast('Stop the belt first');
  log.add('session.savenow');
  if (!tracker.end()) toast('Walk under 30 seconds: not saved');
  syncWalk();
  render();
}
$('b-hold').addEventListener('click', () => { buzz(); holdWalk(); });
$('b-finish').addEventListener('click', () => { buzz(); finishWalk(); });
$('b-finish-held').addEventListener('click', () => { buzz(); finishWalk(); });

// ---------- wake lock ----------
let wake = null;
async function holdWake() {
  if (wake || !navigator.wakeLock || document.visibilityState !== 'visible') return;
  try { wake = await navigator.wakeLock.request('screen'); wake.addEventListener('release', () => (wake = null)); } catch { /* denied */ }
}
function releaseWake() { wake?.release(); wake = null; }
document.addEventListener('visibilitychange', () => { if (tracker.current) holdWake(); });

// ---------- render ----------
// render() runs on every packet and tick: these write to the DOM only when a value changed.
function text(id, v) { const el = $(id), t = String(v); if (el.textContent !== t) el.textContent = t; }
function prop(id, name, v) { const el = $(id); if (el[name] !== v) el[name] = v; }
function attr(el, name, v) { const t = String(v); if (el.getAttribute(name) !== t) el.setAttribute(name, t); }
function style(id, name, v) { const st = $(id).style; if (st[name] !== v) st[name] = v; }

function render() {
  const sum = tracker.summary() || ui.lastSummary;
  const r = ui.reading;
  text('speed', fmtSpeed(ui.speed));
  text('dist', fmtDist(sum?.distance));
  text('u-speed', speedLabel(unit));
  text('u-dist', distLabel(unit));
  text('time', fmtTime(sum?.seconds));
  const kcal = sum?.energy ?? null;
  prop('kcal-box', 'hidden', kcal == null && r.energy == null);
  text('kcal', kcal ?? 0);
  const steps = sum?.steps ?? null;
  prop('steps-box', 'hidden', steps == null && r.steps == null);
  text('steps', (steps ?? 0).toLocaleString());
  const isRunning = running();
  text('b-main', isRunning ? 'STOP' : 'START');
  prop('b-main', 'className', 'btn huge ' + (isRunning ? 'stop' : 'go'));
  text('state', ui.speed > 0 && Date.now() < stoppingUntil ? 'Stopping…' : ui.speed > 0 ? 'Walking' : isRunning ? 'Starting…' : tracker.held ? 'Paused' : 'Stopped');

  // Belt stopped mid-walk: count down to the automatic save, offer Pause and Finish.
  const held = tracker.held;
  prop('paused', 'hidden', !tracker.current || isRunning);
  text('paused-title', held ? 'Walk paused' : 'Belt stopped');
  const left = tracker.msUntilSave();
  text('paused-text', held ? 'Start the belt to carry on' : `Saves to History in ${fmtTime(Math.ceil((left ?? 0) / 1000))}`);
  prop('b-hold', 'hidden', held);
  prop('held', 'hidden', !held);

  const connected = tm.state === 'connected';
  prop('dot', 'className', 'dot ' + (connected ? 'on' : tm.state === 'connecting' ? 'busy' : ''));
  text('conn-text', connected ? (tm.device?.name || 'Connected') : tm.state === 'connecting' ? 'Connecting…' : 'Disconnected');
  const canAdjust = connected && isRunning;
  for (const id of ['b-up', 'b-down']) prop(id, 'disabled', !canAdjust);
  prop('b-main', 'disabled', !connected && !isRunning);
  renderSlider(canAdjust);
  renderPresets(connected);
  renderPlan(connected);
  renderGoal();
}

// ---------- speed slider (vertical, right-thumb rail) ----------
const range = () => tm.range || { min: 0.5, max: 6, step: 0.1 };
function renderSlider(enabled) {
  const { min, max } = range();
  const v = ui.target ?? ui.speed;
  const f = v > 0 ? Math.min(1, Math.max(0, (v - min) / (max - min))) : 0;
  const pct = (f * 100).toFixed(1) + '%';
  style('fill', 'height', v > 0 ? pct : '0%');
  style('thumb', 'bottom', pct);
  text('s-max', fmtSpeed(max));
  text('s-target', v > 0 ? fmtSpeed(v) : fmtSpeed(min));
  const s = $('slider');
  s.classList.toggle('idle', !(v > 0));
  attr(s, 'aria-valuemin', min);
  attr(s, 'aria-valuemax', max);
  attr(s, 'aria-valuenow', v || 0);
  attr(s, 'aria-disabled', !enabled);
}

let speedTimer;
let stopHoldUntil = 0; // after STOP, refuse speed changes for a moment
let stopping = false; // a STOP is on its way
let stoppingUntil = 0; // STOP accepted; the belt is slowing down

async function emergencyStop() {
  endPlan('stop');
  clearTimeout(speedTimer);
  stopHoldUntil = Date.now() + 5000;
  ui.startedAt = 0; ui.touchedAt = 0;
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
    showAlarm('Treadmill refused STOP', 'Use the remote or the treadmill’s own button NOW. OpenPad tried every stop command and the treadmill rejected them all (' + e.message + ').');
  } finally {
    stopping = false;
    render();
  }
}

function showAlarm(title, text) {
  navigator.vibrate?.([300, 100, 300, 100, 300]);
  $('banner-title').textContent = title;
  $('banner-text').textContent = text;
  $('banner-sub').hidden = true;
  $('banner').hidden = false;
}

// The user's own speed change (rail, keys, − / +, a remote fix): it takes back control from a plan.
function setTarget(kmh, opts) {
  endPlan('manual', true);
  changeSpeed(kmh, opts);
}

function changeSpeed(kmh, { now = false } = {}) {
  if (Date.now() < stopHoldUntil) return;
  ui.target = clampSpeed(kmh, tm.range);
  ui.touchedAt = Date.now();
  render();
  clearTimeout(speedTimer);
  const send = () => tm.setSpeed(ui.target).catch((e) => toast('Speed: ' + e.message));
  now ? send() : (speedTimer = setTimeout(send, 250));
}

{
  const s = $('slider');
  let dragging = false;
  const fromPointer = (e) => {
    const r = s.getBoundingClientRect();
    const f = 1 - (e.clientY - r.top) / r.height;
    const { min, max } = range();
    setTarget(min + Math.min(1, Math.max(0, f)) * (max - min));
  };
  s.addEventListener('pointerdown', (e) => {
    if (s.getAttribute('aria-disabled') === 'true') return;
    dragging = true; s.setPointerCapture(e.pointerId); buzz(); fromPointer(e);
  });
  s.addEventListener('pointermove', (e) => dragging && fromPointer(e));
  s.addEventListener('pointerup', () => (dragging = false));
  s.addEventListener('pointercancel', () => (dragging = false));
  s.addEventListener('keydown', (e) => {
    if (s.getAttribute('aria-disabled') === 'true') return;
    const d = { ArrowUp: 1, ArrowRight: 1, ArrowDown: -1, ArrowLeft: -1 }[e.key];
    if (d) { e.preventDefault(); setTarget(stepSpeed(ui.target ?? ui.speed ?? range().min, d, unit, tm.range)); }
  });
}

// ---------- presets: tap to go, long-press to edit ----------
const PRESET_KEY = 'openpad.presets.kmh';
const DEFAULT_PRESETS = [1.5, 2.5, 3.7].map((mph) => Math.round(fromSpeed(mph, 'mph') * 100) / 100); // stored in km/h
let presets = (() => {
  try {
    const p = JSON.parse(localStorage.getItem(PRESET_KEY));
    if (Array.isArray(p) && p.length === 3 && p.every((x) => typeof x === 'number' && x > 0 && x < 20)) return p;
  } catch { /* fall through */ }
  return DEFAULT_PRESETS.slice();
})();
const savePresets = () => localStorage.setItem(PRESET_KEY, JSON.stringify(presets));

function renderPresets(connected) {
  document.querySelectorAll('.preset').forEach((b) => {
    const v = presets[+b.dataset.i];
    const t = fmtSpeed(v);
    if (b.textContent !== t) b.textContent = t;
    attr(b, 'aria-label', `Walk at ${t} ${speedLabel(unit)} (hold to edit)`);
    b.classList.toggle('on', running() && ui.target != null && Math.abs(ui.target - v) < 0.05);
    if (b.disabled !== !connected) b.disabled = !connected;
  });
}

async function goPreset(v) {
  buzz();
  if (Date.now() < stopHoldUntil) return;
  endPlan('manual', true);
  go(v);
}

/** Walk at v: change speed if the belt is going, otherwise start it at v. */
async function go(v) {
  if (running()) return changeSpeed(v, { now: true });
  ui.startedAt = Date.now();
  ui.target = clampSpeed(v, tm.range); ui.touchedAt = Date.now();
  render();
  try {
    await tm.start();
    if (Date.now() < stopHoldUntil) return; // STOP came in between: never send a speed after it
    await tm.setSpeed(ui.target);
  } catch (e) {
    ui.startedAt = 0; endPlan('start'); render(); toast('Start: ' + e.message);
  }
}

// ---------- hands-free plans ----------
const planRunner = new PlanRunner();
/** Run a plan: starts the belt if it's stopped. STOP, − / +, the rail, a preset or a remote press take back control. */
function startPlan(plan) {
  if (tm.state !== 'connected') return toast('Connect the treadmill first');
  if (stopping || Date.now() < stoppingUntil) return toast('Wait for the belt to stop');
  stopHoldUntil = 0;
  endPlan('plan');
  const pos = planRunner.start(plan, Date.now());
  log.add('plan.start', { id: plan.id });
  go(presets[pos.part.preset]);
  render();
}
/** Stop following the plan or goal (the belt keeps its speed). tell = say so, for manual takeovers. */
function endPlan(why, tell = false) {
  const p = planRunner.end();
  const g = goalRunner.end();
  if (p) log.add('plan.end', { id: p.id, why });
  if (g) log.add('goal.end', { kind: g.kind, why });
  if (tell && (p || g)) toast(`${p ? 'Plan' : 'Goal'} ended: you're in control`);
}

// ---------- a goal for this walk ----------
const goalRunner = new GoalRunner();
const walkNow = () => {
  const s = tracker.summary();
  return { distance: s?.distance ?? 0, steps: s?.steps ?? null, seconds: s?.seconds ?? 0, stepsToday: 0 };
};
/**
 * Watch goal on this walk. A moving belt keeps its speed; a stopped one starts at preset i,
 * because the user just pressed Start. The same things that end a plan end a goal, and from
 * then on nothing here touches the belt.
 */
function startGoal(goal, i) {
  if (tm.state !== 'connected') return toast('Connect the treadmill first');
  if (stopping || Date.now() < stoppingUntil) return toast('Wait for the belt to stop');
  endPlan('goal');
  if (!goalRunner.start(goal, walkNow())) { toast("You've already walked that far"); return render(); }
  log.add('goal.start', { kind: goal.kind, stop: goal.stop });
  if (!running()) { stopHoldUntil = 0; go(presets[i]); }
  render();
}
function goalTick() {
  const g = goalRunner.goal;
  if (!g) return;
  // The belt stopped some other way (its own button, the remote, it fell asleep): the goal is over.
  if (!running()) return endPlan('belt');
  if (goalRunner.tick(walkNow()) !== 'reached') return;
  log.add('goal.reached', { stop: g.stop });
  navigator.vibrate?.([120, 80, 120]);
  toast(`Goal reached: ${fmtDist(g.amount)} ${distLabel(unit)}${g.stop ? '' : '. The belt is still going.'}`);
  if (g.stop) emergencyStop();
}
function renderGoal() {
  const pos = goalRunner.position(walkNow());
  prop('goal', 'hidden', !pos);
  if (!pos) return;
  const g = goalRunner.goal;
  text('goal-title', `Goal · ${fmtDist(g.amount)} ${distLabel(unit)}`);
  text('goal-now', `${fmtDist(pos.left)} ${distLabel(unit)} to go`);
  text('goal-next', g.stop ? 'Then the belt stops' : 'Then OpenPad tells you');
  style('goal-fill', 'width', (pos.progress * 100).toFixed(1) + '%');
}
$('b-goal-end').addEventListener('click', () => { buzz(); endPlan('button'); render(); });

// The goal sheet: remembers the last choice, so the usual one is a single tap on Start.
const GOAL_KEY = 'openpad.goal';
const pick = (() => {
  try {
    const g = JSON.parse(localStorage.getItem(GOAL_KEY));
    if (Number.isInteger(g?.amount) && g.amount > 0 && g.amount <= 100000 && typeof g.stop === 'boolean') return { amount: g.amount, stop: g.stop, preset: 1 };
  } catch { /* fall through */ }
  return { amount: DEFAULT_GOAL_M, stop: true, preset: 1 };
})();
function renderGoalSheet() {
  const walked = walkNow().distance;
  $('g-val').textContent = distIn(pick.amount, unit).toFixed(1);
  $('g-unit').textContent = unit === 'mph' ? 'miles' : 'km';
  $('g-walked').hidden = !walked;
  $('g-walked').textContent = `Counts this whole walk: ${fmtDist(walked)} ${distLabel(unit)} so far.`;
  document.querySelectorAll('#g-stop [data-stop]').forEach((b) => b.classList.toggle('sel', (b.dataset.stop === '1') === pick.stop));
  $('g-start-at').hidden = running();
  $('g-start-label').textContent = `Start at (${speedLabel(unit)})`;
  document.querySelectorAll('#g-presets [data-i]').forEach((b) => {
    b.textContent = fmtSpeed(presets[+b.dataset.i]);
    b.classList.toggle('sel', +b.dataset.i === pick.preset);
  });
  $('g-keeps').hidden = !running();
  $('g-go').textContent = running() ? 'Set goal' : 'Start belt';
  $('g-go').disabled = pick.amount <= walked;
}
function stepGoalDistance(d) { buzz(); pick.amount = goalDistance(pick.amount, d, unit); renderGoalSheet(); }
$('g-up').addEventListener('click', () => stepGoalDistance(+1));
$('g-down').addEventListener('click', () => stepGoalDistance(-1));
document.querySelectorAll('#g-stop [data-stop]').forEach((b) => b.addEventListener('click', () => { buzz(); pick.stop = b.dataset.stop === '1'; renderGoalSheet(); }));
document.querySelectorAll('#g-presets [data-i]').forEach((b) => b.addEventListener('click', () => { buzz(); pick.preset = +b.dataset.i; renderGoalSheet(); }));
$('b-goal').addEventListener('click', () => {
  buzz();
  $('plan-sheet').close();
  pick.amount = goalDistance(pick.amount, 0, unit);
  pick.preset = 1;
  renderGoalSheet();
  $('goal-sheet').showModal();
});
$('g-go').addEventListener('click', () => {
  buzz();
  $('goal-sheet').close();
  localStorage.setItem(GOAL_KEY, JSON.stringify({ amount: pick.amount, stop: pick.stop }));
  startGoal({ kind: 'distance', amount: pick.amount, stop: pick.stop }, pick.preset);
});
$('goal-sheet').addEventListener('click', (e) => { if (e.target === $('goal-sheet')) $('goal-sheet').close(); }); // tap backdrop

function planTick() {
  if (!planRunner.active) return;
  // The belt stopped some other way (its own button, the remote, it fell asleep): the plan is over.
  if (!running()) return endPlan('belt');
  const ev = planRunner.tick(Date.now());
  if (ev?.next) {
    const v = presets[ev.next.part.preset];
    changeSpeed(v, { now: true });
    navigator.vibrate?.([120, 80, 120]);
    toast(`${PART_NAMES[ev.next.part.preset]}: ${fmtSpeed(v)} ${speedLabel(unit)}`);
  } else if (ev?.done) {
    log.add('plan.done');
    navigator.vibrate?.([120, 80, 120]);
    toast('Plan done');
    emergencyStop();
  }
}
function renderPlan(connected) {
  const pos = planRunner.position(Date.now());
  prop('b-plans', 'hidden', !connected || !!pos || goalRunner.active);
  prop('plan', 'hidden', !pos);
  if (!pos) return;
  const p = planRunner.plan;
  const u = speedLabel(unit);
  text('plan-title', `${p.name} · ${fmtTime(pos.totalLeft)} left`);
  text('plan-now', `${PART_NAMES[pos.part.preset]} ${fmtSpeed(presets[pos.part.preset])} ${u} · ${fmtTime(pos.partLeft)}`);
  text('plan-next', pos.next ? `Next: ${PART_NAMES[pos.next.preset]} ${fmtSpeed(presets[pos.next.preset])} ${u}` : 'Then the belt stops');
  style('plan-fill', 'width', ((1 - pos.totalLeft / planSeconds(p)) * 100).toFixed(1) + '%');
}
$('b-plan-end').addEventListener('click', () => { buzz(); endPlan('button'); render(); });
$('b-plans').addEventListener('click', () => {
  buzz();
  const u = speedLabel(unit);
  $('plan-speeds').textContent = 'Your presets: ' + PART_NAMES.map((n, i) => `${n} ${fmtSpeed(presets[i])}`).join(' · ') + ' ' + u;
  $('plan-list').replaceChildren(...PLANS.map((plan) => {
    const b = document.createElement('button');
    b.type = 'button'; b.className = 'btn';
    const top = document.createElement('span'); top.className = 'top';
    const name = document.createElement('span'); name.textContent = plan.name;
    const mins = document.createElement('i'); mins.textContent = `${planSeconds(plan) / 60} min`;
    top.append(name, mins);
    const about = document.createElement('small'); about.textContent = plan.about;
    b.append(top, about);
    b.setAttribute('aria-label', `Start ${plan.name}, ${planSeconds(plan) / 60} minutes: ${plan.about}`);
    b.addEventListener('click', () => { buzz(); $('plan-sheet').close(); startPlan(plan); });
    return b;
  }));
  $('plan-sheet').showModal();
});
$('plan-sheet').addEventListener('click', (e) => { if (e.target === $('plan-sheet')) $('plan-sheet').close(); }); // tap backdrop

document.querySelectorAll('.preset').forEach((b) => {
  let timer = null, long = false;
  b.addEventListener('pointerdown', () => {
    long = false;
    timer = setTimeout(() => { long = true; navigator.vibrate?.(30); openEditor(+b.dataset.i); }, 550);
  });
  const cancel = () => clearTimeout(timer);
  b.addEventListener('pointerup', cancel);
  b.addEventListener('pointerleave', cancel);
  b.addEventListener('pointercancel', cancel);
  b.addEventListener('contextmenu', (e) => e.preventDefault());
  b.addEventListener('click', () => { if (!long) goPreset(presets[+b.dataset.i]); });
});

let editIndex = 0, editValue = 0;
function openEditor(i) {
  editIndex = i; editValue = presets[i];
  $('e-num').textContent = i + 1;
  $('e-val').textContent = fmtSpeed(editValue);
  $('e-unit').textContent = speedLabel(unit);
  $('sheet').showModal();
}
const nudgeEdit = (d) => {
  buzz();
  editValue = stepSpeed(editValue, d, unit, tm.range);
  $('e-val').textContent = fmtSpeed(editValue);
};
$('e-up').addEventListener('click', () => nudgeEdit(+1));
$('e-down').addEventListener('click', () => nudgeEdit(-1));
$('e-reset').addEventListener('click', () => { editValue = DEFAULT_PRESETS[editIndex]; $('e-val').textContent = fmtSpeed(editValue); });
$('sheet').addEventListener('close', () => {
  if ($('sheet').returnValue !== 'save') return;
  presets[editIndex] = editValue; savePresets();
  log.add('preset.saved', { slot: editIndex + 1 });
  render();
});
$('sheet').addEventListener('click', (e) => { if (e.target === $('sheet')) $('sheet').close(); }); // tap backdrop

// ---------- theme ----------
const THEME_KEY = 'openpad.theme';
function applyTheme(t) {
  if (t === 'oled' || t === 'navy') document.documentElement.dataset.theme = t;
  else { delete document.documentElement.dataset.theme; t = 'auto'; }
  document.querySelectorAll('#theme-row [data-theme]').forEach((b) => b.classList.toggle('sel', b.dataset.theme === t));
  const bg = getComputedStyle(document.documentElement).getPropertyValue('--bg').trim();
  document.querySelector('meta[name="theme-color"]').content = bg || '#000000';
}
document.querySelectorAll('#theme-row [data-theme]').forEach((b) => b.addEventListener('click', () => {
  localStorage.setItem(THEME_KEY, b.dataset.theme); applyTheme(b.dataset.theme);
}));
function applyUnits(u) {
  unit = u === 'kmh' ? 'kmh' : 'mph';
  document.querySelectorAll('#unit-row [data-unit]').forEach((b) => b.classList.toggle('sel', b.dataset.unit === unit));
}
document.querySelectorAll('#unit-row [data-unit]').forEach((b) => b.addEventListener('click', () => {
  localStorage.setItem('openpad.units', b.dataset.unit); applyUnits(b.dataset.unit); render(); renderSettings();
}));
applyUnits(unit);
matchMedia('(prefers-color-scheme: light)').addEventListener('change', () => applyTheme(localStorage.getItem(THEME_KEY)));
applyTheme(localStorage.getItem(THEME_KEY));

// ---------- treadmill events ----------
tm.beltMoving = () => ui.speed > 0;
tm.addEventListener('gaveup', () => {
  if (ui.view === 'walk') show('connect');
  toast('Treadmill not found, stopped trying. It may be asleep.');
  render();
});
tm.addEventListener('state', ({ detail: { state } }) => {
  if (state !== 'connected') {
    tm.remote.reset();
    if (goalRunner.goal?.stop && tm.wanted) toast("Goal ended: connection lost. OpenPad won't stop the belt.");
    endPlan('link');
  }
  if (state === 'connected') {
    $('banner').hidden = true;
    if (ui.view === 'connect') show('walk');
  } else if (state === 'disconnected') {
    if (ui.speed > 0 && tm.wanted) {
      $('banner-title').textContent = 'Connection lost';
      $('banner-text').textContent = 'The belt may still be moving. Use the remote or the treadmill’s button to stop it.';
      $('banner-sub').hidden = false;
      $('banner').hidden = false;
    }
    if (!tm.wanted && ui.view === 'walk') show('connect');
  }
  render();
});

tm.addEventListener('data', ({ detail: d }) => {
  Object.assign(ui.reading, d);
  if (d.speed != null) {
    ui.speed = d.speed;
    if (d.speed === 0) stoppingUntil = 0;
    if (Date.now() >= stoppingUntil) tm.remote.onSpeed(d.speed);
    if (Date.now() - ui.touchedAt > 2000) ui.target = d.speed > 0 ? d.speed : ui.target;
  }
  const before = tracker.current;
  const wasHeld = tracker.held;
  tracker.update(ui.reading);
  if (wasHeld && !tracker.held) log.add('session.resume');
  syncWalk();
  if (!before && tracker.current) { ui.lastSummary = null; holdWake(); }
  render();
});

tm.addEventListener('status', ({ detail: ev }) => {
  if (ev.type === 'stopped' || ev.type === 'paused') { ui.startedAt = 0; tm.remote.reset(); }
  if (ev.type === 'started') { ui.startedAt = Date.now(); stoppingUntil = 0; tm.remote.started(); }
  if (ev.type === 'targetSpeed') {
    const press = tm.remote.onTarget(ev.speed);
    if (press) endPlan('remote', true);
    const fix = press && fineRemote && fineOk() && canFix() ? tm.remote.fineStep(press, unit, tm.range) : null;
    if (fix != null) setTarget(fix, { now: true });
    else if (press || Date.now() - ui.touchedAt > 2000) ui.target = ev.speed;
  }
  render();
});

// ---------- fine remote steps ----------
// Each remote press becomes a 0.1 step instead of the treadmill's 0.5 mph.
let fineRemote = localStorage.getItem('openpad.fineRemote') === '1';
/** Only correct a remote press while walking: never while starting, stopping or just after STOP. */
const canFix = () => ui.speed > 0 && Date.now() - ui.startedAt >= 6000 && Date.now() >= stoppingUntil &&
  Date.now() >= stopHoldUntil && !stopping;
const fineOk = () => fineSupported(tm.device?.name);
function renderFine() {
  const big = unit === 'mph' ? '0.5 mph' : '0.8 km/h';
  const small = '0.1 ' + speedLabel(unit);
  $('fine-row').hidden = !fineOk();
  if (!fineOk()) {
    $('fine-hint').textContent = `Each press of the treadmill's remote changes speed by ${big}, as set in its firmware. Smaller steps aren't offered: this treadmill puts its own step back when OpenPad changes it.`;
    return;
  }
  document.querySelectorAll('#fine-row [data-fine]').forEach((b) => {
    const on = b.dataset.fine === '1';
    b.textContent = on ? `Fine · ${small}` : `Normal · ${big}`;
    b.classList.toggle('sel', on === fineRemote);
  });
  $('fine-hint').textContent = fineRemote
    ? `Each press of the treadmill's remote changes speed by ${small} while OpenPad is connected. The belt may head for the bigger step for a moment before it settles. If presses still jump by ${big}, your treadmill doesn't report them and this can't work.`
    : `Each press of the treadmill's remote changes speed by ${big}, as set in its firmware. Fine turns each press into ${small} while OpenPad is connected.`;
}
document.querySelectorAll('#fine-row [data-fine]').forEach((b) => b.addEventListener('click', () => {
  fineRemote = b.dataset.fine === '1';
  localStorage.setItem('openpad.fineRemote', fineRemote ? '1' : '0');
  log.add('remote.fine.setting', { on: fineRemote });
  renderFine();
}));

// ---------- controls ----------
$('b-connect').addEventListener('click', async () => {
  buzz();
  try { await tm.pick(); } catch (e) {
    if (e.name !== 'NotFoundError') toast(e.message.length < 80 ? e.message : "Couldn't connect");
  }
});

$('b-main').addEventListener('click', async () => {
  buzz();
  if (running()) return emergencyStop();
  stopHoldUntil = 0;
  ui.startedAt = Date.now();
  render();
  try {
    await tm.start();
    if (tm.range) { ui.target = tm.range.min; await tm.setSpeed(tm.range.min); }
  } catch (e) {
    ui.startedAt = 0; render();
    toast(e.message === 'not supported' ? "Treadmill didn't accept START. Use its button, then control speed here." : 'Start: ' + e.message);
  }
});

function nudge(dir) {
  buzz();
  setTarget(stepSpeed(ui.target ?? (ui.speed || range().min), dir, unit, tm.range));
}
$('b-up').addEventListener('click', () => nudge(+1));
$('b-down').addEventListener('click', () => nudge(-1));
$('b-banner').addEventListener('click', () => ($('banner').hidden = true));

// ---------- history ----------
async function renderHistory() {
  let sessions = [];
  try { sessions = await store.all(); } catch (e) { log.add('store.error', { msg: e.message }); }
  const fmt = (t) => (t.count ? `${fmtDist(t.distance)} ${distLabel(unit)} · ${fmtTime(t.seconds)}` : '–');
  $('t-day').textContent = fmt(totals(sessions, startOfDay(Date.now())));
  $('t-week').textContent = fmt(totals(sessions, startOfWeek(Date.now())));
  $('empty').hidden = sessions.length > 0;
  $('b-csv').disabled = !sessions.length;
  const list = $('list');
  list.replaceChildren(...sessions.map((s) => {
    const li = document.createElement('li');
    const when = document.createElement('div');
    when.className = 'when';
    when.textContent = new Date(s.start).toLocaleString([], { weekday: 'short', month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' });
    const sub = document.createElement('small');
    sub.textContent = `${fmtDist(s.distance)} ${distLabel(unit)} · ${fmtTime(s.seconds)} · ${fmtSpeed(s.avgSpeed)} ${speedLabel(unit)} avg${s.steps != null ? ` · ${s.steps.toLocaleString()} steps` : ''}${s.energy != null ? ` · ${s.energy} kcal` : ''}`;
    when.append(sub);
    const del = document.createElement('button');
    del.className = 'del'; del.textContent = '✕'; del.setAttribute('aria-label', 'Delete walk');
    del.addEventListener('click', async () => {
      if (!confirm('Delete this walk?')) return;
      await store.remove(s.start); renderHistory();
    });
    li.append(when, del);
    return li;
  }));
}

function download(name, text, type) {
  const a = document.createElement('a');
  a.href = URL.createObjectURL(new Blob([text], { type }));
  a.download = name;
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 1000);
}
$('b-csv').addEventListener('click', async () => download(`openpad-${new Date().toISOString().slice(0, 10)}.csv`, toCSV(await store.all()), 'text/csv'));

// ---------- settings ----------
function renderSettings() {
  $('ver').textContent = VERSION;
  renderFine();
  $('b-listen').textContent = tm.listenPrivate ? 'Listening to private channel: ON' : 'Listen to private channel: OFF';
  $('b-listen').classList.toggle('sel', tm.listenPrivate);
  $('log-view').textContent = log.text() || '(empty)';
  const r = tm.range;
  $('dev-info').textContent = tm.state === 'connected'
    ? `${tm.device?.name || 'Treadmill'}${r ? ` · ${fmtSpeed(r.min)}–${fmtSpeed(r.max)} ${speedLabel(unit)}` : ''}`
    : 'Not connected.';
  $('b-disconnect').disabled = tm.state === 'disconnected' && !tm.wanted;
}
$('b-log-copy').addEventListener('click', async () => {
  try { await navigator.clipboard.writeText(log.text()); toast('Log copied'); } catch { toast("Couldn't copy"); }
});
$('b-log-dl').addEventListener('click', () => download('openpad-log.txt', log.text(), 'text/plain'));
$('b-log-clear').addEventListener('click', () => { log.clear(); renderSettings(); });
$('b-listen').addEventListener('click', () => {
  tm.listenPrivate = !tm.listenPrivate;
  localStorage.setItem('openpad.listenPrivate', tm.listenPrivate ? '1' : '0');
  log.add('ks.listen', { on: tm.listenPrivate });
  renderSettings();
  toast(tm.listenPrivate ? 'On: reconnect to start listening' : 'Off');
});
$('b-disconnect').addEventListener('click', () => {
  if (running() && !confirm('The belt is moving. Disconnect anyway?')) return;
  tm.disconnect(); renderSettings();
});
addEventListener('pagehide', () => log.flush());

// ---------- boot ----------
if (!Treadmill.supported) {
  $('b-connect').disabled = true;
  $('connect-hint').hidden = true;
  $('no-bt').hidden = false;
  log.add('app.nobluetooth');
} else {
  tm.restore().catch(() => {});
}
render();
// Offline copy (sw.js, network first). After load, so it never delays first paint.
if ('serviceWorker' in navigator) {
  addEventListener('load', () => navigator.serviceWorker.register('sw.js').catch(() => {}));
}
