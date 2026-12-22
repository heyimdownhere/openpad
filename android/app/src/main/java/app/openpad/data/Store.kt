// On-device storage: session history in SQLite, settings in SharedPreferences.
// Nothing here is ever backed up or synced (allowBackup=false, no network permission).
package app.openpad.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.openpad.ftms.SpeedUnit
import app.openpad.health.HealthSync
import app.openpad.ftms.fromSpeed
import app.openpad.ftms.round2
import app.openpad.session.DEFAULT_GOAL_M
import app.openpad.session.Goal
import app.openpad.session.GoalKind
import app.openpad.session.Session

/** Version 2 (walks from a CSV) added the approx column. */
class SessionStore(context: Context) : SQLiteOpenHelper(context, "openpad.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE sessions (
                start INTEGER PRIMARY KEY, seconds INTEGER NOT NULL, distance INTEGER NOT NULL,
                energy INTEGER, steps INTEGER, avg_speed REAL NOT NULL, max_speed REAL NOT NULL,
                approx INTEGER NOT NULL DEFAULT 0)"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) db.execSQL("ALTER TABLE sessions ADD COLUMN approx INTEGER NOT NULL DEFAULT 0")
    }

    private fun values(s: Session) = ContentValues().apply {
        put("start", s.start); put("seconds", s.seconds); put("distance", s.distance)
        put("energy", s.energy); put("steps", s.steps)
        put("avg_speed", s.avgSpeed); put("max_speed", s.maxSpeed); put("approx", if (s.approx) 1 else 0)
    }

    fun add(s: Session) {
        writableDatabase.insertWithOnConflict("sessions", null, values(s), SQLiteDatabase.CONFLICT_REPLACE)
    }

    /**
     * Add the walks that aren't here yet, all or none. Walks already here are never changed
     * or removed. Returns how many were added.
     */
    fun merge(incoming: List<Session>): Int {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val new = newWalks(all(), incoming)
            for (s in new) db.insertOrThrow("sessions", null, values(s))
            db.setTransactionSuccessful()
            return new.size
        } finally {
            db.endTransaction()
        }
    }

    fun remove(start: Long) {
        writableDatabase.delete("sessions", "start = ?", arrayOf(start.toString()))
    }

    fun all(): List<Session> = readableDatabase.rawQuery(
        "SELECT start, seconds, distance, energy, steps, avg_speed, max_speed, approx FROM sessions ORDER BY start DESC", null
    ).use { c ->
        buildList {
            while (c.moveToNext()) add(
                Session(
                    start = c.getLong(0), seconds = c.getInt(1), distance = c.getInt(2),
                    energy = if (c.isNull(3)) null else c.getInt(3),
                    steps = if (c.isNull(4)) null else c.getInt(4),
                    avgSpeed = c.getDouble(5), maxSpeed = c.getDouble(6), approx = c.getInt(7) != 0,
                )
            )
        }
    }
}

const val DEFAULT_STEP_GOAL = 8000
val STEP_GOALS = 1000..50000

/** Three speeds (km/h) a treadmill can walk at. */
fun validPresets(l: List<Double>) = l.size == 3 && l.all { it > 0 && it < 20 }

enum class ThemeChoice { AUTO, OLED, NAVY }

/** What the walk screen can show. Order on screen = order in the user's list. */
enum class Tile { SPEED, TIME, DISTANCE, STEPS, KCAL, PACE, AVG_SPEED, MAX_SPEED, CADENCE, GOAL_LEFT, CLOCK }

/** First tile is shown huge, the next two large, the rest small in pairs. */
const val MAX_TILES = 7
val DEFAULT_TILES = listOf(Tile.SPEED, Tile.TIME, Tile.DISTANCE, Tile.STEPS, Tile.KCAL)

/** Saved tile list → tiles; unknown names and duplicates are dropped, junk gives the default. */
fun parseTiles(s: String?): List<Tile> {
    if (s == null) return DEFAULT_TILES
    val l = s.split(',').mapNotNull { n -> Tile.entries.firstOrNull { it.name == n } }.distinct().take(MAX_TILES)
    return l.ifEmpty { DEFAULT_TILES }
}

/** The default presets: 1.5 / 2.5 / 3.7 mph, stored in km/h. */
val DEFAULT_PRESETS: List<Double> = listOf(1.5, 2.5, 3.7).map { round2(fromSpeed(it, SpeedUnit.MPH)) }

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("openpad", Context.MODE_PRIVATE)

    var unit: SpeedUnit
        get() = if (p.getString("units", "mph") == "kmh") SpeedUnit.KMH else SpeedUnit.MPH
        set(v) = p.edit().putString("units", if (v == SpeedUnit.KMH) "kmh" else "mph").apply()

    var theme: ThemeChoice
        get() = runCatching { ThemeChoice.valueOf(p.getString("theme", "AUTO")!!) }.getOrDefault(ThemeChoice.AUTO)
        set(v) = p.edit().putString("theme", v.name).apply()

    var presets: List<Double>
        get() = p.getString("presets.kmh", null)?.split(',')?.mapNotNull { it.toDoubleOrNull() }
            ?.takeIf(::validPresets) ?: DEFAULT_PRESETS
        set(v) = p.edit().putString("presets.kmh", v.joinToString(",")).apply()

    /** Daily step goal shown on the walk screen. */
    var stepGoal: Int
        get() = p.getInt("stepGoal", DEFAULT_STEP_GOAL).takeIf { it in STEP_GOALS } ?: DEFAULT_STEP_GOAL
        set(v) = p.edit().putInt("stepGoal", v).apply()

    /** Walk screen: which stats show, in order. */
    var tiles: List<Tile>
        get() = parseTiles(p.getString("walk.tiles", null))
        set(v) = p.edit().putString("walk.tiles", v.joinToString(",") { it.name }).apply()

    /** Walk screen: show the daily step goal bar. */
    var goalBar: Boolean
        get() = p.getBoolean("walk.goalBar", true)
        set(v) = p.edit().putBoolean("walk.goalBar", v).apply()

    /** The last goal picked for a walk, offered again next time. */
    var goal: Goal
        get() = Goal(
            if (p.getString("goal.kind", null) == GoalKind.STEPS.name) GoalKind.STEPS else GoalKind.DISTANCE,
            p.getInt("goal.meters", DEFAULT_GOAL_M).takeIf { it in 1..100_000 } ?: DEFAULT_GOAL_M,
            p.getBoolean("goal.stop", true),
        )
        set(v) = p.edit().putString("goal.kind", v.kind.name).putBoolean("goal.stop", v.stop)
            .apply { if (v.kind == GoalKind.DISTANCE) putInt("goal.meters", v.amount) }.apply()

    /** The settings a backup carries. Not the treadmill, your weight, or Health Connect (it needs its permissions first). */
    fun forBackup() = BackupSettings(unit, theme, presets, stepGoal, tiles, goalBar)

    fun restore(s: BackupSettings) {
        s.unit?.let { unit = it }; s.theme?.let { theme = it }; s.presets?.let { presets = it }
        s.stepGoal?.let { stepGoal = it }; s.tiles?.let { tiles = it }; s.goalBar?.let { goalBar = it }
    }

    /** Health Connect: On (in + out), send only, or off. */
    var healthSync: HealthSync
        get() = runCatching { HealthSync.valueOf(p.getString("health.sync", "OFF")!!) }.getOrDefault(HealthSync.OFF)
        set(v) = p.edit().putString("health.sync", v.name).apply()

    /** Your weight (kg) as last read from Health Connect, so walks saved in the background still use it. */
    var weightKg: Double?
        get() = p.getFloat("weight.kg", 0f).toDouble().takeIf { it > 0 }
        set(v) = p.edit().putFloat("weight.kg", (v ?: 0.0).toFloat()).apply()

    /** Fine remote steps: turn each remote press into a 0.1 step (needs the treadmill to report presses). */
    var fineRemote: Boolean
        get() = p.getBoolean("remote.fine", false)
        set(v) = p.edit().putBoolean("remote.fine", v).apply()

    var listenPrivate: Boolean
        get() = p.getBoolean("listenPrivate", false)
        set(v) = p.edit().putBoolean("listenPrivate", v).apply()

    /** Last treadmill, so the next launch connects without scanning. Stays on the phone. */
    var lastAddress: String?
        get() = p.getString("device.address", null)
        set(v) = p.edit().putString("device.address", v).apply()

    var lastName: String?
        get() = p.getString("device.name", null)
        set(v) = p.edit().putString("device.name", v).apply()
}
