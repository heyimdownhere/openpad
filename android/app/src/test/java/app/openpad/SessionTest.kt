package app.openpad

import app.openpad.session.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class SessionTest {
    private var t = 0L
    private val clock = { t }

    @Test fun `countdown to save while paused, and save now`() {
        val ended = mutableListOf<Session>()
        val s = SessionTracker(clock, 60_000) { ended += it }
        assertNull(s.msUntilSave())
        for (i in 0..40) { t = i * 1000L; s.update(Reading(speed = 3.6, distance = i)) }
        assertNull("walking: no countdown", s.msUntilSave())
        t = 41_000; s.update(Reading(speed = 0.0, distance = 40))
        t = 56_000; assertEquals("60 s from the last moving reading (t=40 s)", 44_000L, s.msUntilSave())
        assertNotNull(s.end()); assertEquals(1, ended.size); assertNull(s.msUntilSave())
    }

    @Test fun `held walk does not save on its own and carries on when the belt restarts`() {
        val ended = mutableListOf<Session>()
        val s = SessionTracker(clock, 60_000) { ended += it }
        for (i in 0..60) { t = i * 1000L; s.update(Reading(speed = 3.6, distance = i)) }
        assertFalse("can't hold while walking", s.hold())
        t = 61_000; s.update(Reading(speed = 0.0, distance = 60))
        assertTrue(s.hold()); assertTrue(s.held); assertNull("no countdown on hold", s.msUntilSave())
        t = 3 * 3600_000L; assertNull(s.tick()); s.update(Reading(speed = 0.0, distance = 0)); assertTrue(s.active)
        assertTrue(ended.isEmpty())
        // treadmill slept, so its counter restarted from 0
        for (i in 1..30) { t = 3 * 3600_000L + i * 1000L; s.update(Reading(speed = 3.6, distance = i)) }
        assertFalse("walking clears the hold", s.held)
        t += 1000; s.update(Reading(speed = 0.0, distance = 30))
        t += 60_000; val done = s.tick()!!
        assertEquals(1, ended.size); assertEquals(91, done.seconds); assertEquals(90, done.distance)
    }

    @Test fun `held walk survives a snapshot and restore`() {
        val a = SessionTracker(clock, 60_000)
        for (i in 0..40) { t = i * 1000L; a.update(Reading(speed = 3.6, distance = i, steps = i * 2)) }
        t = 41_000; a.update(Reading(speed = 0.0, distance = 40, steps = 80)); a.hold()
        val b = SessionTracker(clock, 60_000)
        assertTrue(b.restore(a.snapshot()!!))
        assertTrue(b.held); assertEquals(a.summary(), b.summary())
        assertFalse(SessionTracker(clock).restore("junk"))
    }

    @Test fun `walk closed mid-walk comes back paused and saves after the grace`() {
        val ended = mutableListOf<Session>()
        val a = SessionTracker(clock, 60_000)
        for (i in 0..40) { t = i * 1000L; a.update(Reading(speed = 3.6, distance = i)) }
        val snap = a.snapshot()!! // the app dies here with the belt moving
        val b = SessionTracker(clock, 60_000) { ended += it }
        t = 50_000; assertTrue(b.restore(snap))
        assertFalse(b.held); assertEquals(50_000L, b.msUntilSave())
        assertEquals("the dead time isn't counted", a.summary(), b.summary())
        t = 99_000; assertNull(b.tick())
        t = 100_000; assertEquals(40, b.tick()!!.seconds); assertEquals(1, ended.size)
    }

    @Test fun `walk closed mid-walk carries on if the belt is still moving`() {
        val a = SessionTracker(clock, 60_000)
        for (i in 0..40) { t = i * 1000L; a.update(Reading(speed = 3.6, distance = i)) }
        val b = SessionTracker(clock, 60_000)
        t = 45_000; assertTrue(b.restore(a.snapshot()!!))
        t = 46_000; b.update(Reading(speed = 3.6, distance = 46))
        t = 47_000; val s = b.update(Reading(speed = 3.6, distance = 47))!!
        assertEquals(41, s.seconds); assertEquals(47, s.distance)
    }

    @Test fun `session starts on movement and ends after the grace period`() {
        val ended = mutableListOf<Session>()
        val s = SessionTracker(clock, 60_000) { ended += it }
        assertNull("no session while stopped", s.update(Reading(speed = 0.0, distance = 0)))
        for (i in 0..120) { t = i * 1000L; s.update(Reading(speed = 3.6, distance = i, energy = i / 20)) }
        t = 121_000; s.update(Reading(speed = 0.0, distance = 120))
        t = 150_000; assertNull("short pause does not end it", s.tick())
        t = 181_000; val done = s.tick()!!
        assertEquals(1, ended.size)
        assertEquals(121, done.seconds); assertEquals(120, done.distance); assertEquals(6, done.energy)
        assertEquals(3.6, done.maxSpeed, 0.0)
        assertFalse(s.active)
    }

    @Test fun `counter resets mid-walk are accumulated, not lost`() {
        val s = SessionTracker(clock)
        listOf(0, 50, 100, 0, 30).forEachIndexed { i, d -> t = i * 10_000L; s.update(Reading(speed = 3.0, distance = d)) }
        assertEquals(130, s.summary()!!.distance)
    }

    @Test fun `distance is integrated from speed when the device sends none`() {
        val s = SessionTracker(clock)
        for (i in 0..100) { t = i * 1000L; s.update(Reading(speed = 3.6)) } // 1 m/s
        assertEquals(100, s.summary()!!.distance)
        assertNull(s.summary()!!.energy)
    }

    @Test fun `very short sessions are discarded`() {
        val ended = mutableListOf<Session>()
        val s = SessionTracker(clock, 1000) { ended += it }
        t = 0; s.update(Reading(speed = 2.0))
        t = 5000; s.update(Reading(speed = 0.0))
        t = 7000; assertNull(s.tick())
        assertTrue(ended.isEmpty())
    }

    @Test fun `CSV export and totals`() {
        val zone = ZoneId.of("America/Chicago")
        val day = LocalDateTime.of(2026, 12, 5, 8, 30).atZone(zone).toInstant().toEpochMilli()
        val rows = listOf(
            Session(day, 1800, 2500, 120, null, 5.0, 5.5),
            Session(day - 86_400_000, 600, 800, null, null, 4.8, 5.0),
        )
        assertEquals(
            "start,duration_s,distance_m,distance_mi,steps,kcal,avg_kmh,max_kmh,avg_mph\n" +
                "2026-12-04 08:30,600,800,0.50,,,4.8,5,2.98\n" +
                "2026-12-05 08:30,1800,2500,1.55,,120,5,5.5,3.11\n",
            toCsv(rows, zone))
        assertEquals(Totals(1800, 2500, 120, 0, 1), totals(rows, day - 1000))
    }

    @Test fun `week starts on Monday`() {
        val zone = ZoneId.of("America/Chicago")
        val sat = LocalDateTime.of(2026, 12, 5, 15, 0).atZone(zone).toInstant().toEpochMilli()
        val mon = LocalDateTime.of(2026, 11, 30, 0, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(mon, startOfWeek(sat, zone))
    }
}
