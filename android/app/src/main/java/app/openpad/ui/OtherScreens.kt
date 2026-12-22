// Connect, History and Settings screens.
package app.openpad.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.openpad.R
import app.openpad.RestoreUi
import app.openpad.WalkUi
import app.openpad.ble.Found
import app.openpad.data.ThemeChoice
import app.openpad.ftms.SpeedUnit
import app.openpad.ftms.fmtDist
import app.openpad.ftms.fmtSpeed
import app.openpad.ftms.fmtTime
import app.openpad.session.Session
import app.openpad.session.startOfDay
import app.openpad.session.startOfWeek
import app.openpad.session.totals
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
private fun PageHeader(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
        IconText("←", "Back", onBack)
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Section(title: String) {
    Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, color = LocalPal.current.dim, fontSize = 14.sp, modifier = modifier)
}

// ---------------- Connect ----------------

@Composable
fun ConnectScreen(
    ui: WalkUi, scanning: Boolean, timedOut: Boolean, found: List<Found>,
    onConnectLast: () -> Unit, onScan: () -> Unit, onStopScan: () -> Unit, onPick: (Found) -> Unit, onDemo: () -> Unit,
    onHistory: () -> Unit, onSettings: () -> Unit, onFinishHeld: () -> Unit,
) {
    val pal = LocalPal.current
    Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (ui.held) Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(pal.panel).padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Walk paused", fontWeight = FontWeight.Bold)
                Text("Connect and start the belt to carry on", fontSize = 13.sp, color = pal.dim)
            }
            TextButton(onClick = onFinishHeld) { Text("Finish", color = pal.accent, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.weight(1f))
        Image(painterResource(R.drawable.ic_logo), contentDescription = null, modifier = Modifier.size(84.dp).clip(RoundedCornerShape(20.dp)))
        Text("OpenPad", fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp, bottom = 28.dp))

        val listing = scanning || timedOut // searching, or a search that ran out of time
        if (ui.hasLastDevice && !listing) {
            PadButton("Connect to ${ui.lastDeviceName ?: "treadmill"}", onConnectLast, Modifier.fillMaxWidth(),
                bg = pal.accent, fg = pal.onAccent, height = 80.dp, fontSize = 20.sp, weight = FontWeight.ExtraBold, radius = 20.dp)
            TextButton(onClick = onScan, modifier = Modifier.padding(top = 8.dp)) { Text("Find a different treadmill", color = pal.dim) }
        } else if (!listing) {
            PadButton("Find treadmill", onScan, Modifier.fillMaxWidth(), bg = pal.accent, fg = pal.onAccent,
                height = 80.dp, fontSize = 22.sp, weight = FontWeight.ExtraBold, radius = 20.dp)
        } else {
            if (scanning) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = pal.accent)
                Text("  Looking for treadmills…", color = pal.dim)
            } else Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
                // The search stops by itself after 30 s (it's hard on the battery).
                Text(if (found.isEmpty()) "No treadmill found" else "Stopped looking", color = pal.dim, modifier = Modifier.weight(1f))
                TextButton(onClick = onScan) { Text("Search again", color = pal.accent, fontWeight = FontWeight.Bold) }
                if (ui.hasLastDevice) TextButton(onClick = onStopScan) { Text("Back", color = pal.dim) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                for (f in found) {
                    PadButton("${f.name}   ${bars(f.rssi)}", { onPick(f) }, Modifier.fillMaxWidth(), height = 64.dp, fontSize = 18.sp)
                }
            }
            if (found.isEmpty()) Hint("Make sure the treadmill is on and KS Fit is closed.", Modifier.padding(top = 8.dp))
        }
        Hint("Close KS Fit first: the treadmill accepts one connection at a time.", Modifier.padding(top = 16.dp))
        TextButton(onClick = onDemo, modifier = Modifier.padding(top = 12.dp)) { Text("Try the demo (no treadmill needed)", color = pal.accent) }
        Spacer(Modifier.weight(1f))
        Row {
            TextButton(onClick = onHistory) { Text("History", color = pal.dim) }
            TextButton(onClick = onSettings) { Text("Settings", color = pal.dim) }
        }
    }
}

private fun bars(rssi: Int) = when {
    rssi > -60 -> "▂▄▆█"; rssi > -70 -> "▂▄▆"; rssi > -80 -> "▂▄"; else -> "▂"
}

// ---------------- History ----------------

private val WHEN = DateTimeFormatter.ofPattern("EEE, MMM d · h:mm a")

@Composable
fun HistoryScreen(sessions: List<Session>, unit: SpeedUnit, onBack: () -> Unit, onDelete: (Long) -> Unit, onExport: () -> Unit, onRestore: () -> Unit) {
    val pal = LocalPal.current
    var confirm by remember { mutableStateOf<Session?>(null) }
    val now = System.currentTimeMillis()
    fun fmt(t: app.openpad.session.Totals) = if (t.count > 0) "${fmtDist(t.distance, unit)} ${unit.dist} · ${fmtTime(t.seconds)}" else "–"

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        PageHeader("History", onBack)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, t) in listOf("Today" to totals(sessions, startOfDay(now)), "This week" to totals(sessions, startOfWeek(now)))) {
                Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(label, color = pal.dim, fontSize = 13.sp)
                    Text(fmt(t), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    if (t.steps > 0) Text("${NumberFormat.getIntegerInstance().format(t.steps)} steps", color = pal.dim, fontSize = 13.sp)
                }
            }
        }
        LazyColumn(Modifier.weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(sessions, key = { it.start }) { s ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(WHEN.format(Instant.ofEpochMilli(s.start).atZone(ZoneId.systemDefault())))
                        Text(buildString {
                            append("${fmtDist(s.distance, unit)} ${unit.dist} · ${fmtTime(s.seconds)} · ${fmtSpeed(s.avgSpeed, unit)} ${unit.speed} avg")
                            s.steps?.let { append(" · ${NumberFormat.getIntegerInstance().format(it)} steps") }
                            s.energy?.let { append(" · $it kcal") }
                        }, color = pal.dim, fontSize = 13.sp)
                    }
                    IconText("✕", "Delete walk") { confirm = s }
                }
            }
        }
        if (sessions.isEmpty()) {
            Hint("No walks yet.", Modifier.padding(bottom = 12.dp))
            PadButton("Restore a backup", onRestore, Modifier.fillMaxWidth())
        }
        PadButton("Export CSV", onExport, Modifier.fillMaxWidth().padding(vertical = 12.dp), enabled = sessions.isNotEmpty())
    }

    confirm?.let { s ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete this walk?") },
            text = { Text(WHEN.format(Instant.ofEpochMilli(s.start).atZone(ZoneId.systemDefault()))) },
            confirmButton = { TextButton(onClick = { onDelete(s.start); confirm = null }) { Text("Delete", color = pal.stop) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

// ---------------- Restore ----------------

/** What a picked backup holds, before anything is written. */
@Composable
fun RestoreDialog(r: RestoreUi, healthOn: Boolean, onRestore: (Boolean) -> Unit, onDismiss: () -> Unit) {
    val total = r.backup.walks.size
    val hasSettings = r.backup.settings != null
    // On a new phone you want your settings too; on this one they'd undo changes made since.
    var settings by remember(r) { mutableStateOf(hasSettings && r.historyEmpty) }
    val nf = remember { NumberFormat.getIntegerInstance() }
    fun walks(n: Int) = if (n == 1) "1 walk" else "${nf.format(n)} walks"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (r.new > 0) "Add ${walks(r.new)}?" else "Nothing new to add") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(when {
                    total == 0 -> "This file has no walks in it."
                    r.new == 0 -> "The file has ${walks(total)}, and you already have ${if (total == 1) "it" else "all of them"}."
                    r.historyEmpty -> "Your history here is empty."
                    r.new == total && total == 1 -> "It isn't in your history yet."
                    r.new == total -> "None of them are in your history yet."
                    else -> "The file has ${walks(total)}. You already have ${nf.format(total - r.new)}; they stay as they are."
                })
                if (!hasSettings && r.new > 0) Text("From a CSV, start times are only right to the minute. These walks aren't sent to Health Connect.")
                if (hasSettings && healthOn && r.new > 0) Text("Not sent to Health Connect by itself. Use Send all past walks in Settings if you want that.")
                if (hasSettings) Row(
                    Modifier.fillMaxWidth().toggleable(settings, role = Role.Checkbox) { settings = it }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(settings, onCheckedChange = null)
                    Text("Also use its settings (units, theme, presets, step goal, walk screen)", modifier = Modifier.padding(start = 12.dp))
                }
            }
        },
        confirmButton = {
            if (r.new > 0 || hasSettings) TextButton(onClick = { onRestore(settings) }, enabled = r.new > 0 || settings) { Text("Restore", fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(if (r.new > 0 || hasSettings) "Cancel" else "OK") } },
    )
}

// ---------------- Settings ----------------

class SettingsActions(
    val back: () -> Unit,
    val unit: (SpeedUnit) -> Unit,
    val theme: (ThemeChoice) -> Unit,
    val stepGoal: (Int) -> Unit,
    val backup: () -> Unit,
    val restore: () -> Unit,
    val fineRemote: (Boolean) -> Unit,
    val addStopTile: () -> Unit,
    val copyLog: () -> Unit,
    val saveLog: () -> Unit,
    val clearLog: () -> Unit,
    val listen: (Boolean) -> Unit,
    val readErrorCode: () -> Unit,
    val readAutoMode: () -> Unit,
    val health: (app.openpad.health.HealthSync) -> Unit,
    val syncHealth: () -> Unit,
    val disconnect: () -> Unit,
    val forget: () -> Unit,
)

@Composable
fun SettingsScreen(ui: WalkUi, logText: String, version: String, a: SettingsActions) {
    val pal = LocalPal.current
    // Which read is waiting for confirmation: null, "error" or "auto".
    var confirmRead by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        PageHeader("Settings", a.back)

        Section("Units")
        Choices(listOf(SpeedUnit.MPH to "mph · miles", SpeedUnit.KMH to "km/h · km"), ui.unit, a.unit)

        Section("Theme")
        Choices(listOf(ThemeChoice.AUTO to "Auto", ThemeChoice.OLED to "OLED", ThemeChoice.NAVY to "Navy"), ui.theme, a.theme)

        Section("Daily step goal")
        Choices(listOf(5000, 8000, 10000, 12000).map { it to NumberFormat.getIntegerInstance().format(it) }, ui.stepGoal, a.stepGoal)

        Section("Health Connect")
        if (!ui.healthAvailable) {
            Hint("Health Connect isn't available on this phone.")
        } else {
            Choices(listOf(app.openpad.health.HealthSync.BOTH to "On", app.openpad.health.HealthSync.OUT to "Send only", app.openpad.health.HealthSync.OFF to "Off"),
                ui.healthSync, a.health)
            Hint(when (ui.healthSync) {
                app.openpad.health.HealthSync.BOTH -> "Walks are saved to Health Connect, and today's steps from all your apps and devices fill the goal bar" +
                    (ui.healthStepsToday?.let { " (${NumberFormat.getIntegerInstance().format(it)} so far)." } ?: ".")
                app.openpad.health.HealthSync.OUT -> "Each walk is saved to Health Connect (steps, distance, calories, time). The goal bar counts treadmill steps only."
                app.openpad.health.HealthSync.OFF -> "Nothing is shared. On: send walks and read today's total steps. Send only: send walks."
            } + " Health Connect keeps everything on this phone.", Modifier.padding(top = 6.dp))
            if (ui.healthSync != app.openpad.health.HealthSync.OFF) {
                val kg = ui.weightKg
                Hint(when {
                    !ui.weightAllowed -> "Calories come from the treadmill, which assumes an average weight. Allow OpenPad to read your weight for calories that fit you."
                    kg == null -> "Calories come from the treadmill, which assumes an average weight. Add your weight in OpenHealth (or another app) and OpenPad will use it."
                    else -> "Calories are worked out from your weight, " +
                        (if (ui.unit == SpeedUnit.MPH) "%.0f lb".format(kg / 0.45359237) else "%.1f kg".format(kg)) +
                        ", from Health Connect. Each walk also saves its active calories. Send all past walks redoes older walks with it."
                }, Modifier.padding(top = 8.dp))
                if (!ui.weightAllowed) PadButton("Use my weight", { a.health(ui.healthSync) }, Modifier.fillMaxWidth().padding(top = 8.dp))
                PadButton("Send all past walks", a.syncHealth, Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }

        Section("Backup")
        Hint("Save your walks and settings to a file, and put them back on this phone or another. Restoring only adds: walks you already have are kept and never doubled.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            PadButton("Back up…", a.backup, Modifier.weight(1f))
            PadButton("Restore…", a.restore, Modifier.weight(1f))
        }
        Hint("The file stays where you save it. Restore also takes a CSV from History.", Modifier.padding(top = 6.dp))

        Section("Treadmill")
        Hint(when {
            ui.demo -> "Demo mode: a simulated C2S. Walks aren't saved."
            ui.connected -> "${ui.deviceName ?: "Treadmill"}" + (ui.range?.let { " · ${fmtSpeed(it.min, ui.unit)}–${fmtSpeed(it.max, ui.unit)} ${ui.unit.speed}" } ?: "")
            ui.hasLastDevice -> "${ui.lastDeviceName ?: "Treadmill"} (not connected)"
            else -> "No treadmill saved."
        })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            PadButton("Disconnect", a.disconnect, Modifier.weight(1f), enabled = ui.wanted || ui.connected)
            PadButton("Forget", a.forget, Modifier.weight(1f), enabled = ui.hasLastDevice)
        }

        Section("Remote steps")
        val big = if (ui.unit == SpeedUnit.MPH) "0.5 mph" else "0.8 km/h"
        val small = "0.1 ${ui.unit.speed}"
        if (!ui.fineSupported) Hint("Each press of the treadmill's remote changes speed by $big, as set in its firmware. " +
            "Smaller steps aren't offered: this treadmill puts its own step back when OpenPad changes it.")
        else Choices(listOf(false to "Normal · $big", true to "Fine · $small"), ui.fineRemote, a.fineRemote)
        if (ui.fineSupported) Hint(if (ui.fineRemote)
            "Each press of the treadmill's remote changes speed by $small while OpenPad is connected. The belt may head for the bigger step for a moment before it settles. If presses still jump by $big, your treadmill doesn't report them and this can't work."
        else "Each press of the treadmill's remote changes speed by $big, as set in its firmware. Fine turns each press into $small while OpenPad is connected.",
            Modifier.padding(top = 6.dp))

        Section("Lock screen STOP")
        Hint("Add a Stop belt button to Quick Settings: swipe down from any app, or on the lock screen, and tap it. No unlock needed, unless your phone blocks Quick Settings while locked.")
        PadButton("Add to Quick Settings", a.addStopTile, Modifier.fillMaxWidth().padding(top = 8.dp))

        Section("Troubleshooting log")
        Hint("Stored only on this phone. It holds connection events and raw treadmill bytes, never personal details. Nothing is sent anywhere unless you share it yourself.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
            PadButton("Copy", a.copyLog, Modifier.weight(1f))
            PadButton("Save…", a.saveLog, Modifier.weight(1f))
            PadButton("Clear", a.clearLog, Modifier.weight(1f))
        }
        Box(Modifier.fillMaxWidth().heightIn(max = 300.dp).clip(RoundedCornerShape(12.dp)).background(pal.panel)
            .verticalScroll(rememberScrollState(Int.MAX_VALUE)).horizontalScroll(rememberScrollState()).padding(10.dp)) {
            SelectionContainer {
                Text(logText.ifBlank { "(empty)" }, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp, softWrap = false)
            }
        }
        Hint("Shows the latest 100 lines. Copy and Save… get the whole log.", Modifier.padding(top = 6.dp))

        Section("Developer")
        Hint("Listen-only: records what the treadmill sends on KingSmith's extra Bluetooth services into the log. OpenPad never writes to them. Takes effect on the next connect.")
        Choices(listOf(false to "Listen: off", true to "Listen: on"), ui.listenPrivate, a.listen)
        Spacer(Modifier.size(8.dp))
        PadButton("Read error code (experimental)", { confirmRead = "error" }, Modifier.fillMaxWidth(), enabled = ui.connected && !ui.running)
        Hint("Sends one read request (72 00 01 05 78) with the belt stopped, and logs the reply. 0 = no fault.", Modifier.padding(top = 6.dp))
        Spacer(Modifier.size(8.dp))
        PadButton("Check auto mode (experimental)", { confirmRead = "auto" }, Modifier.fillMaxWidth(), enabled = ui.connected && !ui.running)
        Hint("Sends one read request (72 00 01 0A 7D) with the belt stopped: does the treadmill report auto mode support, and which mode is it in? Doesn't change anything.", Modifier.padding(top = 6.dp))

        Text("OpenPad $version. No accounts, no analytics. This app has no internet permission.",
            color = pal.dim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 24.dp))
    }

    confirmRead?.let { which ->
        AlertDialog(
            onDismissRequest = { confirmRead = null },
            title = { Text(if (which == "auto") "Check auto mode?" else "Read error code?") },
            text = { Text("Sends KingSmith's unlock handshake (if not sent yet on this connection), then one property read. The belt must be stopped. Neither changes a setting; both were tested on the C2S. Stand clear of the belt.") },
            confirmButton = { TextButton(onClick = { confirmRead = null; if (which == "auto") a.readAutoMode() else a.readErrorCode() }) { Text("Send once") } },
            dismissButton = { TextButton(onClick = { confirmRead = null }) { Text("Cancel") } },
        )
    }
}
