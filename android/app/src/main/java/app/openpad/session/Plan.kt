// Hands-free walks: a few built-in speed plans that OpenPad runs itself (the
// C2S has no auto mode). Each part of a plan walks at one of your three
// presets (easy / steady / brisk), so plans follow your own speeds.
// Pure logic, no Android: the controller ticks it. Mirrors web/js/plan.js.
package app.openpad.session

/** One part of a plan: walk at preset [preset] (0 easy, 1 steady, 2 brisk) for [seconds]. */
data class Part(val preset: Int, val seconds: Int)

/** [about] says what the plan does, in words (speeds come from the presets). */
data class Plan(val id: String, val name: String, val about: String, val parts: List<Part>) {
    val seconds get() = parts.sumOf { it.seconds }
}

val PART_NAMES = listOf("Easy", "Steady", "Brisk")

private fun min(n: Int) = n * 60

/** The built-in plans. Kept short on purpose: pick one, walk, done. */
val PLANS: List<Plan> = listOf(
    Plan("steady30", "Warm-up, steady, cool-down", "5 min easy · 20 min steady · 5 min easy", listOf(Part(0, min(5)), Part(1, min(20)), Part(0, min(5)))),
    Plan("intervals30", "Intervals", "5 min easy · 5 × (3 min steady, 1 min brisk) · 5 min easy", listOf(Part(0, min(5))) +
        List(5) { listOf(Part(1, min(3)), Part(2, min(1))) }.flatten() + listOf(Part(0, min(5)))),
    Plan("steady60", "Long walk", "5 min easy · 50 min steady · 5 min easy", listOf(Part(0, min(5)), Part(1, min(50)), Part(0, min(5)))),
)

/** Where a running plan is: the current part, time left in it and in the whole plan. */
data class PlanPos(val index: Int, val part: Part, val partLeft: Int, val totalLeft: Int, val next: Part?)

/** The position [elapsed] seconds into the plan, or null once it's over. */
fun Plan.at(elapsed: Int): PlanPos? {
    if (elapsed < 0) return at(0)
    var t = 0
    parts.forEachIndexed { i, p ->
        if (elapsed < t + p.seconds) return PlanPos(i, p, t + p.seconds - elapsed, seconds - elapsed, parts.getOrNull(i + 1))
        t += p.seconds
    }
    return null
}

/**
 * Runs one plan against a clock (ms). [tick] says when the speed should change
 * or the plan has finished; anything else (STOP, − / +, the rail, a preset, a
 * remote press, link loss) ends it through [end].
 */
class PlanRunner {
    sealed class Event {
        data class Next(val pos: PlanPos) : Event()
        object Done : Event()
    }

    var plan: Plan? = null
        private set
    private var startMs = 0L
    private var index = -1
    val active get() = plan != null

    /** Start [p] now; returns its first part. */
    fun start(p: Plan, now: Long): PlanPos {
        plan = p; startMs = now; index = 0
        return p.at(0)!!
    }

    fun position(now: Long): PlanPos? = plan?.at(((now - startMs) / 1000).toInt())

    /** Call about once a second. A Next when a new part begins, Done when the plan is over (it's ended then). */
    fun tick(now: Long): Event? {
        if (plan == null) return null
        val pos = position(now) ?: return Event.Done.also { end() }
        if (pos.index == index) return null
        index = pos.index
        return Event.Next(pos)
    }

    /** Stop following the plan. Returns the plan that was running, if any. */
    fun end(): Plan? = plan.also { plan = null; index = -1 }
}
