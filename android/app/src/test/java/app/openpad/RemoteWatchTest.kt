package app.openpad

import app.openpad.ble.RemoteWatch
import app.openpad.ble.fineSupported
import app.openpad.ftms.SpeedRange
import app.openpad.ftms.SpeedUnit
import app.openpad.log.AppLog
import org.junit.Assert.*
import org.junit.Test

/** Remote presses vs OpenPad's own speed changes (speeds in km/h; 0.5 mph ≈ 0.8 km/h). */
class RemoteWatchTest {
    private var clock = 100_000L
    private val log = AppLog(null) { clock }
    private val w = RemoteWatch(log) { clock }
    private fun later(ms: Long) { clock += ms }
    private fun events() = log.entries().map { it.line().substringAfter("s ") }

    @Test fun `echo of OpenPad's own command is not a press`() {
        w.sent(3.22)
        later(300)
        assertNull(w.onTarget(3.22))
        assertEquals(0, w.presses)
        assertTrue(events().isEmpty())
    }

    @Test fun `target OpenPad didn't send is a remote press`() {
        w.sent(3.22)
        later(10_000)
        assertEquals(RemoteWatch.Press(3.22, 4.02), w.onTarget(4.02))
        assertEquals(4.02, w.target!!, 0.0)
        assertEquals(listOf("remote.press src=status from=3.22 to=4.02"), events())
    }

    @Test fun `press soon after a command is still told apart by its value`() {
        w.sent(3.22)
        later(500)
        assertNull(w.onTarget(3.22))        // echo
        assertNotNull(w.onTarget(4.02))     // remote, outside the app's step
        assertEquals(1, w.presses)
    }

    @Test fun `values on the way to the app's target are not presses`() {
        w.sent(2.0)
        later(10_000)
        w.sent(4.0)
        later(1000)
        assertNull(w.onTarget(3.0))
        assertEquals(4.0, w.target!!, 0.0)
    }

    @Test fun `the same target reported twice counts once`() {
        w.sent(3.22); later(10_000)
        w.onTarget(4.02)
        assertNull(w.onTarget(4.02))
        assertEquals(1, w.presses)
    }

    @Test fun `refused command restores the previous target`() {
        w.sent(3.22); later(10_000)
        w.sent(4.0)
        w.failed(4.0)
        assertEquals(3.22, w.target!!, 0.0)
        assertFalse(w.fromApp(4.0))
    }

    @Test fun `unknown target - press is logged without a from`() {
        assertEquals(RemoteWatch.Press(null, 3.22), w.onTarget(3.22))
        assertEquals(listOf("remote.press src=status from=? to=3.22"), events())
    }

    @Test fun `zero target is never a press`() {
        w.sent(3.22); later(10_000)
        assertNull(w.onTarget(0.0))
    }

    @Test fun `data path - belt leaving the target with no command is logged once`() {
        w.sent(3.22); later(10_000)
        for (v in listOf(3.22, 3.22, 3.5, 3.8, 4.02, 4.02)) { w.onSpeed(v); later(1000) }
        assertEquals(listOf("remote.press src=data from=3.22 dir=up"), events())
        assertEquals(4.02, w.target!!, 0.0) // adopted once steady
        assertEquals(1, w.takeCount())
        assertEquals(0, w.presses)
    }

    @Test fun `data path - belt ramping toward the app's target is not a press`() {
        w.sent(2.0); later(10_000)
        for (v in listOf(2.0, 2.0)) { w.onSpeed(v); later(1000) }
        w.sent(4.0)
        for (v in listOf(2.3, 2.6, 2.9, 3.2, 3.5, 3.8, 4.0, 4.0)) { w.onSpeed(v); later(1000) }
        assertTrue(events().isEmpty())
    }

    @Test fun `data path - quiet after start, then adopts the settled speed`() {
        w.started()
        for (v in listOf(0.5, 1.0, 1.6, 1.6)) { w.onSpeed(v); later(1000) }
        assertEquals(1.6, w.target!!, 0.0)
        assertTrue(events().isEmpty())
    }

    @Test fun `belt at zero forgets the target`() {
        w.sent(3.22)
        w.onSpeed(0.0)
        assertNull(w.target)
    }

    @Test fun `status after a data-path change is not counted twice`() {
        w.sent(3.22); later(10_000)
        for (v in listOf(3.22, 3.22, 3.6)) { w.onSpeed(v); later(1000) }
        w.onTarget(4.02)
        assertEquals(1, w.presses)
    }

    // ---- fine remote steps (C2S range 1.6–6.4 km/h; 2.0 mph = 3.22, 2.5 mph = 4.02) ----
    private val c2s = SpeedRange(1.6, 6.4, 0.1)

    @Test fun `fine step - a 0_5 mph press up becomes 0_1 mph from the old target`() {
        w.sent(3.22); later(10_000)
        val p = w.onTarget(4.02)!!
        assertEquals(3.4, w.fineStep(p, SpeedUnit.MPH, c2s)!!, 1e-9) // 2.1 mph, on the device's 0.1 km/h grid
        assertEquals("remote.fine from=4.02 to=3.4", events().last())
    }

    @Test fun `fine step - down, and in km per h`() {
        w.sent(3.22); later(10_000)
        assertEquals(3.1, w.fineStep(w.onTarget(2.41)!!, SpeedUnit.MPH, c2s)!!, 1e-9) // 1.9 mph
        w.reset(); w.sent(3.2); later(10_000)
        assertEquals(3.1, w.fineStep(w.onTarget(2.4)!!, SpeedUnit.KMH, c2s)!!, 1e-9)
    }

    @Test fun `fine step - the fix's own echo is not another press`() {
        w.sent(3.22); later(10_000)
        val fix = w.fineStep(w.onTarget(4.02)!!, SpeedUnit.MPH, c2s)!!
        w.sent(fix); later(200)
        assertNull(w.onTarget(fix))
        assertNull(w.onTarget(4.02)) // late repeat of the big step, on the way back: not a press
        assertEquals(1, w.presses)
    }

    @Test fun `fine step - nothing to fix for small steps or an unknown target`() {
        w.sent(3.2); later(10_000)
        assertNull(w.fineStep(w.onTarget(3.3)!!, SpeedUnit.KMH, c2s))
        assertNull(w.fineStep(RemoteWatch.Press(null, 4.02), SpeedUnit.MPH, c2s))
    }

    @Test fun `fine step - pauses after too many fixes, until the belt stops`() {
        var from = 2.0
        repeat(RemoteWatch.MAX_FIXES) {
            assertNotNull(w.fineStep(RemoteWatch.Press(from, from + 0.8), SpeedUnit.KMH, c2s))
            from += 0.1; later(100)
        }
        assertNull(w.fineStep(RemoteWatch.Press(from, from + 0.8), SpeedUnit.KMH, c2s))
        assertTrue(events().last().startsWith("remote.fine.paused"))
        w.reset()
        assertNotNull(w.fineStep(RemoteWatch.Press(2.0, 2.8), SpeedUnit.KMH, c2s))
    }

    @Test fun `fine steps are hidden on the C2S and in the demo`() {
        assertFalse(fineSupported("KS-AP-C2S"))
        assertFalse(fineSupported("Demo treadmill", demo = true))
        assertTrue(fineSupported("KS-AP-R1"))
        assertTrue(fineSupported(null))
    }
}
