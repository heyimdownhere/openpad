package app.openpad

import app.openpad.log.AppLog
import app.openpad.log.scrub
import org.junit.Assert.*
import org.junit.Test

class LogTest {
    private fun mk(): AppLog { var t = 0L; return AppLog(null) { t += 1000; t } }

    @Test fun `scrub masks Bluetooth addresses, emails and long numbers`() {
        assertEquals("dev XX:XX:XX:XX:14:FD ok", scrub("dev 58:18:62:3b:14:fd ok"))
        assertEquals("mail me [redacted]", scrub("mail me a.b@example.com"))
        assertEquals("call [redacted]", scrub("call 3125550123"))
        assertEquals(120, scrub("x".repeat(500)).length)
    }

    @Test fun `protocol hex bytes survive scrubbing`() =
        assertEquals("84 04 2c 01 5a 00 00", scrub("84 04 2c 01 5a 00 00"))

    @Test fun `log keeps only numbers, booleans and scrubbed short strings`() {
        val log = mk()
        log.add("ble.state", "state" to "connected", "n" to 1.23456, "ok" to true, "obj" to mapOf("name" to "Sam"),
            "list" to listOf("a"), "bad key" to "x", "mac" to "AA:BB:CC:DD:14:FD")
        val e = log.entries().single()
        assertEquals("ble.state", e.e)
        assertEquals(listOf("state" to "connected", "n" to "1.235", "ok" to "true", "mac" to "XX:XX:XX:XX:14:FD"), e.detail)
    }

    @Test fun `event names must be simple identifiers`() {
        val log = mk()
        log.add("user typed: hello@example.com")
        assertEquals("invalid.event", log.entries()[0].e)
    }

    @Test fun `timestamps are relative seconds, not dates`() {
        val log = mk()
        log.add("a.b")
        assertTrue(log.entries()[0].t < 1000)
        assertTrue(Regex("^\\+\\d+\\.\\ds a\\.b$").matches(log.text()))
    }

    @Test fun `ring buffer is capped at 500 entries`() {
        val log = mk()
        for (i in 0 until 520) log.add("x.y", "i" to i)
        val all = log.entries()
        assertEquals(500, all.size)
        assertEquals("20", all[0].detail[0].second)
    }
}
