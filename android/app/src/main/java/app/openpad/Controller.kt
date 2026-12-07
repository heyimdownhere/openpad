// App-wide state and actions. Lives as long as the process (owned by
// OpenPadApp), so walks keep going with the screen off while WalkService
// holds the process in the foreground. Mirrors web/js/app.js.
package app.openpad

import android.app.Application
import android.content.Intent
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.content.ContextCompat
import app.openpad.ble.CommandException
import app.openpad.ble.Conn
import app.openpad.ble.Found
import app.openpad.ble.Scanner
import app.openpad.ble.Treadmill
import app.openpad.data.DEFAULT_PRESETS
import app.openpad.data.DEFAULT_STEP_GOAL
import app.openpad.data.Prefs
import app.openpad.data.SessionStore
import app.openpad.data.ThemeChoice
import app.openpad.data.DEFAULT_TILES
import app.openpad.data.Tile
import app.openpad.ftms.SpeedRange
import app.openpad.ftms.SpeedUnit
import app.openpad.ftms.Status
import app.openpad.ftms.TreadmillData
import app.openpad.ftms.clampSpeed
import app.openpad.ftms.stepSpeed
import app.openpad.ftms.Supplement
import app.openpad.ftms.toHex
import app.openpad.log.AppLog
import app.openpad.service.WalkService
import app.openpad.session.Reading
import app.openpad.session.Session
import app.openpad.session.SessionTracker
import app.openpad.session.startOfDay
import app.openpad.session.toCsv
import app.openpad.session.totals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class Alarm(val title: String, val text: String, val reconnecting: Boolean)

data class WalkUi(
    val conn: Conn = Conn.DISCONNECTED,
    val deviceName: String? = null,
    val speed: Double = 0.0,
    val target: Double? = null,
    val reading: Reading = Reading(),
    val summary: Session? = null,
    val running: Boolean = false,
    val sessionActive: Boolean = false,
    val stateText: String = "Stopped",
    val range: SpeedRange? = null,
    val alarm: Alarm? = null,
    val unit: SpeedUnit = SpeedUnit.MPH,
    val presets: List<Double> = DEFAULT_PRESETS,
    val theme: ThemeChoice = ThemeChoice.AUTO,
    val listenPrivate: Boolean = false,
    val hasLastDevice: Boolean = false,
    val lastDeviceName: String? = null,
    val wanted: Boolean = false,
    val demo: Boolean = false,
    /** Steps today: saved walks plus the one in progress. */
    val stepsToday: Int = 0,
    val stepGoal: Int = DEFAULT_STEP_GOAL,
    /** Walk screen stats the user picked, in order. */
    val tiles: List<Tile> = DEFAULT_TILES,
    val goalBar: Boolean = true,
) {
    val connected get() = conn == Conn.CONNECTED
    val effectiveRange get() = range ?: SpeedRange.DEFAULT
}

class Controller(private val app: Application) {
    val scope = MainScope()
    val log = AppLog(File(app.filesDir, "log.txt"))
    val prefs = Prefs(app)
    private val store = SessionStore(app)
    val tm = Treadmill(app, log, scope)
    val scanner = Scanner(app, log)

    private val _ui = MutableStateFlow(WalkUi())
    val ui: StateFlow<WalkUi> = _ui.asStateFlow()
    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()
    private val _history = MutableStateFlow<List<Session>>(emptyList())
    val history: StateFlow<List<Session>> = _history.asStateFlow()

    private var speed = 0.0
    private var target: Double? = null
    private var touchedAt = 0L      // last time the user changed target (don't overwrite it from data)
    private var startedAt = 0L      // last START press, to show STOP while the belt spins up
    private var stopHoldUntil = 0L  // after STOP, refuse speed changes for a moment
    private var reading = Reading()
    private var lastSummary: Session? = null
    private var alarm: Alarm? = null
    private var debounce: Job? = null
    private var stopJob: Job? = null
    private var stoppingUntil = 0L  // STOP accepted; the belt is slowing down
    private var sessionIsDemo = false

    private val tracker = SessionTracker(onEnd = { s ->
        lastSummary = s
        if (sessionIsDemo) { log.add("session.demo"); return@SessionTracker }
        log.add("session.saved")
        scope.launch(Dispatchers.IO) {
            runCatching { store.add(s) }.onFailure { log.add("store.error", "msg" to (it.message ?: "")) }
            _history.value = runCatching { store.all() }.getOrDefault(_history.value)
        }
    })

    init {
        log.add("app.start", "v" to BuildConfig.VERSION_NAME, "android" to Build.VERSION.SDK_INT)
        tm.listenPrivate = prefs.listenPrivate
        tm.beltMoving = { speed > 0 }
        scope.launch { tm.state.collect { onState(it) } }
        scope.launch { tm.gaveUp.collect { onState(Conn.DISCONNECTED); toast("Treadmill not found, stopped trying. It may be asleep.") } }
        scope.launch { tm.data.collect { onData(it) } }
        scope.launch { tm.status.collect { onStatus(it) } }
        scope.launch { tm.range.collect { refresh() } }
        scope.launch { while (true) { delay(1000); tracker.tick(); refresh() } }
        loadHistory()
        refresh()
    }

    private fun now() = System.currentTimeMillis()
    private fun running() = speed > 0 || now() - startedAt < 6000

    fun refresh() {
        val r = running()
        val active = tracker.summary()
        // An active walk isn't in the history yet, so add its steps on top.
        val stepsToday = totals(_history.value, startOfDay(now())).steps + (active?.steps ?: 0)
        _ui.value = WalkUi(
            conn = tm.state.value,
            deviceName = tm.deviceName ?: prefs.lastName,
            speed = speed,
            target = target,
            reading = reading,
            summary = active ?: lastSummary,
            running = r,
            sessionActive = tracker.active,
            stateText = when {
                speed > 0 && now() < stoppingUntil -> "Stopping…"
                speed > 0 -> "Walking"
                r -> "Starting…"
                tracker.active -> "Paused"
                else -> "Stopped"
            },
            range = tm.range.value,
            alarm = alarm,
            unit = prefs.unit,
            presets = prefs.presets,
            theme = prefs.theme,
            listenPrivate = tm.listenPrivate,
            hasLastDevice = prefs.lastAddress != null,
            lastDeviceName = prefs.lastName,
            wanted = tm.wanted,
            demo = tm.demo,
            stepsToday = stepsToday,
            stepGoal = prefs.stepGoal,
            tiles = prefs.tiles,
            goalBar = prefs.goalBar,
        )
    }

    fun toast(msg: String) { _toasts.tryEmit(msg) }

    // ---------- treadmill events ----------
    private fun onState(state: Conn) {
        when (state) {
            Conn.CONNECTED -> if (alarm?.reconnecting == true) alarm = null
            Conn.DISCONNECTED -> if (speed > 0 && tm.wanted) {
                alarm = Alarm("Connection lost", "The belt may still be moving. Use the remote or the treadmill’s button to stop it.", reconnecting = true)
                buzzAlarm()
            }
            Conn.CONNECTING -> {}
        }
        if (state == Conn.DISCONNECTED && !tm.wanted) { speed = 0.0; target = null; startedAt = 0; reading = Reading(); tracker.end() }
        refresh()
    }

    private fun onData(d: TreadmillData) {
        reading = Reading(
            speed = d.speed ?: reading.speed, distance = d.distance ?: reading.distance,
            energy = d.energy ?: reading.energy, steps = d.steps ?: reading.steps,
        )
        d.speed?.let {
            speed = it
            if (it == 0.0) stoppingUntil = 0
            if (now() - touchedAt > 2000) target = if (it > 0) it else target
        }
        val before = tracker.active
        tracker.update(reading)
        if (!before && tracker.active) { lastSummary = null; sessionIsDemo = tm.demo }
        refresh()
    }

    private fun onStatus(ev: Status) {
        when (ev) {
            is Status.Stopped, Status.Paused -> startedAt = 0
            Status.Started -> { startedAt = now(); stoppingUntil = 0 }
            is Status.TargetSpeed -> if (now() - touchedAt > 2000) target = ev.kmh
            else -> {}
        }
        refresh()
    }

    // ---------- connection ----------
    fun connect(f: Found) {
        scanner.stop()
        prefs.lastAddress = f.address
        prefs.lastName = f.name
        tm.connect(f.address, f.name)
        refresh() // publish wanted=true before the service reads it
        startService()
    }

    /** Reconnect to the remembered treadmill. Returns false if there is none. */
    fun connectLast(): Boolean {
        val a = prefs.lastAddress ?: return false
        if (tm.wanted) return true
        tm.connect(a, prefs.lastName)
        refresh()
        startService()
        return true
    }

    fun disconnect() {
        tm.disconnect()
        refresh()
    }

    /** Try the app without a treadmill: a simulated C2S. Walks aren't saved. */
    fun startDemo() {
        scanner.stop()
        speed = 0.0; target = null; reading = Reading(); lastSummary = null; alarm = null
        tm.startDemo()
        refresh()
        startService()
    }

    fun forgetDevice() {
        tm.disconnect()
        prefs.lastAddress = null
        prefs.lastName = null
        refresh()
    }

    private fun startService() {
        runCatching { ContextCompat.startForegroundService(app, Intent(app, WalkService::class.java)) }
            .onFailure { log.add("service.error", "msg" to (it.javaClass.simpleName)) }
    }

    // ---------- controls ----------
    fun emergencyStop() {
        debounce?.cancel()
        stopHoldUntil = now() + 5000
        startedAt = 0; touchedAt = 0
        // A STOP is already on its way or was accepted and the belt is slowing
        // (the C2S takes ~10 s): sending more only gets "not permitted" back.
        if (stopJob?.isActive == true || now() < stoppingUntil) {
            log.add("stop.skip", "why" to if (stopJob?.isActive == true) "sending" else "slowing")
            refresh()
            return
        }
        refresh()
        stopJob = scope.launch {
            try {
                val method = tm.stop()
                stoppingUntil = now() + 20_000
                refresh()
                if (method != "pause") toast("Stopped ($method)")
            } catch (e: Exception) {
                alarm = Alarm(
                    "Treadmill refused STOP",
                    "Use the remote or the treadmill’s own button NOW. OpenPad tried every stop command and the treadmill rejected them all (${e.message}).",
                    reconnecting = false,
                )
                buzzAlarm()
                refresh()
            }
        }
    }

    fun mainButton() {
        if (running()) return emergencyStop()
        stopHoldUntil = 0
        startedAt = now()
        refresh()
        scope.launch {
            try {
                tm.start()
                tm.range.value?.let { target = it.min; touchedAt = now(); tm.setSpeed(it.min) }
            } catch (e: CommandException) {
                startedAt = 0; refresh()
                toast(if (e.message == "not supported") "Treadmill didn't accept START. Use its button, then control speed here." else "Start: ${e.message}")
            }
        }
    }

    fun setTarget(kmh: Double, immediate: Boolean = false) {
        if (now() < stopHoldUntil) return
        val t = clampSpeed(kmh, tm.range.value)
        target = t
        touchedAt = now()
        refresh()
        debounce?.cancel()
        debounce = scope.launch {
            if (!immediate) delay(250)
            // Sent in its own coroutine so a later debounce can't cancel a command mid-flight.
            scope.launch {
                try { tm.setSpeed(t) } catch (e: CommandException) {
                    if (e.message != "cancelled by stop" && e.message != "superseded") toast("Speed: ${e.message}")
                }
            }
        }
    }

    fun nudge(dir: Int) {
        val u = _ui.value
        setTarget(stepSpeed(target ?: speed.takeIf { it > 0 } ?: u.effectiveRange.min, dir, prefs.unit, tm.range.value))
    }

    fun preset(i: Int) {
        if (now() < stopHoldUntil) return
        val v = prefs.presets[i]
        if (running()) return setTarget(v, immediate = true)
        startedAt = now()
        target = clampSpeed(v, tm.range.value); touchedAt = now()
        refresh()
        scope.launch {
            try { tm.start(); tm.setSpeed(target!!) } catch (e: CommandException) {
                startedAt = 0; refresh(); toast("Start: ${e.message}")
            }
        }
    }

    fun savePreset(i: Int, kmh: Double) {
        prefs.presets = prefs.presets.toMutableList().also { it[i] = kmh }
        log.add("preset.saved", "slot" to i + 1)
        refresh()
    }

    fun dismissAlarm() { alarm = null; refresh() }

    // ---------- settings ----------
    fun setUnit(u: SpeedUnit) { prefs.unit = u; refresh() }
    fun setTheme(t: ThemeChoice) { prefs.theme = t; refresh() }
    fun setStepGoal(g: Int) { prefs.stepGoal = g; refresh() }
    fun setWalkLayout(tiles: List<Tile>, goalBar: Boolean) {
        prefs.tiles = tiles; prefs.goalBar = goalBar
        log.add("ui.layout", "tiles" to tiles.joinToString("+") { it.name }, "goalBar" to goalBar)
        refresh()
    }

    fun setListenPrivate(on: Boolean) {
        prefs.listenPrivate = on
        tm.listenPrivate = on
        log.add("ks.listen", "on" to on)
        toast(if (on) "On: takes effect on the next connect" else "Off")
        refresh()
    }

    /** Experimental, belt stopped only: one read of KingSmith property 5 (error code). */
    fun readErrorCode() = readOnce(5) { "Reply: ${it.toHex()}" }

    /** Experimental, belt stopped only: one read of property 10 (modeStatus): does the C2S have auto mode? */
    fun readAutoMode() = readOnce(10) { reply ->
        val p = Supplement.propertyValue(reply, 10)
        if (p == null) "Reply: ${reply.toHex()} (couldn't decode, see the log)"
        else if (p.errCode != 0) "Treadmill refused the read (error ${p.errCode})".also { log.add("ks.mode", "errCode" to p.errCode) }
        else Supplement.modeStatus(p.value).let { m ->
            log.add("ks.mode", "value" to "0x%04x".format(p.value), "mode" to m.mode, "autoSupported" to m.autoSupported)
            "Auto mode ${if (m.autoSupported) "supported" else "not supported"} · now ${m.mode}"
        }
    }

    /** Debug builds only: send the unlock handshake once, then (if accepted) check auto mode. */
    fun unlockAndCheck() {
        if (!BuildConfig.DEBUG) return
        if (!_ui.value.connected) return toast("Not connected")
        if (tm.demo) return toast("Not available in demo mode")
        if (running() || speed > 0) return toast("Stop the belt first")
        scope.launch {
            try {
                val reply = tm.unlock() ?: return@launch toast("Unlock: no reply. See the log.")
                when (Supplement.unlockAccepted(reply)) {
                    true -> { toast("Unlock accepted. Checking auto mode…"); delay(500); readAutoMode() }
                    false -> toast("Unlock refused: ${reply.toHex()}")
                    null -> toast("Unlock: unexpected reply ${reply.toHex()}")
                }
            } catch (e: Exception) {
                toast("Unlock failed: ${e.message}")
            }
        }
    }

    private fun readOnce(id: Int, show: (ByteArray) -> String) {
        if (!_ui.value.connected) return toast("Not connected")
        if (tm.demo) return toast("Not available in demo mode")
        if (running() || speed > 0) return toast("Stop the belt first")
        scope.launch {
            try {
                val reply = tm.readProperty(id)
                toast(reply?.let(show) ?: "No reply. See the log.")
            } catch (e: Exception) {
                toast("Read failed: ${e.message}")
            }
        }
    }

    // ---------- history ----------
    fun loadHistory() {
        scope.launch {
            _history.value = withContext(Dispatchers.IO) {
                runCatching { store.all() }.onFailure { log.add("store.error", "msg" to (it.message ?: "")) }.getOrDefault(emptyList())
            }
        }
    }

    fun deleteSession(start: Long) {
        scope.launch {
            withContext(Dispatchers.IO) { store.remove(start) }
            loadHistory()
        }
    }

    suspend fun csv(): String = withContext(Dispatchers.IO) { toCsv(store.all()) }

    // ---------- haptics ----------
    private val vibrator get() = app.getSystemService(Vibrator::class.java)
    private fun buzzAlarm() {
        runCatching { vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 100, 300, 100, 300), -1)) }
    }

    fun resetPreset(i: Int) = DEFAULT_PRESETS[i]
}
