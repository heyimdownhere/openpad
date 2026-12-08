package app.openpad

import app.openpad.health.*
import app.openpad.session.Session
import app.openpad.session.withWeight
import org.junit.Assert.*
import org.junit.Test

class HealthTest {
    private val walk = Session(start = 1_765_000_000_000, seconds = 1800, distance = 2400, energy = 120, steps = 3100, avgSpeed = 4.8, maxSpeed = 5.6)

    @Test fun `a walk becomes session, steps, distance and calories`() {
        val w = walkRecords(walk)
        assertEquals(1800, w.end.epochSecond - w.start.epochSecond)
        assertEquals(3100L, w.steps); assertEquals(2400.0, w.meters!!, 0.0); assertEquals(120.0, w.kcal!!, 0.0)
    }

    @Test fun `missing or zero values are left out`() {
        val w = walkRecords(walk.copy(steps = null, energy = 0, distance = 0))
        assertNull(w.steps); assertNull(w.kcal); assertNull(w.meters)
    }

    @Test fun `ids are stable per walk`() {
        assertEquals("openpad-1765000000000-steps", recordId(walk.start, "steps"))
    }

    @Test fun `calories from weight (ACSM, level walking)`() {
        val k = app.openpad.session.walkKcal(2400, 1800, 80.0)!!
        assertEquals(96.0, k.active, 1e-9)                 // 0.0005 × 80 × 2400
        assertEquals(96.0 + 42.0, k.total, 1e-9)           // + 0.0175 × 80 × 30 min resting
        assertNull(app.openpad.session.walkKcal(2400, 1800, null))
        assertNull(app.openpad.session.walkKcal(0, 1800, 80.0))
    }

    @Test fun `a walk uses your weight when known, else the treadmill's calories`() {
        assertEquals(138, walk.withWeight(80.0).energy)
        assertEquals(120, walk.withWeight(null).energy)
    }
}
