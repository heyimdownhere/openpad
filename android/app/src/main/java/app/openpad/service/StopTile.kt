// Quick Settings tile: one tap stops the belt, from any app and from the lock
// screen without unlocking. With the belt stopped, a tap just opens OpenPad.
package app.openpad.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.openpad.MainActivity
import app.openpad.OpenPadApp
import app.openpad.WalkUi
import app.openpad.ftms.fmtSpeed
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class StopTile : TileService() {
    private val controller get() = (application as OpenPadApp).controller
    private var job: Job? = null

    /** What the tile shows: lit with the speed while the belt runs, otherwise off. */
    private data class Look(val running: Boolean, val subtitle: String)

    private fun look(ui: WalkUi) = Look(ui.running, when {
        ui.running && ui.connected && ui.speed > 0 -> "${fmtSpeed(ui.speed, ui.unit)} ${ui.unit.speed}"
        ui.running -> ui.stateText
        ui.connected -> "Belt stopped"
        else -> "Not connected"
    })

    override fun onStartListening() {
        job?.cancel()
        job = controller.scope.launch {
            controller.ui.map(::look).distinctUntilChanged().collect { v ->
                val tile = qsTile ?: return@collect
                tile.state = if (v.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                tile.subtitle = v.subtitle
                tile.updateTile()
            }
        }
    }

    override fun onStopListening() {
        job?.cancel()
        job = null
    }

    override fun onDestroy() {
        job?.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        // Decided on the live state, not on what the tile last showed.
        if (controller.ui.value.running) {
            controller.log.add("tile.stop")
            controller.emergencyStop()
        } else if (isLocked) unlockAndRun(::openApp) else openApp()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated") // the Intent version is only used on Android 13
    private fun openApp() {
        val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 5, i, PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }
}
