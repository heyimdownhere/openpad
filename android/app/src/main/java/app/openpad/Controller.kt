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
import app.openpad.ble.fineSupported
import app.openpad.data.Backup
import app.openpad.data.BackupException
import app.openpad.data.DEFAULT_PRESETS
import app.openpad.data.DEFAULT_STEP_GOAL
import app.openpad.data.Prefs
import app.openpad.data.SessionStore
import app.openpad.data.ThemeChoice
import app.openpad.data.DEFAULT_TILES
import app.openpad.data.Tile
import app.openpad.data.newWalks
import app.openpad.data.readBackup
import app.openpad.data.writeBackup
import app.openpad.health.Health
import app.openpad.health.HealthSync
import app.openpad.session.withWeight
import java.time.Instant
import app.openpad.ftms.SpeedRange
import app.openpad.ftms.SpeedUnit
import app.openpad.ftms.Status
import app.openpad.ftms.TreadmillData
import app.openpad.ftms.clampSpeed
import app.openpad.ftms.stepSpeed
import app.openpad.ftms.fmtDist
import app.openpad.ftms.fmtSpeed
import app.openpad.ftms.fmtTime
import app.openpad.ftms.Supplement
import app.openpad.ftms.toHex
import app.openpad.log.AppLog
import app.openpad.service.WalkService
import app.openpad.session.DEFAULT_GOAL_M
import app.openpad.session.Goal
import app.openpad.session.GoalKind
import app.openpad.session.GoalPos
import app.openpad.session.GoalRunner
import app.openpad.session.PART_NAMES
import app.openpad.session.Plan
import app.openpad.session.PlanRunner
import app.openpad.session.Reading
import app.openpad.session.Session
import app.openpad.session.SessionTracker
import app.openpad.session.WalkNow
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

/** A hands-free plan in progress, as the walk screen shows it. */
data class PlanUi(
    val name: String,
    val part: String,
    /** This part's speed (km/h). */
    val kmh: Double,
    val partLeft: Int,
    val totalLeft: Int,
    /** The next part's name and speed, or null in the last part. */
    val next: String?,
    val nextKmh: Double?,
    /** 0..1 through the whole plan. */
    val progress: Float,
)

/** The goal for this walk, as the walk screen shows it. */
data class GoalUi(val goal: Goal, val pos: GoalPos)

/** A backup file that was read and checked, waiting for the user's yes. */
data class RestoreUi(val backup: Backup, val new: Int, val historyEmpty: Boolean)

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
    /** Paused mid-walk: ms until the walk saves on its own (null otherwise). */
    val saveInMs: Long? = null,
    /** The paused walk is on hold: it waits for you instead of saving after a minute. */
    val held: Boolean = false,
    val range: SpeedRange? = null,
    val alarm: Alarm? = null,
    val unit: SpeedUnit = SpeedUnit.MPH,
    val presets: List<Double> = DEFAULT_PRESETS,
    val theme: ThemeChoice = ThemeChoice.AUTO,
    val listenPrivate: Boolean = false,
    /** Each remote press becomes a 0.1 step instead of the treadmill's 0.5 mph. */
    val fineRemote: Boolean = false,
    /** False for treadmills that put their own remote step back (the C2S): Fine is hidden. */
    val fineSupported: Boolean = true,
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
    val healthSync: HealthSync = HealthSync.OFF,
    val healthAvailable: Boolean = false,
    /** Today's steps from Health Connect (all apps and devices), when sync is On. */
    val healthStepsToday: Long? = null,
    /** Your weight from Health Connect (kg), used for calories; null = treadmill's figure. */
    val weightKg: Double? = null,
    val weightAllowed: Boolean = false,
    /** The hands-free plan OpenPad is running, or null. */
    val plan: PlanUi? = null,
    /** The goal set for this walk, or null. */
    val goal: GoalUi? = null,
    /** What the goal screen offers first: the last goal picked. */
    val lastGoal: Goal = Goal(GoalKind.DISTANCE, DEFAULT_GOAL_M, true),
) {
    val connected get() = conn == Conn.CONNECTED
    val effectiveRange get() = range ?: SpeedRange.DEFAULT
}

/** How often a walk in progress is written to the phone while nothing else changes. */
private const val WALK_SAVE_MS = 5_000L

class Controller(private val app: Application) {
    val scope = MainScope()
    val log = AppLog(File(app.filesDir, "log.txt"))
    val prefs = Prefs(app)
    private val store = SessionStore(app)
    val tm = Treadmill(app, log, scope)
    val scanner = Scanner(app, log)
    val health = Health(app, log)
    private var healthSteps: Long? = null
    private var healthStepsDay = 0L
    /** Health Connect lets OpenPad read your weight and save active calories. */
    private var weightAllowed = false

    private val _ui = MutableStateFlow(WalkUi())
    val ui: StateFlow<WalkUi> = _ui.asStateFlow()
    private val _toasts = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toasts: SharedFlow<String> = _toasts.asSharedFlow()
    /** Goal news worth a notification: the phone may be in a pocket or the screen off. */
    private val _notices = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 4)
    val notices: SharedFlow<Pair<String, String>> = _notices.asSharedFlow()
    private val _restore = MutableStateFlow<RestoreUi?>(null)
    val restore: StateFlow<RestoreUi?> = _restore.asStateFlow()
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
    private val pacer = PressPacer()
    private val planRunner = PlanRunner()
    private val goalRunner = GoalRunner()
    /** Ticks once a second while a walk is on (or the belt is starting): see [refresh]. */
    private var ticker: Job? = null
    private var stopJob: Job? = null
    private var stoppingUntil = 0L  // STOP accepted; the belt is slowing down
    private var sessionIsDemo = false
    /**
     * The walk in progress is kept here (every few seconds, and at once when it starts, stops,
     * is held or ends) so a crash, an update or Android closing the app can't lose it.
     * The file name dates from when only held walks were kept.
     */
    private val walkFile = File(app.filesDir, "held-walk.txt")
    private var walkSaved = false
    private var walkSavedAt = 0L
    private var walkKey: Any? = null
    private fun dropWalk() { if (walkSaved) { walkFile.delete(); walkSaved = false }; walkKey = null }
    private fun syncWalk() {
        if (!tracker.active || sessionIsDemo) return dropWalk()
        val key = Triple(tracker.held, speed > 0, tracker.summary()?.start)
        val t = now()
        if (key == walkKey && t - walkSavedAt < WALK_SAVE_MS) return
        val text = tracker.snapshot() ?: return dropWalk()
        runCatching { walkFile.writeText(text); walkSaved = true; walkSavedAt = t; walkKey = key }
            .onFailure { log.add("store.error", "msg" to (it.message ?: "")) }
    }

    private val tracker = SessionTracker(onEnd = { raw ->
        val s = raw.withWeight(prefs.weightKg)
        lastSummary = s
        dropWalk()
        tm.remote.takeCount().let { if (it > 0) log.add("remote.walk", "presses" to it) }
        if (sessionIsDemo) { log.add("session.demo"); toast("Demo walk ended (not saved)"); return@SessionTracker }
        log.add("session.saved")
        toast("Walk saved")
        scope.launch(Dispatchers.IO) {
            runCatching { store.add(s) }.onFailure { log.add("store.error", "msg" to (it.message ?: "")) }
            _history.value = runCatching { store.all() }.getOrDefault(_history.value)
            if (prefs.healthSync != HealthSync.OFF) {
                runCatching { health.write(s, prefs.weightKg) }.onFailure { log.add("hc.error", "op" to "write", "msg" to (it.message ?: "")) }
            }
        }
    })

    init {
        log.add("app.start", "v" to BuildConfig.VERSION_NAME, "android" to Build.VERSION.SDK_INT)
        if (walkFile.exists()) {
            // A walk that wasn't held comes back paused; it saves to History once its pause runs out.
            val ok = runCatching { tracker.restore(walkFile.readText()) }.getOrDefault(false)
            log.add("session.restore", "ok" to ok, "held" to tracker.held)
            if (ok) walkSaved = true else walkFile.delete()
        }
        tm.listenPrivate = prefs.listenPrivate
        tm.beltMoving = { speed > 0 }
        scope.launch { tm.state.collect { onState(it) } }
        scope.launch { tm.gaveUp.collect { onState(Conn.DISCONNECTED); toast("Treadmill not found, stopped trying. It may be asleep.") } }
        scope.launch { tm.data.collect { onData(it) } }
        scope.launch { tm.status.collect { onStatus(it) } }
        scope.launch { tm.range.collect { refresh() } }
        loadHistory()
        refresh()
    }

    private fun now() = System.currentTimeMillis()
    private fun running() = speed > 0 || now() - startedAt < 6000
    private fun needsTick() = (tracker.active && !tracker.held) || running() || planRunner.active || goalRunner.active

    /** Today's steps from Health Connect, when sync is On and they were read today. */
    private fun healthToday() = healthSteps?.takeIf { prefs.healthSync == HealthSync.BOTH && healthStepsDay == startOfDay(now()) }

    /**
     * An active walk isn't saved yet, so add its steps on top. With Health Connect
     * "On", today's total comes from it (phone, watch and saved walks).
     */
    private fun stepsToday(active: Session?): Int =
        (healthToday()?.toInt() ?: totals(_history.value, startOfDay(now())).steps) + (active?.steps ?: 0)

    private fun walkNow(): WalkNow = tracker.summary().let {
        WalkNow(it?.distance ?: 0, it?.steps, it?.seconds ?: 0, stepsToday(it))
    }

    fun refresh() {
        syncWalk()
        val r = running()
        val active = tracker.summary()?.withWeight(prefs.weightKg)
        val stepsToday = stepsToday(active)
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
                tracker.held -> "Paused"
                else -> "Stopped"
            },
            saveInMs = if (tracker.active && speed <= 0 && !r) tracker.msUntilSave() else null,
            held = tracker.held,
            range = tm.range.value,
            alarm = alarm,
            unit = prefs.unit,
            presets = prefs.presets,
            theme = prefs.theme,
            listenPrivate = tm.listenPrivate,
            fineRemote = prefs.fineRemote,
            fineSupported = fineOk(),
            hasLastDevice = prefs.lastAddress != null,
            lastDeviceName = prefs.lastName,
            wanted = tm.wanted,
            demo = tm.demo,
            stepsToday = stepsToday,
            stepGoal = prefs.stepGoal,
            tiles = prefs.tiles,
            goalBar = prefs.goalBar,
            healthSync = prefs.healthSync,
            healthAvailable = health.available,
            healthStepsToday = healthToday(),
            weightKg = prefs.weightKg,
            weightAllowed = weightAllowed,
            plan = planUi(),
            goal = goalRunner.goal?.let { g -> goalRunner.position(walkNow())?.let { GoalUi(g, it) } },
            lastGoal = prefs.goal,
        )
        // The walk time, the pause countdown, the auto-save and "Starting…" running out need
        // a tick; an idle or paused-and-held app doesn't.
        if (ticker?.isActive != true && needsTick()) ticker = scope.launch {
            while (true) {
                delay(1000)
                tracker.tick()
                planTick()
                goalTick()
                refresh()
                if (!needsTick()) break
            }
        }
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
        if (state != Conn.CONNECTED) {
            tm.remote.reset()
            // On purpose (Disconnect) needs no telling; a lost link does: nothing will stop the belt now.
            if (goalRunner.goal?.stop == true && tm.wanted) _notices.tryEmit("Goal ended: connection lost" to "OpenPad won't stop the belt at your goal.")
            endPlan("link")
        }
        if (state == Conn.DISCONNECTED && !tm.wanted) { speed = 0.0; target = null; startedAt = 0; reading = Reading(); if (!tracker.held) tracker.end() }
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
            if (now() >= stoppingUntil) tm.remote.onSpeed(it)
            if (now() - touchedAt > 2000) target = if (it > 0) it else target
        }
        val before = tracker.active
        val wasHeld = tracker.held
        tracker.update(reading)
        if (!before && tracker.active) { lastSummary = null; sessionIsDemo = tm.demo }
        if (wasHeld && !tracker.held) log.add("session.resume")
        refresh()
    }

    private fun onStatus(ev: Status) {
        when (ev) {
            is Status.Stopped, Status.Paused -> { startedAt = 0; tm.remote.reset() }
            Status.Started -> { startedAt = now(); stoppingUntil = 0; tm.remote.started() }
            is Status.TargetSpeed -> {
                val press = tm.remote.onTarget(ev.kmh)
                if (press != null) endPlan("remote", tell = true)
                val fix = press?.takeIf { prefs.fineRemote && fineOk() && canFix() }?.let { tm.remote.fineStep(it, prefs.unit, tm.range.value) }
                if (fix != null) setTarget(fix, immediate = true)
                else if (press != null || now() - touchedAt > 2000) target = ev.kmh
            }
            else -> {}
        }
        refresh()
    }

    private fun fineOk() = fineSupported(tm.deviceName ?: prefs.lastName, tm.demo)

    /** Only correct a remote press while walking: never while starting, stopping or just after STOP. */
    private fun canFix() = speed > 0 && now() - startedAt >= 6000 && now() >= stoppingUntil &&
        now() >= stopHoldUntil && stopJob?.isActive != true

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
        endPlan("stop")
        debounce?.cancel()
        pacer.reset()
        stopHoldUntil = now() + 5000
        startedAt = 0; touchedAt = 0
        tm.remote.reset()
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

    /** End the paused walk now instead of waiting out the pause grace. */
    fun saveNow() {
        if (!tracker.active) return
        if (running()) return toast("Stop the belt first")
        log.add("session.savenow")
        if (tracker.end() == null) toast("Walk under 30 seconds: not saved")
        refresh()
    }

    /** Keep the paused walk open so starting the belt again carries on the same walk. */
    fun holdWalk() {
        if (running()) return toast("Stop the belt first")
        if (!tracker.hold()) return
        log.add("session.hold")
        refresh()
    }

    /** Set the belt's target. The rail waits for the drag to settle (250 ms); presets and fixes go at once. */
    fun setTarget(kmh: Double, immediate: Boolean = false) {
        endPlan("manual", tell = true)
        changeSpeed(kmh, if (immediate) 0 else 250)
    }

    private fun changeSpeed(kmh: Double, wait: Long) {
        if (now() < stopHoldUntil) return
        val t = clampSpeed(kmh, tm.range.value)
        target = t
        touchedAt = now()
        refresh()
        debounce?.cancel()
        debounce = scope.launch {
            if (wait > 0) delay(wait)
            // Sent in its own coroutine so a later debounce can't cancel a command mid-flight.
            scope.launch {
                if (now() < stopHoldUntil) return@launch // STOP came in between: never send a speed after it
                try { tm.setSpeed(t) } catch (e: CommandException) {
                    if (e.message != "cancelled by stop" && e.message != "superseded") toast("Speed: ${e.message}")
                }
            }
        }
    }

    /** − / +: a single press goes out at once; a quick run of presses sends where it ends. */
    fun nudge(dir: Int) {
        if (now() < stopHoldUntil) return
        endPlan("manual", tell = true)
        val u = _ui.value
        changeSpeed(stepSpeed(target ?: speed.takeIf { it > 0 } ?: u.effectiveRange.min, dir, prefs.unit, tm.range.value), pacer.delayFor())
    }

    fun preset(i: Int) {
        if (now() < stopHoldUntil) return
        endPlan("manual", tell = true)
        go(prefs.presets[i])
    }

    /** Walk at [v]: change speed if the belt is going, otherwise start it at [v]. */
    private fun go(v: Double) {
        if (running()) return changeSpeed(v, 0)
        startedAt = now()
        target = clampSpeed(v, tm.range.value); touchedAt = now()
        refresh()
        scope.launch {
            try {
                tm.start()
                if (now() < stopHoldUntil) return@launch // STOP came in between: never send a speed after it
                tm.setSpeed(target!!)
            } catch (e: CommandException) {
                startedAt = 0; endPlan("start"); refresh(); toast("Start: ${e.message}")
            }
        }
    }

    // ---------- hands-free plans ----------
    /** Run [p]: starts the belt if it's stopped. STOP, − / +, the rail, a preset or a remote press take back control. */
    fun startPlan(p: Plan) {
        if (!_ui.value.connected) return toast("Connect the treadmill first")
        if (stopJob?.isActive == true || now() < stoppingUntil) return toast("Wait for the belt to stop")
        stopHoldUntil = 0
        endPlan("plan")
        val pos = planRunner.start(p, now())
        log.add("plan.start", "id" to p.id)
        go(prefs.presets[pos.part.preset])
        refresh()
    }

    /** Stop following the plan or goal (the belt keeps its speed). [tell] = say so, for manual takeovers. */
    fun endPlan(why: String, tell: Boolean = false) {
        val p = planRunner.end()
        val g = goalRunner.end()
        if (p == null && g == null) return
        if (p != null) log.add("plan.end", "id" to p.id, "why" to why)
        if (g != null) log.add("goal.end", "kind" to g.kind.name, "why" to why)
        if (tell) toast("${if (p != null) "Plan" else "Goal"} ended: you're in control")
        refresh()
    }

    // ---------- a goal for this walk ----------
    /**
     * Watch [g] on this walk. A moving belt keeps its speed; a stopped one starts at preset
     * [preset], because the user just pressed Start. The same things that end a plan end a goal,
     * and from then on nothing here touches the belt.
     */
    fun startGoal(g: Goal, preset: Int) {
        if (!_ui.value.connected) return toast("Connect the treadmill first")
        if (stopJob?.isActive == true || now() < stoppingUntil) return toast("Wait for the belt to stop")
        prefs.goal = g
        endPlan("goal")
        if (!goalRunner.start(g, walkNow())) {
            toast(if (g.kind == GoalKind.STEPS) "You've already reached today's step goal" else "You've already walked that far")
            return refresh()
        }
        log.add("goal.start", "kind" to g.kind.name, "stop" to g.stop)
        if (!running()) { stopHoldUntil = 0; go(prefs.presets[preset]) }
        refresh()
    }

    private fun goalTick() {
        val g = goalRunner.goal ?: return
        // The belt stopped some other way (its own button, the remote, it fell asleep): the goal is over.
        if (!running()) return endPlan("belt")
        when (goalRunner.tick(walkNow())) {
            GoalRunner.Event.REACHED -> {
                log.add("goal.reached", "stop" to g.stop)
                buzzPart()
                val what = if (g.kind == GoalKind.STEPS) "Today's step goal reached" else "Goal reached: ${fmtDist(g.amount, prefs.unit)} ${prefs.unit.dist}"
                toast(what)
                _notices.tryEmit(what to if (g.stop) "OpenPad is stopping the belt." else "The belt is still going. Press STOP when you're done.")
                if (g.stop) emergencyStop()
            }
            GoalRunner.Event.NO_STEPS -> {
                log.add("goal.nosteps")
                buzzPart()
                toast("Goal ended: this treadmill doesn't count steps")
                _notices.tryEmit("Goal ended: no step count" to "This treadmill doesn't send steps. Try a distance instead.")
            }
            null -> {}
        }
    }

    private fun planTick() {
        if (!planRunner.active) return
        // The belt stopped some other way (its own button, the remote, it fell asleep): the plan is over.
        if (!running()) return endPlan("belt")
        when (val ev = planRunner.tick(now())) {
            is PlanRunner.Event.Next -> {
                val v = prefs.presets[ev.pos.part.preset]
                changeSpeed(v, 0)
                buzzPart()
                toast("${PART_NAMES[ev.pos.part.preset]}: ${fmtSpeed(v, prefs.unit)} ${prefs.unit.speed}")
            }
            PlanRunner.Event.Done -> {
                log.add("plan.done")
                buzzPart()
                toast("Plan done")
                emergencyStop()
            }
            null -> {}
        }
    }

    private fun planUi(): PlanUi? {
        val p = planRunner.plan ?: return null
        val pos = planRunner.position(now()) ?: return null
        val presets = prefs.presets
        return PlanUi(
            name = p.name, part = PART_NAMES[pos.part.preset], kmh = presets[pos.part.preset],
            partLeft = pos.partLeft, totalLeft = pos.totalLeft,
            next = pos.next?.let { PART_NAMES[it.preset] }, nextKmh = pos.next?.let { presets[it.preset] },
            progress = 1f - pos.totalLeft.toFloat() / p.seconds,
        )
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
    fun setFineRemote(on: Boolean) {
        prefs.fineRemote = on
        log.add("remote.fine.setting", "on" to on)
        refresh()
    }
    // ---------- Health Connect ----------
    /**
     * Apply a Health Connect choice once the permissions it needs are [granted].
     * Missing write access turns sync off; missing read access drops "On" to "Send only".
     */
    fun setHealthSync(want: HealthSync, granted: Set<String>) {
        val mode = when {
            want == HealthSync.OFF -> HealthSync.OFF
            !granted.containsAll(Health.WRITE) -> HealthSync.OFF.also { toast("Health Connect access wasn't granted") }
            want == HealthSync.BOTH && !granted.containsAll(Health.READ) -> HealthSync.OUT.also { toast("Steps read access wasn't granted: sending only") }
            else -> want
        }
        val was = prefs.healthSync
        prefs.healthSync = mode
        log.add("hc.mode", "mode" to mode.name)
        if (mode != HealthSync.BOTH) healthSteps = null
        if (was == HealthSync.OFF && mode != HealthSync.OFF) syncAllWalks()
        refreshHealthSteps()
        refresh()
    }

    /**
     * Send every saved walk to Health Connect. Repeats are harmless (records are keyed by start time).
     * With a weight, past walks' calories are worked out again from it first, in OpenPad's own history
     * too, so the history and Health Connect agree.
     * Walks from a CSV stay out: their start time isn't exact, so a walk Health Connect
     * already has would be sent under a new key and counted twice.
     */
    fun syncAllWalks() {
        if (prefs.healthSync == HealthSync.OFF) return
        scope.launch {
            val kg = prefs.weightKg
            val all = withContext(Dispatchers.IO) {
                val saved = runCatching { store.all() }.getOrDefault(emptyList())
                val redone = saved.map { it.withWeight(kg) }
                val changed = redone.filterIndexed { i, s -> s.energy != saved[i].energy }
                runCatching { changed.forEach(store::add) }
                    .onSuccess { log.add("store.kcal", "walks" to changed.size) }
                    .onFailure { log.add("store.error", "msg" to (it.message ?: "")) }
                redone
            }
            _history.value = all
            val send = all.filter { !it.approx }
            var ok = 0
            for (s in send) runCatching { health.write(s, prefs.weightKg); ok++ }.onFailure { log.add("hc.error", "op" to "write", "msg" to (it.message ?: "")) }
            log.add("hc.backfill", "walks" to send.size, "ok" to ok)
            toast(if (ok == send.size) "Sent ${walks(send.size)} to Health Connect" else "Sent $ok of ${walks(send.size)}. See the log.")
            refreshHealthSteps()
        }
    }

    /** Read today's steps from Health Connect. Call while the app is visible (Android allows foreground reads only). */
    fun refreshHealthSteps() {
        // Health Connect can be installed or updated while OpenPad is in the background.
        val was = health.available
        if (health.check() != was) refresh()
        if (prefs.healthSync == HealthSync.OFF || !health.available) return
        scope.launch {
            // Your weight, for walk calories (kept in prefs for walks saved while in the background).
            runCatching { health.latestWeightKg() }
                .onSuccess { kg -> if (kg != null) prefs.weightKg = kg; log.add("hc.weight", "has" to (kg != null)) }
                .onFailure { log.add("hc.error", "op" to "weight", "msg" to (it.message ?: "")) }
            weightAllowed = runCatching { health.granted().containsAll(Health.WEIGHT) }.getOrDefault(false)
            if (prefs.healthSync != HealthSync.BOTH) { refresh(); return@launch }
            val day = startOfDay(now())
            runCatching { health.stepsSince(Instant.ofEpochMilli(day)) }
                .onSuccess { healthSteps = it; healthStepsDay = day; log.add("hc.read", "ok" to (it != null)) }
                .onFailure { log.add("hc.error", "op" to "read", "msg" to (it.message ?: "")) }
            refresh()
        }
    }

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
            val approx = _history.value.any { it.start == start && it.approx } // never sent there
            withContext(Dispatchers.IO) { store.remove(start) }
            if (prefs.healthSync != HealthSync.OFF && !approx) {
                runCatching { health.delete(start) }.onFailure { log.add("hc.error", "op" to "delete", "msg" to (it.message ?: "")) }
            }
            loadHistory()
        }
    }

    private fun walks(n: Int) = if (n == 1) "1 walk" else "$n walks"

    // ---------- backup ----------
    suspend fun backup(): String = withContext(Dispatchers.IO) { writeBackup(store.all(), prefs.forBackup()) }

    /** Check a picked file from start to end and say what's in it. Nothing is written until [confirmRestore]. */
    suspend fun previewRestore(read: () -> String) {
        try {
            _restore.value = withContext(Dispatchers.IO) {
                val b = readBackup(read())
                val have = store.all()
                RestoreUi(b, newWalks(have, b.walks).size, have.isEmpty())
            }
        } catch (e: BackupException) {
            log.add("backup.refused")
            toast(e.message!!)
        } catch (e: Exception) {
            log.add("backup.error", "op" to "read", "msg" to e.javaClass.simpleName)
            toast("Couldn't read that file")
        }
    }

    fun cancelRestore() { _restore.value = null }

    /** Add the new walks (all or none), then the settings if asked. Sends nothing to Health Connect. */
    fun confirmRestore(withSettings: Boolean) {
        val r = _restore.value ?: return
        // Settings hold the presets a plan walks at: never swap those under a moving belt.
        if (withSettings && running()) return toast("Stop the belt first")
        _restore.value = null
        scope.launch {
            val added = runCatching { withContext(Dispatchers.IO) { store.merge(r.backup.walks) } }.getOrElse {
                log.add("backup.error", "op" to "write", "msg" to it.javaClass.simpleName)
                return@launch toast("Restore failed. Nothing was changed.")
            }
            val settings = r.backup.settings?.takeIf { withSettings }
            settings?.let(prefs::restore)
            log.add("backup.restored", "added" to added, "skipped" to r.backup.walks.size - added, "settings" to (settings != null))
            loadHistory()
            refresh()
            val skipped = r.backup.walks.size - added
            toast(listOfNotNull(
                if (added > 0) "Added ${walks(added)}" else "No new walks",
                "$skipped already here".takeIf { skipped > 0 },
                "settings restored".takeIf { settings != null },
            ).joinToString(", "))
        }
    }

    suspend fun csv(): String = withContext(Dispatchers.IO) { toCsv(store.all()) }

    // ---------- haptics ----------
    private val vibrator get() = app.getSystemService(Vibrator::class.java)
    private fun buzzPart() {
        runCatching { vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 120, 80, 120), -1)) }
    }
    private fun buzzAlarm() {
        runCatching { vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 100, 300, 100, 300), -1)) }
    }

    fun resetPreset(i: Int) = DEFAULT_PRESETS[i]
}
