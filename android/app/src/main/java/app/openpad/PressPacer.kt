// When a − / + press goes out to the treadmill. Pure, so it's unit-tested on the JVM.
package app.openpad

/**
 * The first press of a burst is sent at once, so a single tap responds immediately.
 * A press that follows the previous one within [gapMs] waits [gapMs] instead (and a
 * newer press replaces it), so a quick run of taps sends only where it ends.
 */
class PressPacer(private val gapMs: Long = 250, private val now: () -> Long = System::currentTimeMillis) {
    private var lastAt: Long? = null

    /** A press happened now: how long to wait before sending it (0 = send now). */
    fun delayFor(): Long {
        val t = now()
        val rapid = lastAt?.let { t - it < gapMs } == true
        lastAt = t
        return if (rapid) gapMs else 0
    }

    /** Forget the burst (after STOP), so the next press counts as a first one. */
    fun reset() { lastAt = null }
}
