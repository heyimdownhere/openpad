// Tells speed changes made on the treadmill itself (the physical remote) apart
// from OpenPad's own, and logs them. Pure: no Bluetooth or DOM, unit-tested.
// Mirrors android/.../ble/RemoteWatch.kt.
//
// Two ways a remote press can show up, and both are watched because the C2S
// hasn't been seen doing either yet:
//  1. Fitness Machine Status "target speed changed" (0x2ADA 05 lo hi) with a
//     value OpenPad didn't send: logged as src=status. Exact and immediate.
//  2. Treadmill Data speed moving away from OpenPad's target while OpenPad
//     sent nothing: logged as src=data. Only ever logged, never acted on, so a
//     remote STOP or a slow belt can't trigger anything.
// With "fine remote steps" on, a status-path press is turned into one small
// step (0.1 mph or 0.1 km/h) from the previous target: see fineStep.
// Speeds are km/h, as the treadmill sends them. The log gets device events
// only: direction, speeds and counts, never anything personal.

import { stepSpeed } from './units.js';

export const TOL = 0.05; // km/h: same speed (the device step is 0.1)
export const DRIFT = 0.3; // km/h off target before the data path calls it a change
export const ECHO_MS = 5000; // a status event this soon after a command can be its echo
const QUIET_AFTER_SEND_MS = 3000;
const QUIET_AFTER_START_MS = 6000;
const MAX_SENT = 8;
export const MAX_FIXES = 8;
export const FIX_WINDOW_MS = 10000;

/**
 * Whether Fine remote steps can work on this treadmill. Not on the KingSmith C2S (tested
 * 2026-12-13, firmware V74.02.26): it accepts OpenPad's corrected speed, then 1–3.5 s later
 * puts its own big-step target back and keeps it. Mirrors fineSupported in RemoteWatch.kt.
 */
export const fineSupported = (name) => !/C2S/i.test(name ?? '');

export class RemoteWatch {
  constructor(log, now = () => Date.now()) {
    this.log = log;
    this.now = now;
    this.target = null; // the treadmill's target as far as OpenPad knows (km/h)
    this.presses = 0; // since the last takeCount()
    this.sentList = []; // { from, kmh, at }
    this.quietUntil = 0; // ignore belt speed until then (start-up, just after a command)
    this.lastSpeed = null;
    this.lastGap = null;
    this.drifting = false; // data path saw a change; wait for the belt to settle
    this.fixes = []; // recent fine-step corrections, to stop a tug of war
    this.fixesPaused = false;
  }

  /** OpenPad is sending this target (call before the command goes out, so its echo is recognised). */
  sent(kmh) {
    const t = this.now();
    this.sentList.push({ from: this.target, kmh, at: t });
    while (this.sentList.length > MAX_SENT || t - this.sentList[0].at > ECHO_MS) this.sentList.shift();
    this.target = kmh;
    this.lastGap = null; this.drifting = false;
    this.quietUntil = Math.max(this.quietUntil, t + QUIET_AFTER_SEND_MS);
  }

  /** That command was refused or never went out: the treadmill kept its old target. */
  failed(kmh) {
    const i = this.sentList.findLastIndex((s) => s.kmh === kmh);
    if (i < 0) return;
    const [s] = this.sentList.splice(i, 1);
    if (this.target === kmh) this.target = s.from;
  }

  /** The belt started (by anyone): its target is unknown until OpenPad sends one or the belt settles. */
  started() { this.reset(); this.quietUntil = this.now() + QUIET_AFTER_START_MS; }

  /** The belt stopped, paused or is being stopped, or the link changed: forget the target. */
  reset() {
    this.target = null; this.lastSpeed = null; this.lastGap = null; this.drifting = false;
    this.fixes = []; this.fixesPaused = false;
  }

  /** True if kmh is OpenPad's own doing: one of its recent targets, or a step on the way to one. */
  fromApp(kmh) {
    const t = this.now();
    return this.sentList.some((s) => t - s.at <= ECHO_MS && (Math.abs(kmh - s.kmh) < TOL ||
      (s.from != null && kmh >= Math.min(s.from, s.kmh) - TOL && kmh <= Math.max(s.from, s.kmh) + TOL)));
  }

  /** A "target speed changed" status event. Returns { from, to } if the remote (not OpenPad) made it. */
  onTarget(kmh) {
    if (!(kmh > 0) || this.fromApp(kmh)) return null;
    const from = this.target;
    const counted = this.drifting; // the data path already counted this change
    this.target = kmh;
    this.lastGap = null; this.drifting = false;
    if (from != null && Math.abs(kmh - from) < TOL) return null; // same target reported again
    if (!counted) this.presses++;
    this.log.add('remote.press', { src: 'status', from: from ?? '?', to: kmh });
    return { from, to: kmh };
  }

  /** A Treadmill Data speed reading. Only logs; never asks for a correction. */
  onSpeed(kmh) {
    if (!(kmh > 0)) return this.reset();
    const prev = this.lastSpeed;
    this.lastSpeed = kmh;
    const steady = prev != null && Math.abs(kmh - prev) < TOL;
    const t = this.target;
    if (t == null || this.drifting) {
      // Adopt the belt's speed as the target once it holds steady.
      if (steady) { this.target = kmh; this.drifting = false; this.lastGap = 0; }
      return;
    }
    const gap = Math.abs(kmh - t);
    const prevGap = this.lastGap;
    this.lastGap = gap;
    if (this.now() < this.quietUntil || prevGap == null) return;
    if (gap >= DRIFT && gap > prevGap + TOL / 2) {
      this.drifting = true;
      this.presses++;
      this.log.add('remote.press', { src: 'data', from: t, dir: kmh > t ? 'up' : 'down' });
    }
  }

  /**
   * Fine remote steps: the speed to send instead of the press's big step, i.e.
   * one small step (0.1 mph or km/h) from the previous target in the same
   * direction. Null when there's nothing to fix: unknown previous target, a
   * step that is already small, or more than MAX_FIXES fixes in FIX_WINDOW_MS
   * (then it stays off until reset(), so it can never fight the treadmill for
   * long). The caller sends the result through tm.setSpeed, so its echo is
   * recognised as OpenPad's own.
   */
  fineStep({ from, to }, unit, range) {
    if (from == null) return null;
    const dir = to > from ? 1 : -1;
    const fix = stepSpeed(from, dir, unit, range);
    if (Math.abs(to - from) <= Math.abs(fix - from) + TOL) return null;
    const t = this.now();
    this.fixes = this.fixes.filter((at) => t - at <= FIX_WINDOW_MS);
    if (this.fixesPaused || this.fixes.length >= MAX_FIXES) {
      if (!this.fixesPaused) this.log.add('remote.fine.paused', { fixes: this.fixes.length });
      this.fixesPaused = true;
      return null;
    }
    this.fixes.push(t);
    this.log.add('remote.fine', { from: to, to: fix });
    return fix;
  }

  /** Presses since the last call (for the per-walk summary), and start counting again. */
  takeCount() { const n = this.presses; this.presses = 0; return n; }
}
