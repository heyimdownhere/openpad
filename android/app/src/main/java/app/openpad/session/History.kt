// Pure helpers over saved sessions: totals and CSV. Mirrors web/js/store.js.
package app.openpad.session

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

data class Totals(val seconds: Int = 0, val distance: Int = 0, val energy: Int = 0, val steps: Int = 0, val count: Int = 0)

/** Totals for sessions that started at or after [since] (ms). */
fun totals(sessions: List<Session>, since: Long): Totals =
    sessions.filter { it.start >= since }.fold(Totals()) { t, s ->
        Totals(t.seconds + s.seconds, t.distance + s.distance, t.energy + (s.energy ?: 0), t.steps + (s.steps ?: 0), t.count + 1)
    }

fun startOfDay(ms: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
    Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

/** Monday 00:00 of the week containing [ms]. */
fun startOfWeek(ms: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
    val day: LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(zone).toInstant().toEpochMilli()
}

private val CSV_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

private fun num(x: Double): String = if (x == Math.floor(x)) x.toLong().toString() else x.toString()

fun toCsv(sessions: List<Session>, zone: ZoneId = ZoneId.systemDefault()): String {
    val sb = StringBuilder("start,duration_s,distance_m,distance_mi,steps,kcal,avg_kmh,max_kmh,avg_mph\n")
    for (s in sessions.sortedBy { it.start }) {
        sb.append(CSV_TIME.format(Instant.ofEpochMilli(s.start).atZone(zone))).append(',')
            .append(s.seconds).append(',')
            .append(s.distance).append(',')
            .append("%.2f".format(java.util.Locale.US, s.distance / 1609.344)).append(',')
            .append(s.steps?.toString() ?: "").append(',')
            .append(s.energy?.toString() ?: "").append(',')
            .append(num(s.avgSpeed)).append(',')
            .append(num(s.maxSpeed)).append(',')
            .append("%.2f".format(java.util.Locale.US, s.avgSpeed / 1.609344)).append('\n')
    }
    return sb.toString()
}
