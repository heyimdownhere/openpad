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

    @Test fun `file log - earlier runs load in the background, new lines are appended`() {
        val f = java.io.File.createTempFile("openpad-log", ".txt").apply { deleteOnExit() }
        f.writeText((1..600).joinToString("\n") { "+$it.0s old.line" })
        var t = 0L
        val log = AppLog(f) { t += 100; t }
        log.add("new.one", "n" to 1)
        log.awaitIdle()
        val text = log.text()
        assertTrue(text.startsWith("+101.0s old.line"))      // older lines trimmed to the last 500
        assertTrue(text.endsWith("\n\n+0.1s new.one n=1"))   // this run after a blank line
        assertEquals(500, f.readLines().count { it.contains("old.line") }) // file trimmed once at start-up

        log.flush(); log.awaitIdle()
        assertEquals("+0.1s new.one n=1", f.readLines().last())
        log.add("new.two"); log.flush(); log.awaitIdle()
        assertEquals(listOf("+0.1s new.one n=1", "+0.2s new.two"), f.readLines().takeLast(2))
        assertEquals(text + "\n+0.2s new.two", log.text())

        // The next start reads back what this run wrote.
        val next = AppLog(f) { 0L }
        next.awaitIdle()
        assertTrue(next.text().endsWith("+0.1s new.one n=1\n+0.2s new.two"))
    }

    @Test fun `file log - clear removes earlier runs and the file`() {
        val f = java.io.File.createTempFile("openpad-log", ".txt").apply { deleteOnExit() }
        f.writeText("+1.0s old.line\n")
        val log = AppLog(f) { 0L }
        log.clear()
        log.awaitIdle()
        assertEquals("", log.text())
        assertFalse(f.exists())
        log.add("after.clear"); log.flush(); log.awaitIdle()
        assertEquals(listOf("+0.0s after.clear"), f.readLines())
    }

    @Test fun `version goes up when the text changes`() {
        val log = mk()
        val v0 = log.version
        log.add("a.b")
        assertTrue(log.version > v0)
    }
}
