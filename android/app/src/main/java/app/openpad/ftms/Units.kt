// Display units. The treadmill always speaks km/h (FTMS), so speeds are
// stored and sent in km/h and only converted for display. Mirrors web/js/units.js.
package app.openpad.ftms

enum class SpeedUnit(val speed: String, val dist: String) {
    MPH("mph", "mi"), KMH("km/h", "km");
}

const val KM_PER_MI = 1.609344

fun speedIn(kmh: Double?, u: SpeedUnit) = (kmh ?: 0.0).let { if (u == SpeedUnit.MPH) it / KM_PER_MI else it }
fun fromSpeed(v: Double, u: SpeedUnit) = if (u == SpeedUnit.MPH) v * KM_PER_MI else v
fun distIn(m: Int?, u: SpeedUnit) = (m ?: 0) / if (u == SpeedUnit.MPH) 1609.344 else 1000.0

fun fmtSpeed(kmh: Double?, u: SpeedUnit) = "%.1f".format(speedIn(kmh, u))
fun fmtDist(m: Int?, u: SpeedUnit) = "%.2f".format(distIn(m, u))

fun fmtTime(seconds: Int?): String {
    val s = maxOf(0, seconds ?: 0)
    val h = s / 3600; val m = (s % 3600) / 60; val x = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, x) else "%d:%02d".format(m, x)
}

/**
 * Speeds to mark on the speed rail, in the display unit: every 0.5 mph or every
 * 1 km/h that falls inside the treadmill's range (1, 1.5 … 4 mph on a C2S).
 */
fun railMarks(range: SpeedRange, u: SpeedUnit): List<Double> {
    val every = if (u == SpeedUnit.MPH) 0.5 else 1.0
    // Allow half a display step of slack: the C2S tops out at 6.4 km/h, which shows as 4.0 mph.
    val lo = speedIn(range.min, u) - 0.05
    val hi = speedIn(range.max, u) + 0.05
    var v = kotlin.math.ceil(lo / every) * every
    return buildList { while (v <= hi) { add(Math.round(v * 10) / 10.0); v += every } }
}

/**
 * One step up/down in the user's unit (0.1 mph or 0.1 km/h), snapped to what
 * the treadmill accepts. Always moves at least one device step so repeated
 * taps never get stuck on a rounding boundary.
 */
fun stepSpeed(kmh: Double, dir: Int, u: SpeedUnit, range: SpeedRange?): Double {
    val r = range ?: SpeedRange.DEFAULT
    if (u != SpeedUnit.MPH) return clampSpeed(kmh + dir * r.step, r)
    val shown = roundHalfUp(speedIn(kmh, SpeedUnit.MPH) * 10) / 10
    var next = clampSpeed(fromSpeed(shown + dir * 0.1, SpeedUnit.MPH), r)
    if (next == clampSpeed(kmh, r)) next = clampSpeed(kmh + dir * r.step, r)
    return next
}

/** Minutes per mile (or km) at this speed, as m:ss; a dash when stopped. */
fun fmtPace(kmh: Double?, u: SpeedUnit): String {
    val v = speedIn(kmh, u)
    if (v < 0.1) return "–"
    val s = Math.round(3600 / v).toInt()
    return if (s >= 6000) "99:59" else "%d:%02d".format(s / 60, s % 60)
}
