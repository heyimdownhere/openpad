package app.openpad

import app.openpad.ble.RemoteWatch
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

    @Test fun `a late repeat of a press, on the way back to OpenPad's new speed, is not another press`() {
        w.sent(3.22); later(10_000)
        assertNotNull(w.onTarget(4.02))
        w.sent(3.4); later(200)
        assertNull(w.onTarget(3.4))
        assertNull(w.onTarget(4.02))
        assertEquals(1, w.presses)
    }
}
