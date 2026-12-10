package app.openpad

import org.junit.Assert.assertEquals
import org.junit.Test

/** − / + pacing: a single press goes out at once; a quick run of presses only sends where it ends. */
class PressPacerTest {
    private var clock = 10_000L
    private val p = PressPacer(250) { clock }

    @Test fun `first press is sent at once`() {
        assertEquals(0, p.delayFor())
    }

    @Test fun `presses in quick succession wait for the run to end`() {
        assertEquals(0, p.delayFor())
        clock += 120; assertEquals(250, p.delayFor())
        clock += 200; assertEquals(250, p.delayFor()) // measured from the previous press, not the first
    }

    @Test fun `a press after a pause is sent at once again`() {
        p.delayFor()
        clock += 100; p.delayFor()
        clock += 250; assertEquals(0, p.delayFor())
    }

    @Test fun `steady taps slower than the gap each go out at once`() {
        repeat(5) { assertEquals(0, p.delayFor()); clock += 400 }
    }

    @Test fun `after STOP the next press is a first press`() {
        p.delayFor()
        clock += 50
        p.reset()
        assertEquals(0, p.delayFor())
    }
}
