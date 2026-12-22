// A goal for one walk: walk a distance, or walk until today's step goal is
// reached. At the goal the belt stops, or OpenPad only tells you.
// A goal never sets a speed: it only watches the walk.
// Pure logic: app.js ticks it. Mirrors android/.../session/Goal.kt.
// (The web app has no daily step goal, so its screen only offers distance.)
import { KM_PER_MI } from './units.js';

/** Walking this long without a step count means the treadmill doesn't send one. */
const NO_STEPS_AFTER_S = 30;

/**
 * Watches one goal: { kind: 'distance' | 'steps', amount, stop }. amount is metres
 * for the whole walk, or steps for the whole day. The walk so far is
 * { distance, steps, seconds, stepsToday }; steps is null while the treadmill
 * hasn't reported any. tick() says when it's reached; anything else (STOP, − / +,
 * the rail, a preset, a remote press, link loss) ends it with end().
 */
export class GoalRunner {
  goal = null;
  #from = {};
  get active() { return this.goal != null; }

  /** Start watching. False (and nothing starts) if the walk is already there. */
  start(goal, walk) {
    this.end();
    this.#from = { ...walk };
    if (this.#left(goal, walk) <= 0) return false;
    this.goal = goal;
    return true;
  }

  /** What's left (metres or steps), and 0..1 of the way there. */
  position(walk) {
    if (!this.goal) return null;
    const left = Math.max(0, this.#left(this.goal, walk));
    return { left, progress: Math.min(1, Math.max(0, 1 - left / this.goal.amount)) };
  }

  /** Call about once a second: 'reached', 'noSteps' or null. The goal is over once this returns something. */
  tick(walk) {
    const g = this.goal;
    if (!g) return null;
    let ev = null;
    if (this.#left(g, walk) <= 0) ev = 'reached';
    else if (g.kind === 'steps' && walk.steps == null && walk.seconds - this.#from.seconds >= NO_STEPS_AFTER_S) ev = 'noSteps';
    if (ev) this.end();
    return ev;
  }

  /** Stop watching. Returns the goal that was set, if any. */
  end() {
    const g = this.goal;
    this.goal = null;
    return g;
  }

  #left(g, w) {
    if (g.kind === 'distance') return g.amount - w.distance;
    // Today's total can drop back (midnight, Health Connect catching up). The steps of this
    // walk can't, so what was left at the start always runs out and the belt always stops.
    return Math.min(g.amount - w.stepsToday, g.amount - this.#from.stepsToday - ((w.steps ?? 0) - (this.#from.steps ?? 0)));
  }
}

const STEP = 0.5;
const MAX_STEPS = 40; // 20 miles or km
const metersPer = (unit) => (unit === 'mph' ? KM_PER_MI * 1000 : 1000);

/** m metres as the nearest half mile (or km) that can be picked, moved by dir halves. */
export function goalDistance(m, dir, unit) {
  const halves = Math.round(m / metersPer(unit) / STEP) + dir;
  return Math.round(Math.min(MAX_STEPS, Math.max(1, halves)) * STEP * metersPer(unit));
}

/** One mile. */
export const DEFAULT_GOAL_M = 1609;
