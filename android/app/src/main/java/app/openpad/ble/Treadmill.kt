// Bluetooth LE connection to an FTMS treadmill (the WalkingPad C2S).
// Mirrors web/js/ftms.js, plus native-only reliability: GATT op queue,
// auto-reconnect with backoff, and a lock-screen STOP via the service.
@file:SuppressLint("MissingPermission") // callers check BLUETOOTH_CONNECT first

package app.openpad.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import app.openpad.ftms.Cmd
import app.openpad.ftms.ControlResponse
import app.openpad.ftms.clampSpeed
import app.openpad.ftms.SpeedRange
import app.openpad.ftms.Status
import app.openpad.ftms.Supplement
import app.openpad.ftms.TreadmillData
import app.openpad.ftms.Uuids
import app.openpad.ftms.parseSpeedRange
import app.openpad.ftms.parseStatus
import app.openpad.ftms.parseTreadmillData
import app.openpad.ftms.toHex
import app.openpad.log.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID

enum class Conn { DISCONNECTED, CONNECTING, CONNECTED }

private val BACKOFF = longArrayOf(1000, 2000, 4000, 8000, 15000)

/** Stop retrying this long after the link drops, unless the belt was moving. */
private const val GIVE_UP_MS = 60_000L

class Treadmill(private val context: Context, private val log: AppLog, private val scope: CoroutineScope) {
    private val _state = MutableStateFlow(Conn.DISCONNECTED)
    val state: StateFlow<Conn> = _state.asStateFlow()
    private val _range = MutableStateFlow<SpeedRange?>(null)
    val range: StateFlow<SpeedRange?> = _range.asStateFlow()
    private val _data = MutableSharedFlow<TreadmillData>(extraBufferCapacity = 64)
    val data: SharedFlow<TreadmillData> = _data.asSharedFlow()
    private val _status = MutableSharedFlow<Status>(extraBufferCapacity = 16)
    val status: SharedFlow<Status> = _status.asSharedFlow()
    private val _supplement = MutableSharedFlow<ByteArray>(extraBufferCapacity = 16)

    /** Debug: subscribe to KingSmith's extra services and log what they send. */
    @Volatile var listenPrivate = false

    /** True while the user wants to be connected; drives auto-reconnect. */
    @Volatile var wanted = false
        private set

    /** Set by the app: was the belt moving when the link dropped? Then keep retrying. */
    @Volatile var beltMoving: () -> Boolean = { false }
    private var lostAt = 0L // when the link dropped; 0 while connected
    private val _gaveUp = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Fires when auto-reconnect gives up (treadmill asleep or off, belt stopped). */
    val gaveUp: SharedFlow<Unit> = _gaveUp.asSharedFlow()

    var deviceName: String? = null
        private set

    private val manager = context.getSystemService(BluetoothManager::class.java)
    private var device: BluetoothDevice? = null
    @Volatile private var gatt: BluetoothGatt? = null
    private var chars = mapOf<UUID, BluetoothGattCharacteristic>()
    private val gattQueue = GattQueue()
    private var attempt = 0
    private var retryJob: Job? = null
    private var setupJob: Job? = null
    private var lastDataLog = 0L
    private var supplementSubscribed = false
    private var supplementUnlocked = false   // per connection: the C2S ignores reads until unlocked

    val cp = ControlPoint(log, write = { bytes -> writeChar(Uuids.CONTROL_POINT, bytes) })

    val bluetoothOn get() = manager?.adapter?.isEnabled == true

    fun connect(address: String, name: String?) {
        if (demo) stopDemo()
        val adapter = manager?.adapter ?: return log.add("ble.error", "during" to "connect", "msg" to "no adapter")
        val dev = runCatching { adapter.getRemoteDevice(address) }.getOrNull()
            ?: return log.add("ble.error", "during" to "connect", "msg" to "bad address")
        if (device?.address != dev.address) {
            device = dev
            log.add("ble.device", "name" to (name ?: "unknown"))
        }
        deviceName = name
        wanted = true
        attempt = 0
        lostAt = 0
        retryJob?.cancel()
        open()
    }

    private fun open() {
        val dev = device ?: return
        if (gatt != null) return
        _state.value = Conn.CONNECTING
        log.add("ble.state", "state" to "connecting")
        gatt = dev.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    fun disconnect() {
        if (demo) return stopDemo()
        wanted = false
        retryJob?.cancel()
        val g = gatt
        if (g != null) g.disconnect() else _state.value = Conn.DISCONNECTED
        // If the stack never calls back, make sure we still end up closed.
        scope.launch { delay(1500); if (gatt === g && g != null) closeGatt("timeout") }
    }

    private fun closeGatt(reason: String) {
        val g = gatt ?: return
        gatt = null
        runCatching { g.close() }
        chars = emptyMap()
        supplementSubscribed = false
        supplementUnlocked = false
        setupJob?.cancel()
        gattQueue.failAll()
        cp.failPending("disconnected")
        if (_state.value != Conn.DISCONNECTED) {
            _state.value = Conn.DISCONNECTED
            log.add("ble.state", "state" to "disconnected", "why" to reason)
        }
        if (!wanted || device == null) return
        val t = System.currentTimeMillis()
        if (lostAt == 0L) lostAt = t
        if (!beltMoving() && t - lostAt >= GIVE_UP_MS) {
            wanted = false
            log.add("ble.gaveup", "afterS" to (t - lostAt) / 1000, "attempts" to attempt)
            _gaveUp.tryEmit(Unit)
            return
        }
        val delayMs = BACKOFF[minOf(attempt++, BACKOFF.size - 1)]
        log.add("ble.retry", "inMs" to delayMs, "attempt" to attempt)
        retryJob?.cancel()
        retryJob = scope.launch { delay(delayMs); if (wanted) open() }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (g !== gatt) return
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                if (!g.discoverServices()) scope.launch { closeGatt("discover failed") }
            } else {
                if (status != BluetoothGatt.GATT_SUCCESS) log.add("ble.error", "during" to "link", "status" to status)
                scope.launch { closeGatt(if (newState == BluetoothProfile.STATE_DISCONNECTED) "link" else "status $status") }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (g !== gatt) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                log.add("ble.error", "during" to "discover", "status" to status)
                g.disconnect(); return
            }
            setupJob = scope.launch { setup(g) }
        }

        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) =
            gattQueue.complete(value, status)

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) =
            gattQueue.complete(null, status)

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) =
            gattQueue.complete(null, status)

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            when (c.uuid) {
                Uuids.TREADMILL_DATA -> {
                    val now = System.currentTimeMillis()
                    if (now - lastDataLog >= 10_000) { lastDataLog = now; log.add("ftms.data", "hex" to value.toHex()) }
                    _data.tryEmit(parseTreadmillData(value))
                }
                Uuids.CONTROL_POINT -> cp.onResponse(value)
                Uuids.MACHINE_STATUS -> {
                    val ev = parseStatus(value)
                    log.add("ftms.status", "hex" to value.toHex(), "type" to ev.type)
                    if (ev is Status.ControlLost) scope.launch { runCatching { cp.command(Cmd.requestControl()) } }
                    _status.tryEmit(ev)
                }
                Uuids.KS_NOTIFY -> { privateLog("ks.rx", value); _supplement.tryEmit(value) }
                Uuids.VENDOR_NOTIFY -> privateLog("ks.vendor.rx", value)
            }
        }
    }

    // Collapse identical consecutive packets so the 500-entry log isn't flooded.
    private val lastPrivate = HashMap<String, Pair<String, Int>>()
    private fun privateLog(tag: String, value: ByteArray) {
        val hex = value.toHex()
        val (last, n) = lastPrivate[tag] ?: ("" to 0)
        if (hex == last) {
            lastPrivate[tag] = hex to n + 1
            if ((n + 1) % 20 == 0) log.add("$tag.repeat", "count" to n + 1)
            return
        }
        lastPrivate[tag] = hex to 0
        log.add(tag, "hex" to hex, "len" to value.size)
    }

    private suspend fun setup(g: BluetoothGatt) {
        try {
            val ftms = g.getService(Uuids.FTMS) ?: throw IOException("FTMS service missing")
            val found = HashMap<UUID, BluetoothGattCharacteristic>()
            for (u in listOf(Uuids.TREADMILL_DATA, Uuids.CONTROL_POINT, Uuids.MACHINE_STATUS, Uuids.SPEED_RANGE)) {
                ftms.getCharacteristic(u)?.let { found[u] = it }
            }
            g.getService(Uuids.KS_SUPPLEMENT)?.let { s ->
                s.getCharacteristic(Uuids.KS_NOTIFY)?.let { found[Uuids.KS_NOTIFY] = it }
                s.getCharacteristic(Uuids.KS_WRITE)?.let { found[Uuids.KS_WRITE] = it }
            }
            g.getService(Uuids.VENDOR)?.getCharacteristic(Uuids.VENDOR_NOTIFY)?.let { found[Uuids.VENDOR_NOTIFY] = it }
            if (Uuids.TREADMILL_DATA !in found || Uuids.CONTROL_POINT !in found) throw IOException("treadmill data/control point missing")
            chars = found

            found[Uuids.SPEED_RANGE]?.let { c ->
                parseSpeedRange(read(c))?.let {
                    _range.value = it
                    log.add("ble.range", "min" to it.min, "max" to it.max, "step" to it.step)
                }
            }
            subscribe(Uuids.CONTROL_POINT)
            subscribe(Uuids.TREADMILL_DATA)
            if (Uuids.MACHINE_STATUS in found) subscribe(Uuids.MACHINE_STATUS)

            attempt = 0
            lostAt = 0
            _state.value = Conn.CONNECTED
            log.add("ble.state", "state" to "connected", "ks" to (Uuids.KS_WRITE in found))
            if (listenPrivate) runCatching { startPrivateListen(g) }.onFailure { log.add("ks.error", "msg" to (it.message ?: "")) }
            runCatching { cp.command(Cmd.requestControl()) }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            log.add("ble.error", "during" to "setup", "msg" to (e.message ?: e.javaClass.simpleName))
            if (e.message?.contains("missing") == true) wanted = false // not a treadmill: retrying won't help
            g.disconnect()
            scope.launch { delay(1500); if (gatt === g) closeGatt("setup failed") }
        }
    }

    /**
     * Debug: read device info and subscribe to KingSmith's extra services.
     * Reads and subscribes only; never writes to them.
     */
    private suspend fun startPrivateListen(g: BluetoothGatt) {
        g.getService(Uuids.DEVICE_INFO)?.let { s ->
            for ((field, u) in Uuids.DEVICE_INFO_FIELDS) {
                val c = s.getCharacteristic(u) ?: continue
                val v = runCatching { read(c) }.getOrNull() ?: continue
                log.add("dev.info", "field" to field, "text" to String(v).filter { it in ' '..'~' })
            }
        }
        var n = 0
        for ((u, tag) in listOf(Uuids.KS_NOTIFY to "ks.rx", Uuids.VENDOR_NOTIFY to "ks.vendor.rx")) {
            if (u !in chars) { log.add("ks.unavailable", "which" to tag); continue }
            runCatching { subscribe(u); n++ }.onFailure { log.add("ks.error", "which" to tag, "msg" to (it.message ?: "")) }
            if (u == Uuids.KS_NOTIFY) supplementSubscribed = true
        }
        if (n > 0) log.add("ks.listening")
    }

    private suspend fun read(c: BluetoothGattCharacteristic): ByteArray {
        val g = gatt ?: throw IOException("not connected")
        return gattQueue.run { g.readCharacteristic(c) } ?: ByteArray(0)
    }

    private suspend fun subscribe(u: UUID) {
        val g = gatt ?: throw IOException("not connected")
        val c = chars[u] ?: throw IOException("missing $u")
        g.setCharacteristicNotification(c, true)
        val d = c.getDescriptor(Uuids.CCCD) ?: throw IOException("no CCCD")
        val value = if (c.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0)
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        gattQueue.run { g.writeDescriptor(d, value) == BluetoothStatusCodes.SUCCESS }
    }

    private suspend fun writeChar(u: UUID, bytes: ByteArray) {
        if (demo) return demoWrite(u, bytes)
        val g = gatt ?: throw IOException("not connected")
        val c = chars[u] ?: throw IOException("not connected")
        gattQueue.run { g.writeCharacteristic(c, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS }
    }

    suspend fun start() = cp.command(Cmd.start())
    /** Tells the remote's speed changes apart from OpenPad's (fed by Controller, which owns the belt state). */
    val remote = RemoteWatch(log)

    suspend fun setSpeed(kmh: Double): ControlResponse {
        val r = _range.value
        val v = clampSpeed(kmh, r)
        remote.sent(v)
        try { return cp.command(Cmd.setSpeed(v, r)) } catch (e: CommandException) { remote.failed(v); throw e }
    }
    suspend fun stop(): String = cp.stop()

    // ---------------- Demo mode ----------------
    // A simulated C2S, driven through the same ControlPoint code as the real
    // one. It answers like the real treadmill: 1.6–6.4 km/h, stop (08 01)
    // refused, pause (08 02) accepted, belt ramps instead of jumping.

    @Volatile var demo = false
        private set
    private var demoJob: Job? = null
    private var demoTarget = 0.0
    private var demoSpeed = 0.0
    private var demoMeters = 0.0
    private var demoKcal = 0.0
    private var demoSteps = 0.0
    private var demoSeconds = 0

    fun startDemo() {
        if (gatt != null) { wanted = false; retryJob?.cancel(); gatt?.disconnect() }
        demo = true
        wanted = true
        deviceName = "Demo treadmill"
        demoTarget = 0.0; demoSpeed = 0.0; demoMeters = 0.0; demoKcal = 0.0; demoSteps = 0.0; demoSeconds = 0
        _range.value = SpeedRange(1.6, 6.4, 0.1)
        _state.value = Conn.CONNECTED
        log.add("demo.start")
        demoJob?.cancel()
        demoJob = scope.launch {
            while (true) {
                delay(1000)
                // Belt ramps ~0.5 km/h per second, like the real one.
                val diff = demoTarget - demoSpeed
                demoSpeed = if (kotlin.math.abs(diff) <= 0.5) demoTarget else demoSpeed + 0.5 * kotlin.math.sign(diff)
                if (demoSpeed > 0) {
                    demoSeconds++
                    demoMeters += demoSpeed / 3.6
                    demoKcal += demoSpeed * 0.015
                    demoSteps += 1.0 + demoSpeed * 0.2
                }
                _data.tryEmit(TreadmillData(
                    speed = app.openpad.ftms.round2(demoSpeed), distance = demoMeters.toInt(), energy = demoKcal.toInt(),
                    elapsed = demoSeconds, steps = demoSteps.toInt(),
                ))
            }
        }
    }

    fun stopDemo() {
        demoJob?.cancel()
        demo = false
        wanted = false
        deviceName = null
        _range.value = null
        cp.failPending("demo ended")
        _state.value = Conn.DISCONNECTED
        log.add("demo.stop")
    }

    private fun demoWrite(u: UUID, bytes: ByteArray) {
        if (u != Uuids.CONTROL_POINT) throw IOException("not available in demo")
        val op = bytes[0].toInt() and 0xff
        val r = _range.value ?: SpeedRange.DEFAULT
        val result = when (op) {
            0x00 -> 1
            0x07 -> { if (demoTarget == 0.0) demoTarget = r.min; _status.tryEmit(Status.Started); 1 }
            0x02 -> if (bytes.size >= 3) {
                demoTarget = app.openpad.ftms.clampSpeed((((bytes[1].toInt() and 0xff) or ((bytes[2].toInt() and 0xff) shl 8)) / 100.0), r); 1
            } else 3
            0x08 -> when (bytes.getOrNull(1)?.toInt()) {
                2 -> { demoTarget = 0.0; demoSpeed = 0.0; _status.tryEmit(Status.Paused); 1 } // pause: accepted, belt stops
                1 -> 5 // stop: refused, exactly like the C2S
                else -> 2
            }
            else -> 2
        }
        scope.launch { delay(40); cp.onResponse(byteArrayOf(0x80.toByte(), op.toByte(), result.toByte())) }
    }

    val supplementAvailable get() = Uuids.KS_WRITE in chars && Uuids.KS_NOTIFY in chars

    /**
     * Experimental: one KingSmith property READ (see Supplement). Returns the
     * reply as hex, or null if the treadmill doesn't answer within 2 s.
     */
    /** Experimental: the unlock handshake (see Supplement.unlock). Returns the reply, or null after 2 s. */
    suspend fun unlock(): ByteArray? {
        if (!supplementAvailable) throw IOException("supplement service not found")
        val name = deviceName ?: throw IOException("no device name")
        if (!supplementSubscribed) { subscribe(Uuids.KS_NOTIFY); supplementSubscribed = true }
        val bytes = Supplement.unlock(name, kotlin.random.Random.nextInt(255))
        log.add("ks.tx", "hex" to bytes.toHex(), "cmd" to "unlock")
        val result = coroutineScope {
            val wait = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(2000) { _supplement.first { (it.firstOrNull()?.toInt()?.and(0xff)) == Supplement.SYSTEM } }
            }
            writeChar(Uuids.KS_WRITE, bytes)
            wait.await()
        }
        log.add(if (result == null) "ks.noreply" else "ks.reply", "hex" to (result?.toHex() ?: ""),
            "checksum" to (result?.let { Supplement.checksumOk(it) } ?: false),
            "accepted" to (result?.let { Supplement.unlockAccepted(it) }))
        if (result != null && Supplement.unlockAccepted(result) == true) supplementUnlocked = true
        return result
    }

    suspend fun readProperty(id: Int): ByteArray? {
        if (!supplementAvailable) throw IOException("supplement service not found")
        if (!supplementSubscribed) { subscribe(Uuids.KS_NOTIFY); supplementSubscribed = true }
        // The C2S answers reads only after the unlock handshake (verified 2026-12-07).
        if (!supplementUnlocked) {
            val u = unlock() ?: throw IOException("no reply to unlock")
            if (Supplement.unlockAccepted(u) != true) throw IOException("unlock refused: ${u.toHex()}")
        }
        val bytes = Supplement.readProperty(id)
        log.add("ks.tx", "hex" to bytes.toHex(), "prop" to (Supplement.PROPERTIES[id] ?: "?"))
        val result = coroutineScope {
            // UNDISPATCHED: the reply collector is subscribed before the write goes out.
            val wait = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeoutOrNull(2000) { _supplement.first { (it.firstOrNull()?.toInt()?.and(0xff)) == Supplement.PROPERTY } }
            }
            writeChar(Uuids.KS_WRITE, bytes)
            wait.await()
        }
        log.add(if (result == null) "ks.noreply" else "ks.reply", "hex" to (result?.toHex() ?: ""),
            "checksum" to (result?.let { Supplement.checksumOk(it) } ?: false))
        return result
    }
}
