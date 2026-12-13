// Hands-free walks: a few built-in speed plans that OpenPad runs itself (the
// C2S has no auto mode). Each part of a plan walks at one of your three
// presets (easy / steady / brisk), so plans follow your own speeds.
// Pure logic: app.js ticks it. Mirrors android/.../session/Plan.kt.

export const PART_NAMES = ['Easy', 'Steady', 'Brisk'];

const part = (preset, minutes) => ({ preset, seconds: minutes * 60 });
const intervals = Array.from({ length: 5 }, () => [part(1, 3), part(2, 1)]).flat();

/** The built-in plans. Kept short on purpose: pick one, walk, done. */
export const PLANS = [
  { id: 'steady30', name: 'Warm-up, steady, cool-down', about: '5 min easy · 20 min steady · 5 min easy', parts: [part(0, 5), part(1, 20), part(0, 5)] },
  { id: 'intervals30', name: 'Intervals', about: '5 min easy · 5 × (3 min steady, 1 min brisk) · 5 min easy', parts: [part(0, 5), ...intervals, part(0, 5)] },
  { id: 'steady60', name: 'Long walk', about: '5 min easy · 50 min steady · 5 min easy', parts: [part(0, 5), part(1, 50), part(0, 5)] },
];

export const planSeconds = (plan) => plan.parts.reduce((a, p) => a + p.seconds, 0);

/** The position `elapsed` seconds into the plan, or null once it's over. */
export function planAt(plan, elapsed) {
  elapsed = Math.max(0, elapsed);
  const total = planSeconds(plan);
  let t = 0;
  for (let i = 0; i < plan.parts.length; i++) {
    const p = plan.parts[i];
    if (elapsed < t + p.seconds) {
      return { index: i, part: p, partLeft: t + p.seconds - elapsed, totalLeft: total - elapsed, next: plan.parts[i + 1] ?? null };
    }
    t += p.seconds;
  }
  return null;
}

/**
 * Runs one plan against a clock (ms). tick() says when the speed should change
 * ({ next: pos }) or the plan has finished ({ done: true }); anything else
 * (STOP, − / +, the rail, a preset, a remote press, link loss) ends it with end().
 */
export class PlanRunner {
  plan = null;
  #start = 0;
  #index = -1;
  get active() { return this.plan != null; }

  /** Start `plan` now; returns its first part's position. */
  start(plan, now) {
    this.plan = plan; this.#start = now; this.#index = 0;
    return planAt(plan, 0);
  }

  position(now) { return this.plan ? planAt(this.plan, Math.floor((now - this.#start) / 1000)) : null; }

  /** Call about once a second. */
  tick(now) {
    if (!this.plan) return null;
    const pos = this.position(now);
    if (!pos) { this.end(); return { done: true }; }
    if (pos.index === this.#index) return null;
    this.#index = pos.index;
    return { next: pos };
  }

  /** Stop following the plan. Returns the plan that was running, if any. */
  end() {
    const p = this.plan;
    this.plan = null; this.#index = -1;
    return p;
  }
}
