// Display units. The treadmill speaks km/h; speeds are converted only for display.
import { clampSpeed, DEFAULT_RANGE } from './parse.js';

export const KM_PER_MI = 1.609344;

export const speedIn = (kmh, unit) => (unit === 'mph' ? (kmh ?? 0) / KM_PER_MI : kmh ?? 0);
export const fromSpeed = (v, unit) => (unit === 'mph' ? v * KM_PER_MI : v);
export const distIn = (m, unit) => (m || 0) / (unit === 'mph' ? 1609.344 : 1000);
export const speedLabel = (unit) => (unit === 'mph' ? 'mph' : 'km/h');
export const distLabel = (unit) => (unit === 'mph' ? 'mi' : 'km');

/** One step (0.1 mph or 0.1 km/h) as the treadmill accepts it: at least one device step, so taps never get stuck on rounding. */
export function stepSpeed(kmh, dir, unit, range) {
  const r = range || DEFAULT_RANGE;
  if (unit !== 'mph') return clampSpeed(kmh + dir * r.step, r);
  const shown = Math.round(speedIn(kmh, 'mph') * 10) / 10;
  let next = clampSpeed(fromSpeed(shown + dir * 0.1, 'mph'), r);
  if (next === clampSpeed(kmh, r)) next = clampSpeed(kmh + dir * r.step, r);
  return next;
}
