// A goal for one walk: walk a distance, or walk until today's step goal is
// reached. At the goal the belt stops, or OpenPad only tells you.
// A goal never sets a speed: it only watches the walk.
// Pure logic, no Android: the controller ticks it. Mirrors web/js/goal.js.
package app.openpad.session

import app.openpad.ftms.KM_PER_MI
import app.openpad.ftms.SpeedUnit

enum class GoalKind { DISTANCE, STEPS }

/** [amount]: metres for the whole walk, or steps for the whole day. [stop]: stop the belt there, or only say so. */
data class Goal(val kind: GoalKind, val amount: Int, val stop: Boolean)

/** The walk so far. [steps] is null while the treadmill hasn't reported any. */
data class WalkNow(val distance: Int = 0, val steps: Int? = null, val seconds: Int = 0, val stepsToday: Int = 0)

/** What's [left] (metres or steps), and 0..1 of the way there. */
data class GoalPos(val left: Int, val progress: Float)

/** Walking this long without a step count means the treadmill doesn't send one. */
private const val NO_STEPS_AFTER_S = 30

/**
 * Watches one goal. [tick] says when it's reached; anything else (STOP, − / +,
 * the rail, a preset, a remote press, link loss) ends it through [end].
 */
class GoalRunner {
    enum class Event { REACHED, NO_STEPS }

    var goal: Goal? = null
        private set
    private var from = WalkNow()
    val active get() = goal != null

    /** Start watching [g]. False (and nothing starts) if the walk is already there. */
    fun start(g: Goal, w: WalkNow): Boolean {
        end()
        from = w
        if (left(g, w) <= 0) return false
        goal = g
        return true
    }

    fun position(w: WalkNow): GoalPos? = goal?.let { g ->
        val left = maxOf(0, left(g, w))
        GoalPos(left, (1f - left.toFloat() / g.amount).coerceIn(0f, 1f))
    }

    /** Call about once a second. The goal is over once this returns something. */
    fun tick(w: WalkNow): Event? {
        val g = goal ?: return null
        val ev = when {
            left(g, w) <= 0 -> Event.REACHED
            g.kind == GoalKind.STEPS && w.steps == null && w.seconds - from.seconds >= NO_STEPS_AFTER_S -> Event.NO_STEPS
            else -> return null
        }
        end()
        return ev
    }

    /** Stop watching. Returns the goal that was set, if any. */
    fun end(): Goal? = goal.also { goal = null }

    private fun left(g: Goal, w: WalkNow): Int = when (g.kind) {
        GoalKind.DISTANCE -> g.amount - w.distance
        // Today's total can drop back (midnight, Health Connect catching up). The steps of this
        // walk can't, so what was left at the start always runs out and the belt always stops.
        GoalKind.STEPS -> minOf(g.amount - w.stepsToday, g.amount - from.stepsToday - ((w.steps ?: 0) - (from.steps ?: 0)))
    }
}

private const val STEP = 0.5
private const val MAX_STEPS = 40 // 20 miles or km

private fun metersPer(u: SpeedUnit) = if (u == SpeedUnit.MPH) KM_PER_MI * 1000 else 1000.0

/** [m] metres as the nearest half mile (or km) that can be picked, moved by [dir] halves. */
fun goalDistance(m: Int, dir: Int, u: SpeedUnit): Int {
    val halves = Math.round(m / metersPer(u) / STEP).toInt() + dir
    return Math.round(halves.coerceIn(1, MAX_STEPS) * STEP * metersPer(u)).toInt()
}

/** One mile. */
const val DEFAULT_GOAL_M = 1609
