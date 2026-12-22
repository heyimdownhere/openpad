// Tells speed changes made on the treadmill itself (the physical remote) apart
// from OpenPad's own, and logs them. Pure: no Android types, so it runs in
// plain JVM unit tests. Mirrors web/js/remote.js.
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
package app.openpad.ble

import app.openpad.ftms.SpeedRange
import app.openpad.ftms.SpeedUnit
import app.openpad.ftms.stepSpeed
import app.openpad.log.AppLog
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Whether Fine remote steps can work on this treadmill. Not on the KingSmith C2S (tested
 * 2026-12-13, firmware V74.02.26): it accepts OpenPad's corrected speed, then 1–3.5 s later
 * puts its own big-step target back and keeps it. The demo simulates a C2S.
 */
fun fineSupported(name: String?, demo: Boolean = false) = !demo && name?.contains("C2S", ignoreCase = true) != true

class RemoteWatch(private val log: AppLog, private val now: () -> Long = System::currentTimeMillis) {
    /** A target the treadmill reported that OpenPad didn't ask for. [from] is null if the old target was unknown. */
    data class Press(val from: Double?, val to: Double)

    private class Sent(val from: Double?, val kmh: Double, val at: Long)

    /** The treadmill's target as far as OpenPad knows (km/h), or null when unknown. */
    var target: Double? = null
        private set

    /** Presses seen since the last [takeCount]. */
    var presses = 0
        private set

    private val sent = ArrayDeque<Sent>()
    private var quietUntil = 0L      // ignore belt speed until then (start-up, just after a command)
    private var lastSpeed: Double? = null
    private var lastGap: Double? = null
    private var drifting = false     // data path saw a change; wait for the belt to settle
    private val fixes = ArrayDeque<Long>() // recent fine-step corrections, to stop a tug of war
    private var fixesPaused = false

    /** OpenPad is sending this target (call before the command goes out, so its echo is recognised). */
    fun sent(kmh: Double) {
        val t = now()
        sent.addLast(Sent(target, kmh, t))
        while (sent.size > MAX_SENT || t - sent.first().at > ECHO_MS) sent.removeFirst()
        target = kmh
        lastGap = null; drifting = false
        quietUntil = max(quietUntil, t + QUIET_AFTER_SEND_MS)
    }

    /** That command was refused or never went out: the treadmill kept its old target. */
    fun failed(kmh: Double) {
        val s = sent.lastOrNull { it.kmh == kmh } ?: return
        sent.remove(s)
        if (target == kmh) target = s.from
    }

    /** The belt started (by anyone): its target is unknown until OpenPad sends one or the belt settles. */
    fun started() { reset(); quietUntil = now() + QUIET_AFTER_START_MS }

    /** The belt stopped, paused or is being stopped, or the link changed: forget the target. */
    fun reset() { target = null; lastSpeed = null; lastGap = null; drifting = false; fixes.clear(); fixesPaused = false }

    /** True if [kmh] is OpenPad's own doing: one of its recent targets, or a step on the way to one. */
    fun fromApp(kmh: Double): Boolean {
        val t = now()
        return sent.any { s ->
            t - s.at <= ECHO_MS && (abs(kmh - s.kmh) < TOL ||
                (s.from != null && kmh >= min(s.from, s.kmh) - TOL && kmh <= max(s.from, s.kmh) + TOL))
        }
    }

    /** A "target speed changed" status event. Returns the press if the remote (not OpenPad) made it. */
    fun onTarget(kmh: Double): Press? {
        if (kmh <= 0 || fromApp(kmh)) return null
        val from = target
        val counted = drifting // the data path already counted this change
        target = kmh
        lastGap = null; drifting = false
        if (from != null && abs(kmh - from) < TOL) return null // same target reported again
        if (!counted) presses++
        log.add("remote.press", "src" to "status", "from" to (from ?: "?"), "to" to kmh)
        return Press(from, kmh)
    }

    /** A Treadmill Data speed reading. Only logs; never asks for a correction. */
    fun onSpeed(kmh: Double) {
        if (kmh <= 0) { reset(); return }
        val prev = lastSpeed
        lastSpeed = kmh
        val steady = prev != null && abs(kmh - prev) < TOL
        val t = target
        if (t == null || drifting) {
            // Adopt the belt's speed as the target once it holds steady.
            if (steady) { target = kmh; drifting = false; lastGap = 0.0 }
            return
        }
        val gap = abs(kmh - t)
        val prevGap = lastGap
        lastGap = gap
        if (now() < quietUntil || prevGap == null) return
        if (gap >= DRIFT && gap > prevGap + TOL / 2) {
            drifting = true
            presses++
            log.add("remote.press", "src" to "data", "from" to t, "dir" to if (kmh > t) "up" else "down")
        }
    }

    /**
     * Fine remote steps: the speed to send instead of [p]'s big step, i.e. one
     * small step (0.1 [unit]) from the previous target in the same direction.
     * Null when there's nothing to fix: unknown previous target, a step that is
     * already small, or more than [MAX_FIXES] fixes in [FIX_WINDOW_MS] (then it
     * stays off until [reset], so it can never fight the treadmill for long).
     * The caller sends the result through the normal set-speed path, so its
     * echo is recognised as OpenPad's own.
     */
    fun fineStep(p: Press, unit: SpeedUnit, range: SpeedRange?): Double? {
        val from = p.from ?: return null
        val dir = if (p.to > from) 1 else -1
        val to = stepSpeed(from, dir, unit, range)
        if (abs(p.to - from) <= abs(to - from) + TOL) return null
        val t = now()
        while (fixes.isNotEmpty() && t - fixes.first() > FIX_WINDOW_MS) fixes.removeFirst()
        if (fixesPaused || fixes.size >= MAX_FIXES) {
            if (!fixesPaused) log.add("remote.fine.paused", "fixes" to fixes.size)
            fixesPaused = true
            return null
        }
        fixes.addLast(t)
        log.add("remote.fine", "from" to p.to, "to" to to)
        return to
    }

    /** Presses since the last call (for the per-walk summary), and start counting again. */
    fun takeCount(): Int = presses.also { presses = 0 }

    companion object {
        const val TOL = 0.05                  // km/h: same speed (the device step is 0.1)
        const val DRIFT = 0.3                 // km/h off target before the data path calls it a change
        const val ECHO_MS = 5000L             // a status event this soon after a command can be its echo
        const val QUIET_AFTER_SEND_MS = 3000L
        const val QUIET_AFTER_START_MS = 6000L
        const val MAX_FIXES = 8
        const val FIX_WINDOW_MS = 10_000L
        private const val MAX_SENT = 8
    }
}
