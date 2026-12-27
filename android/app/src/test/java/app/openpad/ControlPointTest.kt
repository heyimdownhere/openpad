package app.openpad

import app.openpad.ble.CommandException
import app.openpad.ble.ControlPoint
import app.openpad.ftms.toHex
import app.openpad.log.AppLog
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** Fake control point: answers each write with an indication, per a rule table. */
class ControlPointTest {
    private fun fake(rules: Map<String, Any>, scope: kotlinx.coroutines.CoroutineScope): Pair<ControlPoint, MutableList<String>> {
        val sent = mutableListOf<String>()
        lateinit var cp: ControlPoint
        cp = ControlPoint(AppLog(null), write = { b ->
            val h = b.toHex(); sent += h
            val result = rules[h] ?: 0x01
            if (result != "silent") scope.launch { cp.onResponse(byteArrayOf(0x80.toByte(), b[0], (result as Int).toByte())) }
        })
        return cp to sent
    }

    @Test fun `C2S case - pause is sent first and is a single command`() = runTest {
        val (cp, sent) = fake(mapOf("08 01" to 0x05), this)
        assertEquals("pause", cp.stop())
        assertEquals(listOf("08 02"), sent)
    }

    @Test fun `firmware that refuses pause falls back to stop`() = runTest {
        val (cp, sent) = fake(mapOf("08 02" to 0x02), this)
        assertEquals("stop", cp.stop())
        assertEquals(listOf("08 02", "08 01"), sent)
    }

    @Test fun `all refused - throws so the app can raise the alarm`() = runTest {
        val (cp, sent) = fake(mapOf("08 01" to 0x05, "08 02" to 0x05, "08" to 0x02), this)
        val r = runCatching { cp.stop() }
        assertTrue(r.exceptionOrNull() is CommandException)
        assertEquals("not supported", r.exceptionOrNull()?.message)
        assertEquals(listOf("08 02", "08 01", "00", "08 02", "00", "08 01", "08"), sent)
    }

    @Test fun `silent treadmill times out instead of hanging`() = runTest {
        val (cp, _) = fake(mapOf("07" to "silent"), this)
        val r = runCatching { cp.command(byteArrayOf(0x07)) }
        assertEquals("no response", r.exceptionOrNull()?.message)
    }

    @Test fun `stop cancels queued speed changes`() = runTest {
        val (cp, sent) = fake(mapOf("02 fa 00" to "silent"), this) // first speed command hangs
        val speed = async { runCatching { cp.command(byteArrayOf(0x02, 0xfa.toByte(), 0x00)) }.exceptionOrNull()?.message }
        val queued = async { runCatching { cp.command(byteArrayOf(0x02, 0x2c, 0x01)) }.exceptionOrNull()?.message }
        delay(5)
        assertEquals("pause", cp.stop())
        assertEquals("superseded", speed.await())
        assertEquals("cancelled by stop", queued.await())
        assertFalse("queued 3.0 km/h never sent", "02 2c 01" in sent)
    }
}
