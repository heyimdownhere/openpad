// Turns the stream of treadmill readings into walking sessions.
// Pure logic with an injectable clock. Mirrors web/js/session.js.
//
// A session starts when the belt moves and ends after it has been stopped
// for `grace` ms (short pauses don't split a walk). Treadmill counters
// (distance, energy, steps) may reset mid-walk; Counter handles that.
// A paused walk can be held: it then never saves on its own, and starting
// the belt again carries on the same walk.
package app.openpad.session

import app.openpad.ftms.round2

const val PAUSE_GRACE_MS = 60_000L
private const val MIN_SECONDS = 30

/** Latest known values, merged across packets. */
data class Reading(val speed: Double? = null, val distance: Int? = null, val energy: Int? = null, val steps: Int? = null)

data class Session(
    val start: Long,
    val seconds: Int,
    val distance: Int,
    val energy: Int?,
    val steps: Int?,
    val avgSpeed: Double,
    val maxSpeed: Double,
    /** Came from a CSV export: [start] is only right to the minute. */
    val approx: Boolean = false,
)

private class Counter {
    var total = 0; var last: Int? = null
    fun push(raw: Int?) {
        if (raw == null) return
        last?.let { total += if (raw >= it) raw - it else raw }
        last = raw
    }
}

class SessionTracker(
    private val now: () -> Long = System::currentTimeMillis,
    private val grace: Long = PAUSE_GRACE_MS,
    private val onEnd: (Session) -> Unit = {},
) {
    private class Cur(t: Long) {
        val start = t; var lastTick = t; var lastMoving = t; var movingMs = 0L; var maxSpeed = 0.0
        val dist = Counter(); val energy = Counter(); val steps = Counter()
        var integratedM = 0.0; var hasDistance = false; var hasEnergy = false; var hasSteps = false
        var lastSpeed = 0.0; var held = false
    }

    private var cur: Cur? = null
    val active get() = cur != null
    /** The paused walk is held: it waits for you instead of saving after `grace`. */
    val held get() = cur?.held == true

    /** Hold the paused walk. Returns false if there's no paused walk to hold. */
    @Synchronized
    fun hold(): Boolean {
        val s = cur ?: return false
        if (s.lastSpeed > 0) return false
        s.held = true
        return true
    }

    @Synchronized
    fun update(d: Reading): Session? {
        val t = now()
        val moving = (d.speed ?: 0.0) > 0
        val s = cur ?: if (!moving) return null else Cur(t).also { cur = it }

        val dt = t - s.lastTick
        if (s.lastSpeed > 0) {
            s.movingMs += dt
            s.integratedM += (s.lastSpeed / 3.6) * (dt / 1000.0)
        }
        s.lastTick = t
        d.speed?.let { s.lastSpeed = it }
        if (moving) { s.lastMoving = t; s.held = false; s.maxSpeed = maxOf(s.maxSpeed, d.speed!!) }
        d.distance?.let { s.hasDistance = true; s.dist.push(it) }
        d.energy?.let { s.hasEnergy = true; s.energy.push(it) }
        d.steps?.let { s.hasSteps = true; s.steps.push(it) }

        if (!moving && !s.held && t - s.lastMoving >= grace) return end()
        return summary()
    }

    /** While the belt is stopped mid-walk (and not held): ms until the walk saves itself. Null otherwise. */
    @Synchronized
    fun msUntilSave(): Long? {
        val s = cur ?: return null
        if (s.lastSpeed > 0 || s.held) return null
        return (grace - (now() - s.lastMoving)).coerceAtLeast(0)
    }

    /** Call periodically (and on disconnect) so a stopped walk still ends. */
    @Synchronized
    fun tick(): Session? {
        val s = cur ?: return null
        return if (s.lastSpeed == 0.0 && !s.held && now() - s.lastMoving >= grace) end() else null
    }

    @Synchronized
    fun summary(): Session? {
        val s = cur ?: return null
        val seconds = Math.round(s.movingMs / 1000.0).toInt()
        val distance = if (s.hasDistance) s.dist.total else Math.round(s.integratedM).toInt()
        return Session(
            start = s.start, seconds = seconds, distance = distance,
            energy = if (s.hasEnergy) s.energy.total else null,
            steps = if (s.hasSteps) s.steps.total else null,
            avgSpeed = if (seconds > 0) round2(distance.toDouble() / seconds * 3.6) else 0.0,
            maxSpeed = s.maxSpeed,
        )
    }

    /** Finish the current session. Returns it if it was long enough to keep. */
    @Synchronized
    fun end(): Session? {
        val sum = summary()
        cur = null
        if (sum == null || sum.seconds < MIN_SECONDS) return null
        onEnd(sum)
        return sum
    }

    /** The current walk as one line of text, so it survives the app being closed. */
    @Synchronized
    fun snapshot(): String? {
        val s = cur ?: return null
        fun n(v: Int?) = v?.toString() ?: ""
        return listOf(
            s.start, s.lastTick, s.lastMoving, s.movingMs, s.maxSpeed, s.integratedM, s.lastSpeed, s.held,
            s.hasDistance, s.dist.total, n(s.dist.last), s.hasEnergy, s.energy.total, n(s.energy.last),
            s.hasSteps, s.steps.total, n(s.steps.last),
        ).joinToString(",")
    }

    /**
     * Bring back a walk from [snapshot]. It comes back paused (the app was closed, so the belt's
     * speed since is unknown): a held walk keeps waiting, any other saves itself `grace` after
     * the belt last moved. Returns false (and changes nothing) if the text is unreadable.
     */
    @Synchronized
    fun restore(text: String): Boolean {
        val f = text.trim().split(",")
        if (f.size != 17) return false
        return runCatching {
            Cur(f[0].toLong()).apply {
                lastTick = f[1].toLong(); lastMoving = f[2].toLong(); movingMs = f[3].toLong()
                maxSpeed = f[4].toDouble(); integratedM = f[5].toDouble(); lastSpeed = 0.0; held = f[7].toBooleanStrict()
                hasDistance = f[8].toBooleanStrict(); dist.total = f[9].toInt(); dist.last = f[10].toIntOrNull()
                hasEnergy = f[11].toBooleanStrict(); energy.total = f[12].toInt(); energy.last = f[13].toIntOrNull()
                hasSteps = f[14].toBooleanStrict(); steps.total = f[15].toInt(); steps.last = f[16].toIntOrNull()
            }
        }.onSuccess { cur = it }.isSuccess
    }
}
