// Local troubleshooting log. Records device/protocol events only.
// Never stores personal details: event names are restricted to a fixed
// shape, values must be numbers/booleans/short strings, and strings are
// scrubbed of Bluetooth addresses, emails and long digit runs.
// Timestamps are seconds since app start, not wall-clock dates.
// Mirrors web/js/log.js.
package app.openpad.log

import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val MAX_ENTRIES = 500
private const val MAX_STR = 120
private val EVENT_RE = Regex("^[a-z][a-z0-9]*(\\.[a-z0-9]+)*$")
private val KEY_RE = Regex("^[a-zA-Z][a-zA-Z0-9]{0,23}$")
private val MAC_RE = Regex("\\b([0-9a-fA-F]{2}[:-]){5}([0-9a-fA-F]{2})\\b")
private val EMAIL_RE = Regex("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")
private val LONG_DIGITS_RE = Regex("\\d{7,}")

fun scrub(s: String): String = s
    .replace(MAC_RE) { "XX:XX:XX:XX:" + it.value.takeLast(5).replace('-', ':').uppercase() }
    .replace(EMAIL_RE, "[redacted]")
    .replace(LONG_DIGITS_RE, "[redacted]")
    .take(MAX_STR)

data class LogEntry(val t: Double, val e: String, val detail: List<Pair<String, String>>) {
    fun line() = "+%.1fs %s".format(java.util.Locale.US, t, e) +
        detail.joinToString("") { (k, v) -> " $k=$v" }
}

private fun clean(detail: Array<out Pair<String, Any?>>): List<Pair<String, String>> =
    detail.take(12).mapNotNull { (k, v) ->
        if (!KEY_RE.matches(k)) return@mapNotNull null
        val s = when (v) {
            is Double -> if (v.isFinite()) fmtNum(Math.round(v * 1000) / 1000.0) else "null"
            is Float -> fmtNum(Math.round(v * 1000) / 1000.0)
            is Int, is Long, is Short, is Byte -> v.toString()
            is Boolean -> v.toString()
            is String -> scrub(v).replace('\n', ' ')
            else -> return@mapNotNull null // objects, lists etc. are dropped
        }
        k to s
    }

private fun fmtNum(d: Double) = if (d == Math.floor(d) && !d.isInfinite()) d.toLong().toString() else d.toString()

/**
 * @param file where the log is kept (null = memory only, for tests). It's read and trimmed
 *   once, on the log thread at start-up; after that new lines are only appended to it.
 * @param now monotonic clock in ms
 */
class AppLog(private val file: File? = null, private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val t0 = now()
    private val entries = ArrayDeque<LogEntry>()
    private val unsaved = ArrayList<LogEntry>() // added but not yet in the file
    private val io = if (file != null) Executors.newSingleThreadScheduledExecutor { Thread(it, "log").apply { isDaemon = true } } else null
    @Volatile private var saveQueued = false
    @Volatile private var previous: String = "" // text from earlier runs, loaded once (log thread)
    private var appended = 0 // lines appended since the file was last rewritten (log thread only)

    /** Goes up whenever the text changes, so a view can tell when to refresh. */
    @Volatile var version = 0L
        private set

    init {
        io?.execute { load() }
    }

    fun add(event: String, vararg detail: Pair<String, Any?>) {
        val e = if (EVENT_RE.matches(event)) event else "invalid.event"
        val entry = LogEntry(Math.round((now() - t0) / 100.0) / 10.0, e, clean(detail))
        synchronized(this) {
            entries.addLast(entry)
            while (entries.size > MAX_ENTRIES) entries.removeFirst()
            if (io != null) unsaved.add(entry)
            version++
        }
        scheduleSave()
    }

    fun entries(): List<LogEntry> = synchronized(this) { entries.toList() }

    /** Lines from this run, preceded by earlier runs (a blank line between runs). */
    fun text(): String {
        val cur = entries().joinToString("\n") { it.line() }
        val all = listOf(previous, cur).filter { it.isNotBlank() }.joinToString("\n\n")
        return all.lines().takeLast(MAX_ENTRIES + 20).joinToString("\n").trim()
    }

    /** The last [n] lines of [text]. */
    fun tail(n: Int): String = text().lines().takeLast(n).joinToString("\n")

    fun clear() {
        synchronized(this) { entries.clear(); unsaved.clear(); previous = ""; version++ }
        // Also clears what an unfinished start-up load would bring back (same thread, in order).
        io?.execute { previous = ""; appended = 0; file?.delete() }
    }

    private fun scheduleSave() {
        val io = io ?: return
        if (saveQueued) return
        saveQueued = true
        io.schedule({ saveQueued = false; save() }, 1, TimeUnit.SECONDS)
    }

    fun flush() { io?.execute { save() } }

    /** Wait until the log thread has finished what's queued so far (tests). */
    fun awaitIdle() { io?.submit {}?.get(5, TimeUnit.SECONDS) }

    /** Start-up, on the log thread: keep the last [MAX_ENTRIES] lines of earlier runs, and trim the file to them. */
    private fun load() {
        val f = file ?: return
        if (!f.exists()) return
        val prev = runCatching { f.readText() }.getOrDefault("").lines().takeLast(MAX_ENTRIES).joinToString("\n").trim()
        previous = prev
        synchronized(this) { version++ }
        rewrite(f, if (prev.isEmpty()) "" else prev + "\n\n")
    }

    /** Append the new lines. A long run is rewritten (trimmed) now and then so the file stays small. */
    private fun save() {
        val f = file ?: return
        val lines = synchronized(this) { unsaved.toList().also { unsaved.clear() } }
        if (lines.isEmpty()) return
        appended += lines.size
        if (appended > MAX_ENTRIES * 4) {
            appended = 0
            rewrite(f, text() + "\n")
        } else {
            runCatching { f.appendText(lines.joinToString("") { it.line() + "\n" }) }
        }
    }

    private fun rewrite(f: File, text: String) {
        runCatching {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(text)
            tmp.renameTo(f)
        }
    }
}
