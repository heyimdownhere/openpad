package app.openpad

import app.openpad.ftms.SpeedUnit
import app.openpad.session.Goal
import app.openpad.session.GoalKind
import app.openpad.session.GoalRunner
import app.openpad.session.WalkNow
import app.openpad.session.goalDistance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Goals for one walk. Mirrors web/test/goal.test.js. */
class GoalTest {
    private val mile = Goal(GoalKind.DISTANCE, 1609, stop = true)
    private val steps = Goal(GoalKind.STEPS, 8000, stop = true)

    @Test fun `distance counts the whole walk and is reached once`() {
        val r = GoalRunner()
        assertNull(r.tick(WalkNow()))
        assertTrue(r.start(mile, WalkNow(distance = 609)))
        assertEquals(1000, r.position(WalkNow(distance = 609))!!.left)
        assertNull(r.tick(WalkNow(distance = 1608)))
        assertEquals(GoalRunner.Event.REACHED, r.tick(WalkNow(distance = 1611)))
        assertFalse(r.active)
        assertNull(r.tick(WalkNow(distance = 1700)))
    }

    @Test fun `a goal that is already reached doesn't start, and replaces nothing`() {
        val r = GoalRunner()
        assertFalse(r.start(mile, WalkNow(distance = 1609)))
        assertFalse(r.active)
        assertFalse(r.start(steps, WalkNow(stepsToday = 9000)))
        assertNull(r.position(WalkNow()))
    }

    @Test fun `step goal counts today's steps`() {
        val r = GoalRunner()
        assertTrue(r.start(steps, WalkNow(stepsToday = 6000)))
        val p = r.position(WalkNow(steps = 1000, seconds = 600, stepsToday = 7000))!!
        assertEquals(1000, p.left); assertEquals(0.875f, p.progress, 0.001f)
        // Health Connect adds steps from the phone: that counts too.
        assertEquals(GoalRunner.Event.REACHED, r.tick(WalkNow(steps = 1500, seconds = 900, stepsToday = 8100)))
    }

    @Test fun `step goal still ends when today's total drops at midnight`() {
        val r = GoalRunner()
        r.start(steps, WalkNow(steps = 400, seconds = 300, stepsToday = 7900))
        assertEquals(50, r.position(WalkNow(steps = 450, seconds = 330, stepsToday = 450))!!.left)
        assertEquals(GoalRunner.Event.REACHED, r.tick(WalkNow(steps = 500, seconds = 360, stepsToday = 500)))
    }

    @Test fun `step goal ends when the treadmill sends no steps`() {
        val r = GoalRunner()
        r.start(steps, WalkNow(seconds = 10, stepsToday = 100))
        assertNull(r.tick(WalkNow(seconds = 39, stepsToday = 100)))
        assertEquals(GoalRunner.Event.NO_STEPS, r.tick(WalkNow(seconds = 40, stepsToday = 100)))
        assertFalse(r.active)
    }

    @Test fun `ending stops the goal`() {
        val r = GoalRunner()
        r.start(mile, WalkNow())
        assertEquals(mile, r.end())
        assertNull(r.end())
        assertNull(r.tick(WalkNow(distance = 5000)))
        assertNull(r.position(WalkNow()))
    }

    @Test fun `distances are picked in halves of the shown unit`() {
        assertEquals(1609, goalDistance(1609, 0, SpeedUnit.MPH))
        assertEquals(2414, goalDistance(1609, +1, SpeedUnit.MPH))
        assertEquals(805, goalDistance(805, -1, SpeedUnit.MPH))
        assertEquals("1 mi shows as the nearest half km", 1500, goalDistance(1609, 0, SpeedUnit.KMH))
        assertEquals(20000, goalDistance(20000, +1, SpeedUnit.KMH))
        var m = 805
        repeat(39) { m = goalDistance(m, +1, SpeedUnit.MPH) }
        assertEquals(32187, m)
    }
}
