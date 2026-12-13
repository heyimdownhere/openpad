package app.openpad

import app.openpad.session.PLANS
import app.openpad.session.Part
import app.openpad.session.Plan
import app.openpad.session.PlanRunner
import app.openpad.session.at
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hands-free plans: positions, part changes, the end. Mirrors web/test/plan.test.js. */
class PlanTest {
    private val p = Plan("t", "Test", "", listOf(Part(0, 60), Part(2, 30), Part(1, 60)))

    @Test fun `built-in plans start and end easy and have sensible lengths`() {
        assertEquals(listOf(30, 30, 60), PLANS.map { it.seconds / 60 })
        for (plan in PLANS) {
            assertEquals(0, plan.parts.first().preset)
            assertEquals(0, plan.parts.last().preset)
            assertTrue(plan.parts.all { it.preset in 0..2 && it.seconds > 0 })
        }
        assertEquals(PLANS.size, PLANS.map { it.id }.toSet().size)
    }

    @Test fun `position inside the plan`() {
        val a = p.at(0)!!
        assertEquals(0, a.index); assertEquals(60, a.partLeft); assertEquals(150, a.totalLeft); assertEquals(Part(2, 30), a.next)
        val b = p.at(60)!!
        assertEquals(1, b.index); assertEquals(30, b.partLeft); assertEquals(90, b.totalLeft)
        val c = p.at(149)!!
        assertEquals(2, c.index); assertEquals(1, c.partLeft); assertNull(c.next)
        assertNull(p.at(150))
        assertEquals(0, p.at(-5)!!.index)
    }

    @Test fun `runner reports each new part once, then done`() {
        val r = PlanRunner()
        assertNull(r.tick(0))
        assertEquals(0, r.start(p, 1_000).index)
        assertTrue(r.active)
        assertNull(r.tick(2_000))
        assertNull(r.tick(60_999))
        val next = r.tick(61_000) as PlanRunner.Event.Next
        assertEquals(1, next.pos.index); assertEquals(2, next.pos.part.preset)
        assertNull(r.tick(62_000))
        assertEquals(2, (r.tick(91_000) as PlanRunner.Event.Next).pos.index)
        assertEquals(PlanRunner.Event.Done, r.tick(151_000))
        assertFalse(r.active)
        assertNull(r.tick(152_000))
    }

    @Test fun `a late tick jumps straight to the current part`() {
        val r = PlanRunner()
        r.start(p, 0)
        assertEquals(2, (r.tick(100_000) as PlanRunner.Event.Next).pos.index)
    }

    @Test fun `ending stops the plan`() {
        val r = PlanRunner()
        r.start(p, 0)
        assertEquals(p, r.end())
        assertFalse(r.active)
        assertNull(r.end())
        assertNull(r.tick(70_000))
        assertNull(r.position(70_000))
    }
}
