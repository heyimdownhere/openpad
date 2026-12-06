// Turns the stream of treadmill readings into walking sessions.
// Pure logic with an injectable clock, so it is unit-testable.
//
// A session starts when the belt moves and ends after it has been stopped
// for `grace` ms (short pauses don't split a walk). Treadmill counters
// (distance, energy) may reset mid-walk; Counter handles that.

export const PAUSE_GRACE_MS = 60_000;
const MIN_SECONDS = 30;

class Counter {
  constructor() { this.total = 0; this.last = null; }
  push(raw) {
    if (raw == null) return;
    if (this.last != null) this.total += raw >= this.last ? raw - this.last : raw;
    this.last = raw;
  }
}

export class SessionTracker {
  constructor({ now = () => Date.now(), grace = PAUSE_GRACE_MS, onEnd = () => {} } = {}) {
    this.now = now; this.grace = grace; this.onEnd = onEnd;
    this.current = null;
  }

  /** Feed one parsed Treadmill Data reading. */
  update(d) {
    const t = this.now();
    const moving = (d.speed ?? 0) > 0;
    let s = this.current;

    if (!s) {
      if (!moving) return null;
      s = this.current = {
        start: t, lastTick: t, lastMoving: t, movingMs: 0, maxSpeed: 0,
        dist: new Counter(), energy: new Counter(), steps: new Counter(), integratedM: 0, hasDistance: false, hasEnergy: false, hasSteps: false,
        lastSpeed: 0,
      };
    }

    const dt = t - s.lastTick;
    if (s.lastSpeed > 0) {
      s.movingMs += dt;
      s.integratedM += (s.lastSpeed / 3.6) * (dt / 1000);
    }
    s.lastTick = t;
    if (d.speed != null) s.lastSpeed = d.speed;
    if (moving) { s.lastMoving = t; s.maxSpeed = Math.max(s.maxSpeed, d.speed); }
    if (d.distance != null) { s.hasDistance = true; s.dist.push(d.distance); }
    if (d.energy != null) { s.hasEnergy = true; s.energy.push(d.energy); }
    if (d.steps != null) { s.hasSteps = true; s.steps.push(d.steps); }

    if (!moving && t - s.lastMoving >= this.grace) return this.end();
    return this.summary();
  }

  /** Call periodically (and on disconnect) so a stopped walk still ends. */
  tick() {
    const s = this.current;
    if (s && s.lastSpeed === 0 && this.now() - s.lastMoving >= this.grace) return this.end();
    return null;
  }

  summary() {
    const s = this.current;
    if (!s) return null;
    const seconds = Math.round(s.movingMs / 1000);
    const distance = Math.round(s.hasDistance ? s.dist.total : s.integratedM);
    return {
      start: s.start,
      seconds,
      distance,
      energy: s.hasEnergy ? s.energy.total : null,
      steps: s.hasSteps ? s.steps.total : null,
      avgSpeed: seconds ? Math.round((distance / seconds) * 3.6 * 100) / 100 : 0,
      maxSpeed: s.maxSpeed,
    };
  }

  /** Finish the current session. Returns it if it was long enough to keep. */
  end() {
    const sum = this.summary();
    this.current = null;
    if (!sum || sum.seconds < MIN_SECONDS) return null;
    this.onEnd(sum);
    return sum;
  }
}
