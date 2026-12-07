// FTMS (Bluetooth Fitness Machine Service) encode/decode.
// Pure Kotlin: no Android types, so it runs in plain JVM unit tests.
// All multi-byte values are little-endian. Mirrors web/js/parse.js.
package app.openpad.ftms

import java.util.UUID
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

fun uuid16(short: Int): UUID = UUID.fromString("0000%04x-0000-1000-8000-00805f9b34fb".format(short))

object Uuids {
    val FTMS: UUID = uuid16(0x1826)
    val TREADMILL_DATA: UUID = uuid16(0x2acd)
    val SPEED_RANGE: UUID = uuid16(0x2ad4)
    val CONTROL_POINT: UUID = uuid16(0x2ad9)
    val MACHINE_STATUS: UUID = uuid16(0x2ada)
    val CCCD: UUID = uuid16(0x2902)

    val DEVICE_INFO: UUID = uuid16(0x180a)
    val DEVICE_INFO_FIELDS = listOf(
        "model" to uuid16(0x2a24), "firmware" to uuid16(0x2a26),
        "hardware" to uuid16(0x2a27), "software" to uuid16(0x2a28),
    ) // serial number (0x2A25) is deliberately never read

    // KingSmith "FTMS supplement" service, as cached by Android for the C2S.
    val KS_SUPPLEMENT: UUID = UUID.fromString("24e2521c-f63b-48ed-85be-c5330a00fdf7")
    val KS_NOTIFY: UUID = UUID.fromString("24e2521c-f63b-48ed-85be-c5330b00fdf7")
    val KS_WRITE: UUID = UUID.fromString("24e2521c-f63b-48ed-85be-c5330d00fdf7")
    // Unknown service on the C2S, probably the Bluetooth chip vendor's.
    val VENDOR: UUID = UUID.fromString("5833ff01-9b8b-5191-6142-22a4536ef123")
    val VENDOR_NOTIFY: UUID = UUID.fromString("5833ff03-9b8b-5191-6142-22a4536ef123")
}

object Op {
    const val REQUEST_CONTROL = 0x00
    const val RESET = 0x01
    const val SET_SPEED = 0x02
    const val START = 0x07
    const val STOP_PAUSE = 0x08
    const val RESPONSE = 0x80

    fun name(op: Int) = when (op) {
        REQUEST_CONTROL -> "control"; SET_SPEED -> "speed"; START -> "start"
        STOP_PAUSE -> "stop"; RESET -> "reset"; else -> "other"
    }
}

val RESULT_TEXT = mapOf(1 to "ok", 2 to "not supported", 3 to "invalid value", 4 to "failed", 5 to "not permitted")

fun ByteArray.toHex(): String = joinToString(" ") { "%02x".format(it.toInt() and 0xff) }
fun hex(s: String): ByteArray = s.split(' ').filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()

/** JavaScript-style Math.round (half up), so results match the web app exactly. */
internal fun roundHalfUp(x: Double): Double = floor(x + 0.5)
internal fun round2(x: Double) = roundHalfUp(x * 100) / 100

/** One Treadmill Data (0x2ACD) notification. Only fields the packet contains are non-null. */
data class TreadmillData(
    val speed: Double? = null, val avgSpeed: Double? = null, val distance: Int? = null,
    val incline: Double? = null, val ramp: Double? = null,
    val elevationUp: Double? = null, val elevationDown: Double? = null,
    val pace: Double? = null, val avgPace: Double? = null,
    val energy: Int? = null, val energyPerHour: Int? = null, val energyPerMin: Int? = null,
    val heartRate: Int? = null, val met: Double? = null,
    val elapsed: Int? = null, val remaining: Int? = null,
    val force: Int? = null, val power: Int? = null,
    val steps: Int? = null,
)

private class Reader(val b: ByteArray, var i: Int) {
    val left get() = b.size - i
    fun u8() = b[i++].toInt() and 0xff
    fun u16() = u8() or (u8() shl 8)
    fun s16() = u16().toShort().toInt()
    fun u24() = u16() or (u8() shl 16)
}

// Field sizes by flag bit. Bit 13 is not FTMS 1.0: the C2S sends a step count there.
private val SIZE = intArrayOf(2, 2, 3, 4, 4, 1, 1, 5, 1, 1, 2, 2, 4, 3)

fun parseTreadmillData(v: ByteArray): TreadmillData {
    if (v.size < 2) return TreadmillData()
    val flags = (v[0].toInt() and 0xff) or ((v[1].toInt() and 0xff) shl 8)
    val r = Reader(v, 2)
    var d = TreadmillData()
    for (bit in 0..13) {
        // Bit 0 is inverted: speed is present when it is 0.
        val present = if (bit == 0) flags and 1 == 0 else flags and (1 shl bit) != 0
        if (!present) continue
        if (r.left < SIZE[bit]) break // truncated packet: keep what we have
        d = when (bit) {
            0 -> d.copy(speed = r.u16() / 100.0)
            1 -> d.copy(avgSpeed = r.u16() / 100.0)
            2 -> d.copy(distance = r.u24())
            3 -> d.copy(incline = r.s16() / 10.0, ramp = r.s16() / 10.0)
            4 -> d.copy(elevationUp = r.u16() / 10.0, elevationDown = r.u16() / 10.0)
            5 -> d.copy(pace = r.u8() / 10.0)
            6 -> d.copy(avgPace = r.u8() / 10.0)
            7 -> {
                val t = r.u16(); val h = r.u16(); val m = r.u8()
                d.copy(
                    energy = t.takeIf { it != 0xffff },
                    energyPerHour = h.takeIf { it != 0xffff },
                    energyPerMin = m.takeIf { it != 0xff },
                )
            }
            8 -> d.copy(heartRate = r.u8())
            9 -> d.copy(met = r.u8() / 10.0)
            10 -> d.copy(elapsed = r.u16())
            11 -> d.copy(remaining = r.u16())
            12 -> d.copy(force = r.s16(), power = r.s16())
            else -> d.copy(steps = r.u24())
        }
    }
    return d
}

/** Supported Speed Range (0x2AD4), in km/h. */
data class SpeedRange(val min: Double, val max: Double, val step: Double) {
    companion object {
        val DEFAULT = SpeedRange(0.5, 6.0, 0.1)
    }
}

fun parseSpeedRange(v: ByteArray): SpeedRange? {
    if (v.size < 6) return null
    val r = Reader(v, 0)
    val mn = r.u16() / 100.0; val mx = r.u16() / 100.0; val st = r.u16() / 100.0
    return SpeedRange(mn, mx, if (st == 0.0) 0.1 else st)
}

data class ControlResponse(val opcode: Int, val result: Int) {
    val ok get() = result == 1
    val text get() = RESULT_TEXT[result] ?: "code $result"
}

/** Control Point indication: [0x80, request opcode, result]. */
fun parseControlResponse(v: ByteArray): ControlResponse? {
    if (v.size < 3 || (v[0].toInt() and 0xff) != Op.RESPONSE) return null
    return ControlResponse(v[1].toInt() and 0xff, v[2].toInt() and 0xff)
}

sealed class Status(val type: String) {
    data object Reset : Status("reset")
    data class Stopped(val safety: Boolean = false) : Status("stopped")
    data object Paused : Status("paused")
    data object Started : Status("started")
    data class TargetSpeed(val kmh: Double) : Status("targetSpeed")
    data object ControlLost : Status("controlLost")
    data class Unknown(val op: Int?) : Status("unknown")
}

/** Fitness Machine Status (0x2ADA). */
fun parseStatus(v: ByteArray): Status {
    if (v.isEmpty()) return Status.Unknown(null)
    return when (val op = v[0].toInt() and 0xff) {
        0x01 -> Status.Reset
        0x02 -> if (v.size > 1 && v[1].toInt() == 2) Status.Paused else Status.Stopped()
        0x03 -> Status.Stopped(safety = true)
        0x04 -> Status.Started
        0x05 -> if (v.size >= 3) Status.TargetSpeed(Reader(v, 1).u16() / 100.0) else Status.Unknown(op)
        0xff -> Status.ControlLost
        else -> Status.Unknown(op)
    }
}

/** Round to the device step and clamp to its range. */
fun clampSpeed(kmh: Double, range: SpeedRange?): Double {
    val r = range ?: SpeedRange.DEFAULT
    val stepped = roundHalfUp(kmh / r.step) * r.step
    return round2(min(r.max, max(r.min, stepped)))
}

object Cmd {
    fun requestControl() = byteArrayOf(Op.REQUEST_CONTROL.toByte())
    fun start() = byteArrayOf(Op.START.toByte())
    fun stop() = byteArrayOf(Op.STOP_PAUSE.toByte(), 0x01)
    fun pause() = byteArrayOf(Op.STOP_PAUSE.toByte(), 0x02)
    fun setSpeed(kmh: Double, range: SpeedRange?): ByteArray {
        val v = roundHalfUp(clampSpeed(kmh, range) * 100).toInt()
        return byteArrayOf(Op.SET_SPEED.toByte(), (v and 0xff).toByte(), (v shr 8).toByte())
    }
}

/**
 * KingSmith "FTMS supplement" commands, recovered from KS Fit 6.6.5
 * (see docs/private-channel.md). Written to KS_WRITE, replies on KS_NOTIFY.
 * Frame: [group, 0x00, length, payload..., checksum], checksum = sum & 0xFF.
 * Groups: 0x71 system, 0x72 properties, 0x73 events, 0x74 OTA, 0x75 actions.
 *
 * OpenPad builds property READS and the unlock handshake. Set, OTA and
 * action commands are intentionally not implemented (switching to auto mode
 * would be a set: see the ksfit repo's docs/auto-mode.md).
 */
object Supplement {
    const val SYSTEM = 0x71
    const val PROPERTY = 0x72
    const val EVENT = 0x73

    val PROPERTIES = mapOf(
        1 to "unit", 2 to "autoStop", 3 to "realTimePace", 4 to "motorVersion", 5 to "errCode",
        6 to "childLock", 7 to "maxLimitSpeed", 8 to "otherSwitch", 9 to "readOnly",
        10 to "modeStatus", 11 to "maxSpeed", 12 to "zoneTime", 13 to "lightColor",
    )

    fun wrap(vararg body: Int): ByteArray {
        val sum = body.sum() and 0xff
        return (body.toList() + sum).map { it.toByte() }.toByteArray()
    }

    /** Properties OpenPad may READ: motorVersion, errCode, readOnly, modeStatus. */
    val READABLE = setOf(4, 5, 9, 10)

    /** Read one property (op 0x00). Writing (op 0x01) is never built. */
    fun readProperty(id: Int): ByteArray {
        require(id in READABLE) { "only motorVersion, errCode, readOnly and modeStatus may be read" }
        return wrap(PROPERTY, 0x00, 0x01, id)
    }

    /** One property from a read reply: errCode 0 = OK, anything else = the treadmill refused. */
    data class Prop(val id: Int, val errCode: Int, val value: Int)

    /**
     * Property [id] from a read reply, or null. Layout from KS Fit's
     * `_parseProperties`: [0x72, 0x80 (read reply), len, then len/4 entries of
     * (id, errCode, lo, hi), checksum]; value = lo | hi << 8.
     */
    fun propertyValue(reply: ByteArray, id: Int): Prop? {
        val b = reply.map { it.toInt() and 0xff }
        if (b.size < 3 || b[0] != PROPERTY || b[1] != 0x80) return null
        for (n in 0 until b[2] / 4) {
            val i = 3 + 4 * n
            if (i + 3 >= b.size) break
            if (b[i] == id) return Prop(id, b[i + 1], b[i + 2] or (b[i + 3] shl 8))
        }
        return null
    }

    /**
     * The unlock handshake KS Fit sends after connecting (`FTMSSupplement.unlockCmd`):
     * 71 00 05 r k0 k1 k2 k3 cs, where k = (last 4 chars of the BLE name, read
     * little-endian) + r, sent little-endian. It changes no setting.
     */
    fun unlock(deviceName: String, r: Int): ByteArray {
        require(r in 0..254)
        val tail = deviceName.takeLast(4).toByteArray(Charsets.US_ASCII)
        var base = 0L
        tail.reversed().forEach { base = (base shl 8) or (it.toLong() and 0xff) }
        val k = base + r
        return wrap(SYSTEM, 0x00, 0x05, r, (k and 0xff).toInt(), ((k shr 8) and 0xff).toInt(), ((k shr 16) and 0xff).toInt(), ((k shr 24) and 0xff).toInt())
    }

    /** Unlock reply (`_parseSystemInfo`): 71 80 00 … = accepted. Null if it isn't an unlock reply. */
    fun unlockAccepted(reply: ByteArray): Boolean? {
        val b = reply.map { it.toInt() and 0xff }
        if (b.size < 3 || b[0] != SYSTEM || b[1] != 0x80) return null
        return b[2] == 0
    }

    data class ModeStatus(val mode: String, val autoSupported: Boolean)

    /** modeStatus (property 10): bits 5–7 = mode, bit 8 = auto mode supported (KS Fit `_setPropertyToBlueModel`). */
    fun modeStatus(v: Int) = ModeStatus(
        mode = when (((v and 0xff) shr 5) and 7) { 0 -> "manual"; 1 -> "auto"; 2 -> "standby"; 3 -> "course"; 4 -> "program"; else -> "unknown" },
        autoSupported = (v shr 8) and 1 == 1,
    )

    fun checksumOk(v: ByteArray): Boolean =
        v.size >= 2 && (v.dropLast(1).sumOf { it.toInt() and 0xff } and 0xff) == (v.last().toInt() and 0xff)
}
