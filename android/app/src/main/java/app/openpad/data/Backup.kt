// A backup file the user saves and opens themselves: plain text, one item a line.
//
//   OpenPad backup,1            format version
//   set,<name>,<value>          a setting (see BackupSettings)
//   walk,<start ms>,<seconds>,<metres>,<kcal>,<steps>,<avg km/h>,<max km/h>,<approx 0|1>
//   end,<number of walks>       missing = the file was cut short
//
// It never holds the treadmill's Bluetooth address or name, your weight or the log.
// Pure logic, unit tested; reading and writing the file is MainActivity's job.
package app.openpad.data

import app.openpad.ftms.SpeedUnit
import app.openpad.session.Session
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

private const val HEADER = "OpenPad backup"
private const val VERSION = 1
/** Decades of daily walks fit in this; anything bigger isn't one of our files. */
const val MAX_BACKUP_BYTES = 10_000_000

/** The settings that make sense on another phone. */
data class BackupSettings(
    val unit: SpeedUnit? = null,
    val theme: ThemeChoice? = null,
    val presets: List<Double>? = null,
    val stepGoal: Int? = null,
    val tiles: List<Tile>? = null,
    val goalBar: Boolean? = null,
)

/** A file that was read and checked from start to end. [settings] is null for a CSV. */
data class Backup(val walks: List<Session>, val settings: BackupSettings?)

/** [message] is shown to the user as it is. */
class BackupException(message: String) : Exception(message)

fun writeBackup(walks: List<Session>, s: BackupSettings): String = buildString {
    append(HEADER).append(',').append(VERSION).append('\n')
    fun set(name: String, v: String?) { if (v != null) append("set,").append(name).append(',').append(v).append('\n') }
    set("units", s.unit?.let { if (it == SpeedUnit.KMH) "kmh" else "mph" })
    set("theme", s.theme?.name)
    set("presets", s.presets?.joinToString(";"))
    set("stepGoal", s.stepGoal?.toString())
    set("tiles", s.tiles?.joinToString(";") { it.name })
    set("goalBar", s.goalBar?.toString())
    for (w in walks.sortedBy { it.start }) {
        append(listOf("walk", w.start, w.seconds, w.distance, w.energy ?: "", w.steps ?: "", w.avgSpeed, w.maxSpeed, if (w.approx) 1 else 0).joinToString(","))
        append('\n')
    }
    append("end,").append(walks.size).append('\n')
}

/** Read a backup, or a CSV that OpenPad exported. Throws [BackupException] if anything in it is off. */
fun readBackup(text: String, zone: ZoneId = ZoneId.systemDefault()): Backup {
    val lines = text.removePrefix("\uFEFF").split('\n').map { it.trim() }.dropLastWhile { it.isEmpty() }
    val first = lines.firstOrNull() ?: throw BackupException("This file is empty.")
    return when {
        first.startsWith("$HEADER,") -> readOwn(lines)
        first == CSV_HEADER -> readCsv(lines, zone)
        else -> throw BackupException("This isn't an OpenPad backup or CSV export.")
    }
}

private fun damaged(line: Int): Nothing = throw BackupException("This file is damaged (line ${line + 1}).")

private fun readOwn(lines: List<String>): Backup {
    val version = lines[0].substringAfter(',').toIntOrNull() ?: damaged(0)
    if (version > VERSION) throw BackupException("This backup is from a newer OpenPad. Update the app first.")
    if (version < 1) damaged(0)
    val end = lines.last().split(',')
    if (end[0] != "end") throw BackupException("This backup is incomplete: the end of the file is missing.")
    val walks = ArrayList<Session>()
    var s = BackupSettings()
    for (i in 1 until lines.lastIndex) {
        val f = lines[i].split(',')
        when (f[0]) {
            "set" -> s = (if (f.size == 3) setting(s, f[1], f[2]) else null) ?: damaged(i)
            "walk" -> walks += (if (f.size == 9) walk(f) else null) ?: damaged(i)
            else -> damaged(i)
        }
    }
    if (end.size != 2 || end[1].toIntOrNull() != walks.size) throw BackupException("This backup is incomplete: some walks are missing.")
    if (walks.distinctBy { it.start }.size != walks.size) throw BackupException("This file is damaged: it has the same walk twice.")
    return Backup(walks, s)
}

/** [s] with one more setting, or null if the value makes no sense. */
private fun setting(s: BackupSettings, name: String, v: String): BackupSettings? = when (name) {
    "units" -> when (v) { "mph" -> s.copy(unit = SpeedUnit.MPH); "kmh" -> s.copy(unit = SpeedUnit.KMH); else -> null }
    "theme" -> ThemeChoice.entries.firstOrNull { it.name == v }?.let { s.copy(theme = it) }
    "presets" -> v.split(';').map { it.toDoubleOrNull() ?: return null }.takeIf(::validPresets)?.let { s.copy(presets = it) }
    "stepGoal" -> v.toIntOrNull()?.takeIf { it in STEP_GOALS }?.let { s.copy(stepGoal = it) }
    "tiles" -> v.split(';').map { n -> Tile.entries.firstOrNull { it.name == n } ?: return null }
        .takeIf { it.distinct().size == it.size && it.size <= MAX_TILES }?.let { s.copy(tiles = it) }
    "goalBar" -> v.toBooleanStrictOrNull()?.let { s.copy(goalBar = it) }
    else -> null
}

/** Null if [text] isn't blank and isn't a number: tells "no value" from "bad value". */
private fun optional(text: String): Pair<Int?, Boolean> = if (text.isEmpty()) null to true else text.toIntOrNull().let { it to (it != null) }

private fun walk(f: List<String>): Session? {
    val (energy, okE) = optional(f[4])
    val (steps, okS) = optional(f[5])
    if (!okE || !okS || f[8] !in listOf("0", "1")) return null
    return Session(
        start = f[1].toLongOrNull() ?: return null, seconds = f[2].toIntOrNull() ?: return null, distance = f[3].toIntOrNull() ?: return null,
        energy = energy, steps = steps, avgSpeed = f[6].toDoubleOrNull() ?: return null, maxSpeed = f[7].toDoubleOrNull() ?: return null,
        approx = f[8] == "1",
    ).takeIf { sane(it) }
}

private const val YEAR_2100 = 4_102_444_800_000L
private const val BIG = 100_000_000

/**
 * Wide limits on purpose: they catch nonsense, but any walk OpenPad ever saved must pass, even
 * one with a treadmill hiccup or a wrong phone clock. Otherwise it would spoil the whole backup.
 */
private fun sane(s: Session) =
    s.start in 0..YEAR_2100 && s.seconds in 0..BIG && s.distance in 0..BIG && (s.energy ?: 0) in 0..BIG && (s.steps ?: 0) in 0..BIG &&
        s.avgSpeed >= 0 && s.avgSpeed.isFinite() && s.maxSpeed >= 0 && s.maxSpeed.isFinite()

// ---------- CSV exports ----------
/** What toCsv() (and the web app's export) writes. */
private const val CSV_HEADER = "start,duration_s,distance_m,distance_mi,steps,kcal,avg_kmh,max_kmh,avg_mph"
private val CSV_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/**
 * A CSV holds everything about a walk except the seconds of its start time (and the
 * time zone), so its walks are marked [Session.approx].
 */
private fun readCsv(lines: List<String>, zone: ZoneId): Backup {
    val taken = HashSet<Long>()
    val walks = (1..lines.lastIndex).map { i ->
        val f = lines[i].split(',')
        if (f.size != 9) damaged(i)
        val at = runCatching { LocalDateTime.parse(f[0], CSV_TIME).atZone(zone).toInstant().toEpochMilli() }.getOrNull() ?: damaged(i)
        val w = walk(listOf("walk", "$at", f[1], f[2], f[5], f[4], f[6], f[7], "1")) ?: damaged(i)
        // The start is the key: keep two very short walks from the same minute apart.
        var start = w.start
        while (!taken.add(start)) start += 1000
        w.copy(start = start)
    }
    return Backup(walks, null)
}

// ---------- merging ----------
private const val MINUTE = 60_000L

/**
 * The walks of [incoming] that aren't in [have] yet, each once. Exact walks are the same when
 * they started at the same millisecond. A walk from a CSV matches one with the same time,
 * distance and steps that started within a day, a whole number of quarter hours apart: the
 * same minute, or the same minute seen from another time zone or across a clock change.
 */
fun newWalks(have: List<Session>, incoming: List<Session>): List<Session> {
    val starts = have.mapTo(HashSet()) { it.start }
    val alike = HashMap<Pair<Int, Int>, MutableList<Session>>()
    fun note(s: Session) { alike.getOrPut(s.seconds to s.distance) { ArrayList() } += s }
    have.forEach(::note)
    val out = ArrayList<Session>()
    for (w in incoming) {
        if (w.start in starts) continue
        // Walks from this same file are never each other's copies.
        if (alike[w.seconds to w.distance].orEmpty().any { (it.approx || w.approx) && sameRough(it, w) }) continue
        starts += w.start
        out += w
    }
    return out
}

private fun sameRough(a: Session, b: Session): Boolean {
    val apart = abs(Math.floorDiv(a.start, MINUTE) - Math.floorDiv(b.start, MINUTE))
    return a.steps == b.steps && apart % 15 == 0L && apart <= 26 * 60
}
