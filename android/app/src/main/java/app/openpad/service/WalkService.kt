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
import android.os.IBinder
import app.openpad.MainActivity
import app.openpad.OpenPadApp
import app.openpad.R
import app.openpad.WalkUi
import app.openpad.ble.Conn
import app.openpad.ftms.fmtDist
import app.openpad.ftms.fmtSpeed
import app.openpad.ftms.fmtTime
import kotlinx.coroutines.Job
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
        private const val CH_WALK = "walk"
        private const val CH_ALERT = "alert"
        private const val ID_WALK = 1
        private const val ID_ALERT = 2
    }

    private val controller get() = (application as OpenPadApp).controller
    private var job: Job? = null
    private var lastKey: Any? = null
    private val nm get() = getSystemService(NotificationManager::class.java)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        nm.createNotificationChannel(NotificationChannel(CH_WALK, "Walking", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Speed and controls while connected"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
        nm.createNotificationChannel(NotificationChannel(CH_ALERT, "Safety alerts", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Connection lost or STOP refused while the belt may be moving"
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Always enter the foreground first: Android requires it within seconds of start.
        startForeground(ID_WALK, build(controller.ui.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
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
                    val key = Triple(ui.conn, ui.speed to ui.summary?.seconds, ui.running to ui.unit)
                    if (key != lastKey) { lastKey = key; nm.notify(ID_WALK, build(ui)) }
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
                        .setContentIntent(openApp())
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

    private fun openApp() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun action(action: String, code: Int) = PendingIntent.getService(
        this, code, Intent(this, WalkService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun build(ui: WalkUi): Notification {
        val u = ui.unit
        val title = when (ui.conn) {
            Conn.CONNECTED -> if (ui.speed > 0) "${fmtSpeed(ui.speed, u)} ${u.speed}" else ui.stateText
            Conn.CONNECTING -> "Connecting…"
            Conn.DISCONNECTED -> "Reconnecting…"
        }
        val s = ui.summary
        val text = if (s != null) "${fmtDist(s.distance, u)} ${u.dist} · ${fmtTime(s.seconds)}" + (s.steps?.let { " · $it steps" } ?: "")
        else ui.deviceName ?: "Treadmill"
        val icon = Icon.createWithResource(this, R.drawable.ic_stat)
        val b = Notification.Builder(this, CH_WALK)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_WORKOUT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openApp())
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (ui.connected && ui.running) {
            b.addAction(Notification.Action.Builder(icon, "−  Slower", action(ACTION_SLOWER, 1)).build())
            b.addAction(Notification.Action.Builder(icon, "■  STOP", action(ACTION_STOP, 2)).build())
            b.addAction(Notification.Action.Builder(icon, "+  Faster", action(ACTION_FASTER, 3)).build())
        } else {
            b.addAction(Notification.Action.Builder(icon, "Disconnect", action(ACTION_DISCONNECT, 4)).build())
        }
        return b.build()
    }
}
