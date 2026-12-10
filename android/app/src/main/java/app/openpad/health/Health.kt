// Health Connect: Android's on-device health store (built in since Android 14).
// OpenPad writes each saved walk out (session + steps + distance + calories) and,
// when the user picks "On", reads today's total steps back in. Nothing here
// touches the network; Health Connect itself keeps the data on the phone.
// The log records only that a sync happened, never step counts or other values.
package app.openpad.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import app.openpad.session.walkKcal
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import app.openpad.log.AppLog
import app.openpad.session.Session
import java.time.Instant
import java.time.ZoneId
import kotlin.reflect.KClass

/** The user's choice in Settings. */
enum class HealthSync { BOTH, OUT, OFF }

/** The Health Connect records one walk becomes. Pure, so it can be unit tested. */
data class WalkRecords(
    val start: Instant, val end: Instant, val steps: Long?, val meters: Double?, val kcal: Double?,
)

fun walkRecords(s: Session): WalkRecords {
    val start = Instant.ofEpochMilli(s.start)
    return WalkRecords(
        start = start,
        end = start.plusSeconds(maxOf(1, s.seconds).toLong()),
        steps = s.steps?.toLong()?.takeIf { it > 0 },
        meters = s.distance.toDouble().takeIf { it > 0 },
        kcal = s.energy?.toDouble()?.takeIf { it > 0 },
    )
}

/** Stable ids so writing the same walk twice updates it instead of duplicating it. */
fun recordId(start: Long, kind: String) = "openpad-$start-$kind"

class Health(private val ctx: Context, private val log: AppLog) {
    private val client by lazy { HealthConnectClient.getOrCreate(ctx) }

    @Volatile private var availableNow: Boolean? = null

    /** Whether Health Connect can be used (asked once, then cached; see [check]). */
    val available: Boolean
        get() = availableNow ?: check()

    /** Ask the system again (cheap, but not for every screen refresh). */
    fun check(): Boolean =
        (HealthConnectClient.getSdkStatus(ctx) == HealthConnectClient.SDK_AVAILABLE).also { availableNow = it }

    companion object {
        private val TYPES: List<KClass<out Record>> = listOf(
            ExerciseSessionRecord::class, StepsRecord::class, DistanceRecord::class, TotalCaloriesBurnedRecord::class,
        )
        val WRITE: Set<String> = TYPES.map { HealthPermission.getWritePermission(it) }.toSet()
        val READ: Set<String> = setOf(HealthPermission.getReadPermission(StepsRecord::class))

        /** Optional: your weight for walk calories, and saving the active part of them. */
        val READ_WEIGHT = HealthPermission.getReadPermission(WeightRecord::class)
        val WRITE_ACTIVE = HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class)
        val WEIGHT: Set<String> = setOf(READ_WEIGHT, WRITE_ACTIVE)

        fun permissionsFor(mode: HealthSync): Set<String> = when (mode) {
            HealthSync.BOTH -> WRITE + READ + WEIGHT
            HealthSync.OUT -> WRITE + WEIGHT
            HealthSync.OFF -> emptySet()
        }

        private const val VERSION = 1L
    }

    suspend fun granted(): Set<String> =
        if (available) client.permissionController.getGrantedPermissions() else emptySet()

    /**
     * Write one walk. Safe to repeat: records are keyed by the walk's start time.
     * With your weight ([kg]), calories are worked out from it (total and active);
     * otherwise the treadmill's own total is used.
     */
    suspend fun write(s: Session, kg: Double? = null) {
        val calc = walkKcal(s.distance, s.seconds, kg)
        val w = walkRecords(s).let { r -> calc?.let { r.copy(kcal = it.total) } ?: r }
        val canActive = calc != null && WRITE_ACTIVE in granted()
        val zone = ZoneId.systemDefault().rules
        val so = zone.getOffset(w.start)
        val eo = zone.getOffset(w.end)
        // The treadmill isn't a phone or a watch; Health Connect has no type for it.
        val device = Device(Device.TYPE_UNKNOWN, "KingSmith", "WalkingPad")
        fun meta(kind: String) = Metadata.activelyRecorded(device, recordId(s.start, kind), VERSION)
        val records = buildList<Record> {
            add(ExerciseSessionRecord(w.start, so, w.end, eo, meta("session"),
                ExerciseSessionRecord.EXERCISE_TYPE_WALKING, "Treadmill walk"))
            w.steps?.let { add(StepsRecord(w.start, so, w.end, eo, it, meta("steps"))) }
            w.meters?.let { add(DistanceRecord(w.start, so, w.end, eo, Length.meters(it), meta("distance"))) }
            w.kcal?.let { add(TotalCaloriesBurnedRecord(w.start, so, w.end, eo, Energy.kilocalories(it), meta("kcal"))) }
            if (canActive) add(ActiveCaloriesBurnedRecord(w.start, so, w.end, eo, Energy.kilocalories(calc!!.active), meta("active")))
        }
        client.insertRecords(records)
        log.add("hc.write", "records" to records.size, "byWeight" to (calc != null))
    }

    /** Remove a walk that was deleted from OpenPad's history. */
    suspend fun delete(start: Long) {
        for ((type, kind) in listOf(
            ExerciseSessionRecord::class to "session", StepsRecord::class to "steps",
            DistanceRecord::class to "distance", TotalCaloriesBurnedRecord::class to "kcal",
        )) client.deleteRecords(type, emptyList(), listOf(recordId(start, kind)))
        if (WRITE_ACTIVE in granted()) client.deleteRecords(ActiveCaloriesBurnedRecord::class, emptyList(), listOf(recordId(start, "active")))
        log.add("hc.delete")
    }

    /**
     * Today's total steps from every app and device (Health Connect removes
     * overlaps between sources by the user's priority list), or null.
     */
    suspend fun stepsSince(start: Instant): Long? {
        val r = client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(start, Instant.now())))
        return r[StepsRecord.COUNT_TOTAL]
    }

    /** Your latest weight (kg) from Health Connect, e.g. typed into OpenHealth or from a scale; null if none or not allowed. */
    suspend fun latestWeightKg(): Double? {
        if (READ_WEIGHT !in granted()) return null
        val now = Instant.now()
        return client.readRecords(ReadRecordsRequest(WeightRecord::class,
            TimeRangeFilter.between(now.minusSeconds(365L * 86400), now), ascendingOrder = false, pageSize = 1))
            .records.firstOrNull()?.weight?.inKilograms
    }
}
