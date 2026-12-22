// Foreground service that keeps the treadmill connection alive with the
// screen off, and puts − / STOP / + on the notification (usable from the
// lock screen without unlocking). Stops itself once disconnected on purpose.
package app.openpad.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import app.openpad.MainActivity
import app.openpad.OpenPadApp
import app.openpad.R
import app.openpad.WalkUi
import app.openpad.ble.Conn
import app.openpad.ftms.fmtDist
import app.openpad.ftms.fmtSpeed
import app.openpad.ftms.fmtTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class WalkService : Service() {
    companion object {
        const val ACTION_STOP = "app.openpad.STOP"
        const val ACTION_FASTER = "app.openpad.FASTER"
        const val ACTION_SLOWER = "app.openpad.SLOWER"
        const val ACTION_DISCONNECT = "app.openpad.DISCONNECT"
        private const val CH_WALK = "walk.lock"
        private const val CH_WALK_OLD = "walk" // before 0.5.1: "silent", which many phones hide on the lock screen
        private const val CH_ALERT = "alert"
        private const val CH_GOAL = "goal"
        private const val ID_WALK = 1
        private const val ID_ALERT = 2
        private const val ID_GOAL = 3
    }

    private val controller get() = (application as OpenPadApp).controller
    private var job: Job? = null
    private var shown: Content? = null
    private var shownAt = 0L
    private val nm get() = getSystemService(NotificationManager::class.java)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // DEFAULT, not LOW: Samsung (and others) hide silent notifications on the lock screen, and
        // STOP has to show there. No sound or vibration, so it still doesn't make noise. A channel's
        // importance can't be raised once it exists, hence the new id.
        nm.deleteNotificationChannel(CH_WALK_OLD)
        nm.createNotificationChannel(NotificationChannel(CH_WALK, "Walking", NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null)
            enableVibration(false)
            description = "Speed and controls while connected"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "Safety alerts", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Connection lost or STOP refused while the belt may be moving"
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        nm.createNotificationChannel(NotificationChannel(CH_GOAL, "Walk goals", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "You reached the goal you set for a walk"
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Always enter the foreground first: Android requires it within seconds of start.
        val v = view(controller.ui.value)
        startForeground(ID_WALK, build(v), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        shown = v; shownAt = SystemClock.elapsedRealtime()
        when (intent?.action) {
            ACTION_STOP -> { controller.log.add("notif.stop"); controller.emergencyStop() }
            ACTION_FASTER -> controller.nudge(+1)
            ACTION_SLOWER -> controller.nudge(-1)
            ACTION_DISCONNECT -> controller.disconnect()
        }
        if (job == null) job = controller.scope.launch {
            launch {
                controller.ui.collectLatest { ui ->
                    if (!ui.wanted && ui.conn == Conn.DISCONNECTED) {
                        nm.cancel(ID_ALERT)
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                        return@collectLatest
                    }
                    // Re-post only when something visible changes: right away (at most ~3 a second)
                    // for speed, state or controls; every 10 s for distance and steps. The time
                    // counts up by itself (chronometer), so it needs no updates.
                    val v = view(ui)
                    val last = shown
                    val since = SystemClock.elapsedRealtime() - shownAt
                    if (last != null && v.key == last.key && (v.text == last.text || since < 10_000)) return@collectLatest
                    if (last != null && v.key != last.key && since < 300) delay(300 - since) // a newer state cancels this
                    post(v)
                }
            }
            launch {
                controller.notices.collect { (title, text) ->
                    nm.notify(ID_GOAL, Notification.Builder(this@WalkService, CH_GOAL)
                        .setSmallIcon(R.drawable.ic_stat)
                        .setContentTitle(title)
                        .setContentText(text)
                        .setVisibility(Notification.VISIBILITY_PUBLIC)
                        .setContentIntent(openApp)
                        .setAutoCancel(true)
                        .setTimeoutAfter(30 * 60_000L)
                        .build())
                }
            }
            launch {
                controller.ui.map { it.alarm }.distinctUntilChanged().collectLatest { a ->
                    if (a == null) nm.cancel(ID_ALERT)
                    else nm.notify(ID_ALERT, Notification.Builder(this@WalkService, CH_ALERT)
                        .setSmallIcon(R.drawable.ic_stat)
                        .setContentTitle(a.title)
                        .setContentText(a.text)
                        .setStyle(Notification.BigTextStyle().bigText(a.text))
                        .setCategory(Notification.CATEGORY_ALARM)
                        .setVisibility(Notification.VISIBILITY_PUBLIC)
                        .setContentIntent(openApp)
                        .setAutoCancel(true)
                        .build())
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        job = null
        super.onDestroy()
    }

    // Made once: the notification is rebuilt often, the intents never change.
    private val openApp by lazy {
        PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun action(label: String, action: String, code: Int) = Notification.Action.Builder(
        Icon.createWithResource(this, R.drawable.ic_stat), label,
        PendingIntent.getService(this, code, Intent(this, WalkService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE),
    ).build()

    private val controls by lazy {
        listOf(action("−  Slower", ACTION_SLOWER, 1), action("■  STOP", ACTION_STOP, 2), action("+  Faster", ACTION_FASTER, 3))
    }
    private val disconnectAction by lazy { action("Disconnect", ACTION_DISCONNECT, 4) }

    /**
     * What the walk notification shows. [key] holds what must show at once (speed, state,
     * controls); [text] (distance, steps) may lag up to 10 s.
     * [startedAt] is set while the walk time is running: the notification then counts it up itself.
     */
    private data class Content(val key: Key, val text: String, val startedAt: Long?)
    private data class Key(val title: String, val controls: Boolean, val timing: Boolean)

    private fun view(ui: WalkUi): Content {
        val u = ui.unit
        val title = when (ui.conn) {
            Conn.CONNECTED -> if (ui.speed > 0) "${fmtSpeed(ui.speed, u)} ${u.speed}" else ui.stateText
            Conn.CONNECTING -> "Connecting…"
            Conn.DISCONNECTED -> "Reconnecting…"
        }
        val s = ui.summary
        val timing = s != null && ui.connected && ui.sessionActive && ui.speed > 0
        val text = if (s != null) listOfNotNull(
            "${fmtDist(s.distance, u)} ${u.dist}",
            fmtTime(s.seconds).takeIf { !timing },
            s.steps?.let { "$it steps" },
        ).joinToString(" · ")
        else ui.deviceName ?: "Treadmill"
        // Keep the counter's start steady across updates unless it's off by 2 s or more.
        val startedAt = if (timing) {
            val t = System.currentTimeMillis() - s!!.seconds * 1000L
            shown?.startedAt?.takeIf { kotlin.math.abs(it - t) < 2000 } ?: t
        } else null
        return Content(Key(title, ui.connected && ui.running, timing), text, startedAt)
    }

    private fun post(v: Content) {
        nm.notify(ID_WALK, build(v))
        shown = v; shownAt = SystemClock.elapsedRealtime()
    }

    private fun build(v: Content): Notification {
        val b = Notification.Builder(this, CH_WALK)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(v.key.title)
            .setContentText(v.text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_WORKOUT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openApp)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (v.startedAt != null) b.setShowWhen(true).setWhen(v.startedAt).setUsesChronometer(true)
        else b.setShowWhen(false)
        // Android 16+: ask for a Live Update (top of the lock screen, status bar chip) while the belt runs.
        if (v.key.controls && Build.VERSION.SDK_INT >= 36) {
            b.addExtras(Bundle().apply { putBoolean(NotificationCompat.EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        }
        if (v.key.controls) controls.forEach(b::addAction) else b.addAction(disconnectAction)
        return b.build()
    }
}
