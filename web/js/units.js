// The treadmill speaks km/h and metres; people here read mph and miles.
import { clampSpeed, DEFAULT_RANGE } from './parse.js';

const KM_PER_MI = 1.609344;
export const toMph = (kmh) => kmh / KM_PER_MI;
export const toKmh = (mph) => mph * KM_PER_MI;
export const toMiles = (metres) => metres / 1000 / KM_PER_MI;

/** One 0.1 mph step as the treadmill accepts it: at least one device step, so taps never get stuck on rounding. */
export function stepSpeed(kmh, dir, range) {
  const r = range || DEFAULT_RANGE;
  const shown = Math.round(toMph(kmh) * 10) / 10;
  const next = clampSpeed(toKmh(shown + dir * 0.1), r);
  return next === clampSpeed(kmh, r) ? clampSpeed(kmh + dir * r.step, r) : next;
}
