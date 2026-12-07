package app.openpad

import app.openpad.ftms.*
import org.junit.Assert.*
import org.junit.Test

class UnitsTest {
    private val c2s = SpeedRange(1.6, 6.4, 0.1)
    private fun mph1(kmh: Double) = Math.round(speedIn(kmh, SpeedUnit.MPH) * 10) / 10.0

    @Test fun conversions() {
        assertEquals(4.0, mph1(6.4), 0.0)
        assertEquals(1.0, mph1(1.6), 0.0)
        assertEquals(4.02, Math.round(fromSpeed(2.5, SpeedUnit.MPH) * 100) / 100.0, 0.0)
        assertEquals(1.0, distIn(1609, SpeedUnit.MPH), 0.001)
        assertEquals(1.5, distIn(1500, SpeedUnit.KMH), 0.0)
    }

    @Test fun `rail marks every half mph across the C2S range`() {
        assertEquals(listOf(1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0), railMarks(c2s, SpeedUnit.MPH))
        assertEquals(listOf(2.0, 3.0, 4.0, 5.0, 6.0), railMarks(c2s, SpeedUnit.KMH))
    }

    @Test fun `default mph presets land on the right displayed speeds`() {
        for (p in listOf(1.5, 2.5, 3.7)) assertEquals(p, mph1(clampSpeed(fromSpeed(p, SpeedUnit.MPH), c2s)), 0.0)
        assertEquals(listOf(2.41, 4.02, 5.95), app.openpad.data.DEFAULT_PRESETS)
    }

    @Test fun `mph steps move 0,1 mph at a time and never get stuck`() {
        var k = clampSpeed(fromSpeed(1.0, SpeedUnit.MPH), c2s)
        val seen = mutableListOf<Double>()
        repeat(30) { k = stepSpeed(k, +1, SpeedUnit.MPH, c2s); seen += mph1(k) }
        assertEquals(1.1, seen.first(), 0.0)
        assertEquals(4.0, seen.last(), 0.0)
        for (i in 1 until seen.size) assertTrue(seen[i] >= seen[i - 1])
        repeat(30) { k = stepSpeed(k, -1, SpeedUnit.MPH, c2s) }
        assertEquals(1.0, mph1(k), 0.0)
    }

    @Test fun `km per h steps use the device step`() {
        assertEquals(3.3, stepSpeed(3.2, +1, SpeedUnit.KMH, c2s), 0.0)
        assertEquals(6.4, stepSpeed(6.4, +1, SpeedUnit.KMH, c2s), 0.0)
    }

    @Test fun `time formatting`() {
        assertEquals("0:00", fmtTime(null)); assertEquals("2:05", fmtTime(125)); assertEquals("1:00:01", fmtTime(3601))
    }

    @Test fun `pace formatting`() {
        assertEquals("–", fmtPace(0.0, SpeedUnit.MPH))
        assertEquals("20:00", fmtPace(fromSpeed(3.0, SpeedUnit.MPH), SpeedUnit.MPH))
        assertEquals("12:00", fmtPace(5.0, SpeedUnit.KMH))
    }
}
