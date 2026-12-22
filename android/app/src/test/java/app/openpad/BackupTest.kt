package app.openpad

import app.openpad.data.Backup
import app.openpad.data.BackupException
import app.openpad.data.BackupSettings
import app.openpad.data.ThemeChoice
import app.openpad.data.Tile
import app.openpad.data.newWalks
import app.openpad.data.readBackup
import app.openpad.data.writeBackup
import app.openpad.ftms.SpeedUnit
import app.openpad.session.Session
import app.openpad.session.toCsv
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class BackupTest {
    private val chicago = ZoneId.of("America/Chicago")
    private fun at(text: String, zone: ZoneId = chicago) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    private val a = Session(at("2026-12-20T08:15:42") + 123, 1830, 2012, 140, 3100, 3.96, 4.8)
    private val b = Session(at("2026-12-21T18:03:07"), 600, 650, null, null, 3.9, 4.0)
    private val settings = BackupSettings(SpeedUnit.MPH, ThemeChoice.OLED, listOf(2.41, 4.02, 5.95), 10000, listOf(Tile.TIME, Tile.SPEED), false)

    private fun read(text: String, zone: ZoneId = chicago): Backup = readBackup(text, zone)
    private fun error(text: String) = assertThrows(BackupException::class.java) { read(text) }.message!!

    @Test fun `a backup comes back exactly`() {
        val r = read(writeBackup(listOf(b, a), settings))
        assertEquals(listOf(a, b), r.walks)
        assertEquals(settings, r.settings)
        assertEquals(emptyList<Session>(), read(writeBackup(emptyList(), BackupSettings())).walks)
        assertEquals("Windows line ends", listOf(a, b), read(writeBackup(listOf(a, b), settings).replace("\n", "\r\n")).walks)
    }

    @Test fun `a file that isn't whole is refused, whatever is wrong with it`() {
        val good = writeBackup(listOf(a, b), settings)
        assertTrue(error("").contains("empty"))
        assertTrue(error("hello\n").contains("isn't an OpenPad"))
        assertTrue(error(good.replace("backup,1", "backup,2")).contains("newer"))
        assertTrue(error(good.lines().dropLast(2).joinToString("\n")).contains("incomplete"))
        assertTrue(error(good.lines().filterNot { it.startsWith("walk,${b.start}") }.joinToString("\n")).contains("missing"))
        assertTrue(error(good.replace(",1830,", ",abc,")).contains("damaged"))
        assertTrue(error(good.replace(",1830,", ",-5,")).contains("damaged"))
        assertTrue(error(good.replace(",3.96,", ",NaN,")).contains("damaged"))
        assertTrue(error(good.replace(",3100,", ",x,")).contains("damaged"))
        assertTrue(error(good.replace("2.41;", "99.0;")).contains("damaged"))
        assertTrue(error(good.replace("theme,OLED", "theme,PINK")).contains("damaged"))
        assertTrue(error(writeBackup(listOf(a, a), settings)).contains("twice"))
        assertTrue(error(good.replace(",3.96,", ",-1.0,")).contains("damaged"))
    }

    @Test fun `an odd walk doesn't make the backup unreadable`() {
        val odd = Session(1_000L, 30, 65_535, null, null, 7864.2, 7864.2)
        assertEquals(listOf(odd), read(writeBackup(listOf(odd), settings)).walks)
    }

    @Test fun `restoring twice adds nothing the second time`() {
        assertEquals(listOf(a, b), newWalks(emptyList(), listOf(a, b)))
        assertEquals(emptyList<Session>(), newWalks(listOf(a, b), listOf(a, b)))
        assertEquals("same walk, calories redone from a weight since", emptyList<Session>(), newWalks(listOf(a.copy(energy = 200)), listOf(a)))
        assertEquals(listOf(b), newWalks(listOf(a), listOf(a, b)))
    }

    @Test fun `a CSV export can be read, with starts to the minute`() {
        val r = read(toCsv(listOf(a, b), chicago))
        assertNull(r.settings)
        assertEquals(listOf(a.copy(start = at("2026-12-20T08:15:00"), approx = true), b.copy(start = at("2026-12-21T18:03:00"), approx = true)), r.walks)
        assertTrue(error(toCsv(listOf(a), chicago).replace("2026-12-20 08:15", "12/20/2026 8:15")).contains("line 2"))
    }

    @Test fun `CSV walks already in history are recognised, both ways round`() {
        val csv = read(toCsv(listOf(a, b), chicago)).walks
        assertEquals(emptyList<Session>(), newWalks(listOf(a, b), csv))
        assertEquals(emptyList<Session>(), newWalks(csv, listOf(a, b)))
        assertEquals(emptyList<Session>(), newWalks(csv, csv))
        assertEquals("a different walk", 1, newWalks(listOf(a.copy(distance = 2013)), csv.take(1)).size)
    }

    @Test fun `a CSV read in another time zone doesn't copy the walks`() {
        val csv = read(toCsv(listOf(a, b), chicago), ZoneId.of("Asia/Kolkata")).walks
        assertEquals(emptyList<Session>(), newWalks(listOf(a, b), csv))
    }

    @Test fun `two exact walks that look alike are both kept`() {
        val later = a.copy(start = a.start + 3_600_000)
        assertEquals(listOf(later), newWalks(listOf(a), listOf(later)))
    }

    @Test fun `two short walks from one CSV minute are both kept`() {
        val x = Session(at("2026-12-20T08:15:01"), 30, 20, 1, 40, 2.4, 2.4)
        val csv = read(toCsv(listOf(x, x.copy(start = x.start + 40_000, distance = 25)), chicago)).walks
        assertEquals(2, csv.map { it.start }.toSet().size)
        assertEquals(2, newWalks(emptyList(), csv).size)
        assertEquals(0, newWalks(csv, csv).size)
    }

    @Test fun `the CSV mark survives a backup`() {
        val w = a.copy(approx = true)
        assertTrue(read(writeBackup(listOf(w, b), settings)).walks[0].approx)
        assertFalse(read(writeBackup(listOf(w, b), settings)).walks[1].approx)
    }

    @Test fun `a backup says nothing about the treadmill`() {
        val text = writeBackup(listOf(a), settings)
        assertTrue(text.lines().all { it.isEmpty() || it.substringBefore(',') in listOf("OpenPad backup", "set", "walk", "end") })
        assertEquals(listOf("units", "theme", "presets", "stepGoal", "tiles", "goalBar"),
            text.lines().filter { it.startsWith("set,") }.map { it.split(',')[1] })
    }
}
