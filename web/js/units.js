// Display units. The treadmill always speaks km/h (FTMS), so speeds are
// stored and sent in km/h and only converted for display.
import { clampSpeed } from './parse.js';

export const KM_PER_MI = 1.609344;

export const speedIn = (kmh, unit) => (unit === 'mph' ? (kmh ?? 0) / KM_PER_MI : kmh ?? 0);
export const fromSpeed = (v, unit) => (unit === 'mph' ? v * KM_PER_MI : v);
export const distIn = (m, unit) => (m || 0) / (unit === 'mph' ? 1609.344 : 1000);
export const speedLabel = (unit) => (unit === 'mph' ? 'mph' : 'km/h');
export const distLabel = (unit) => (unit === 'mph' ? 'mi' : 'km');

/**
 * One step up/down in the user's unit (0.1 mph or 0.1 km/h), snapped to what
 * the treadmill accepts. Always moves at least one device step so repeated
 * taps never get stuck on a rounding boundary.
 */
export function stepSpeed(kmh, dir, unit, range) {
  const r = range || { min: 0.5, max: 6, step: 0.1 };
  if (unit !== 'mph') return clampSpeed(kmh + dir * r.step, r);
  const shown = Math.round(speedIn(kmh, 'mph') * 10) / 10;
  let next = clampSpeed(fromSpeed(shown + dir * 0.1, 'mph'), r);
  if (next === clampSpeed(kmh, r)) next = clampSpeed(kmh + dir * r.step, r);
  return next;
}
