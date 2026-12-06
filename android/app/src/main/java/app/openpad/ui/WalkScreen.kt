// The walk screen (mockup 18): big live speed + tiles on the left, a
// vertical speed rail on the right (thumb side), three presets and a huge
// START/STOP at the bottom.
package app.openpad.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.openpad.WalkUi
import app.openpad.ble.Conn
import app.openpad.ftms.SpeedRange
import app.openpad.ftms.SpeedUnit
import app.openpad.ftms.fmtDist
import app.openpad.ftms.fmtSpeed
import app.openpad.ftms.fmtTime
import app.openpad.ftms.stepSpeed
import java.text.NumberFormat

class WalkActions(
    val main: () -> Unit,
    val nudge: (Int) -> Unit,
    val setTarget: (Double) -> Unit,
    val preset: (Int) -> Unit,
    val savePreset: (Int, Double) -> Unit,
    val defaultPreset: (Int) -> Double,
    val history: () -> Unit,
    val settings: () -> Unit,
    val cancel: () -> Unit,
)

@Composable
fun WalkScreen(ui: WalkUi, a: WalkActions) {
    val pal = LocalPal.current
    var editing by remember { mutableStateOf<Int?>(null) }
    val canAdjust = ui.connected && ui.running

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // header
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(48.dp)) {
            val dot = when (ui.conn) { Conn.CONNECTED -> pal.ok; Conn.CONNECTING -> pal.warn; Conn.DISCONNECTED -> pal.dim }
            Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(8.dp))
            Text(
                when (ui.conn) {
                    Conn.CONNECTED -> ui.deviceName ?: "Connected"
                    Conn.CONNECTING -> "Connecting…"
                    Conn.DISCONNECTED -> if (ui.wanted) "Reconnecting…" else "Disconnected"
                },
                color = pal.dim, fontSize = 15.sp,
            )
            if (ui.demo) {
                Text("  DEMO", color = pal.warn, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                androidx.compose.material3.TextButton(onClick = a.cancel) { Text("Exit", color = pal.accent) }
            }
            if (!ui.connected && !ui.running) {
                androidx.compose.material3.TextButton(onClick = a.cancel) { Text("Cancel", color = pal.accent) }
            }
            Spacer(Modifier.weight(1f))
            IconText("☰", "History", a.history)
            IconText("⚙", "Settings", a.settings)
        }

        // main: left numbers, right rail
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.padding(top = 12.dp)) {
                    Text(fmtSpeed(ui.speed, ui.unit), style = Numbers, fontSize = 104.sp, lineHeight = 96.sp, letterSpacing = (-3).sp, color = pal.text,
                        modifier = Modifier.semantics { contentDescription = "Speed ${fmtSpeed(ui.speed, ui.unit)} ${ui.unit.speed}" })
                    Text("${ui.unit.speed} · ${ui.stateText}", color = pal.dim, fontSize = 17.sp, modifier = Modifier.padding(top = 8.dp))
                }
                Tiles(ui)
            }
            Column(Modifier.width(96.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PadButton("+", { a.nudge(+1) }, Modifier.fillMaxWidth(), enabled = canAdjust, height = 56.dp, fontSize = 28.sp, radius = 18.dp, label = "Faster")
                SpeedRail(ui.target ?: ui.speed, ui.effectiveRange, ui.unit, canAdjust, a.setTarget, Modifier.weight(1f).fillMaxWidth())
                PadButton("−", { a.nudge(-1) }, Modifier.fillMaxWidth(), enabled = canAdjust, height = 56.dp, fontSize = 28.sp, radius = 18.dp, label = "Slower")
            }
        }

        // presets: tap = go, long-press = edit
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ui.presets.forEachIndexed { i, v ->
                val on = ui.running && ui.target != null && kotlin.math.abs(ui.target - v) < 0.05
                PresetButton(fmtSpeed(v, ui.unit), on, ui.connected, { a.preset(i) }, { editing = i },
                    "Walk at ${fmtSpeed(v, ui.unit)} ${ui.unit.speed}, hold to edit", Modifier.weight(1f))
            }
        }

        val stop = ui.running
        PadButton(
            if (stop) "STOP" else "START", a.main, Modifier.fillMaxWidth(),
            bg = if (stop) pal.stop else pal.accent, fg = if (stop) androidx.compose.ui.graphics.Color.White else pal.onAccent,
            enabled = ui.connected || stop, height = 84.dp, fontSize = 26.sp, weight = FontWeight.ExtraBold, radius = 22.dp,
        )
    }

    editing?.let { i ->
        PresetEditor(i, ui.presets[i], ui.unit, ui.range, a.defaultPreset(i), onSave = { a.savePreset(i, it); editing = null }, onDismiss = { editing = null })
    }
}

@Composable
private fun Tiles(ui: WalkUi) {
    val s = ui.summary
    val showKcal = s?.energy != null || ui.reading.energy != null
    val showSteps = s?.steps != null || ui.reading.steps != null
    val tiles = buildList {
        add("Distance" to "${fmtDist(s?.distance, ui.unit)} ${ui.unit.dist}")
        add("Time" to fmtTime(s?.seconds))
        if (showKcal) add("Calories" to "${s?.energy ?: 0}")
        if (showSteps) add("Steps" to NumberFormat.getIntegerInstance().format(s?.steps ?: 0))
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        tiles.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (label, value) -> Tile(label, value, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Tile(label: String, value: String, modifier: Modifier) {
    val pal = LocalPal.current
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(pal.panel).padding(horizontal = 14.dp, vertical = 10.dp)
        .semantics(mergeDescendants = true) {}) {
        Text(label, color = pal.dim, fontSize = 13.sp)
        Text(value, style = Numbers, fontSize = 22.sp, color = pal.text, maxLines = 1)
    }
}

/** Vertical slider: drag or tap anywhere on it to set speed. */
@Composable
private fun SpeedRail(value: Double, range: SpeedRange, unit: SpeedUnit, enabled: Boolean, onChange: (Double) -> Unit, modifier: Modifier) {
    val pal = LocalPal.current
    val view = LocalView.current
    val change by rememberUpdatedState(onChange)
    val f = if (value > 0) ((value - range.min) / (range.max - range.min)).coerceIn(0.0, 1.0).toFloat() else 0f

    BoxWithConstraints(
        modifier
            .clip(RoundedCornerShape(26.dp))
            .background(pal.panel)
            .alpha(if (enabled) 1f else 0.4f)
            .semantics {
                contentDescription = "Speed"
                stateDescription = "${fmtSpeed(value, unit)} ${unit.speed}"
                progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.min.toFloat()..range.max.toFloat())
                if (enabled) setProgress { onChange(it.toDouble()); true } else disabled()
            }
            .pointerInput(enabled, range) {
                if (!enabled) return@pointerInput
                fun at(y: Float) {
                    val frac = (1f - y / size.height).coerceIn(0f, 1f)
                    change(range.min + frac * (range.max - range.min))
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    at(down.position.y)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        at(c.position.y); c.consume()
                    }
                }
            },
    ) {
        val h = maxHeight
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(f).background(pal.accent))
        Box(Modifier.align(Alignment.BottomCenter).offset(y = -(h * f) + 4.dp).padding(horizontal = 12.dp).fillMaxWidth().height(8.dp)
            .clip(RoundedCornerShape(4.dp)).background(androidx.compose.ui.graphics.Color.White))
        Text(fmtSpeed(range.max, unit), color = pal.dim, fontSize = 13.sp, modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
        Text(fmtSpeed(if (value > 0) value else range.min, unit), fontSize = 13.sp, fontWeight = FontWeight.Bold,
            color = if (value > 0 && f > 0.06f) pal.onAccent else pal.dim,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PresetButton(text: String, on: Boolean, enabled: Boolean, onTap: () -> Unit, onLong: () -> Unit, label: String, modifier: Modifier) {
    val pal = LocalPal.current
    val view = LocalView.current
    Box(
        modifier.height(56.dp).clip(RoundedCornerShape(16.dp)).background(if (on) pal.accent else pal.panel)
            .alpha(if (enabled) 1f else 0.4f)
            .combinedClickable(
                enabled = enabled,
                onClickLabel = "Walk at this speed",
                onLongClickLabel = "Edit preset",
                onClick = { view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); onTap() },
                onLongClick = { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onLong() },
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Numbers, fontSize = 21.sp, color = if (on) pal.onAccent else pal.text)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PresetEditor(i: Int, start: Double, unit: SpeedUnit, range: SpeedRange?, default: Double, onSave: (Double) -> Unit, onDismiss: () -> Unit) {
    val pal = LocalPal.current
    var v by remember { mutableDoubleStateOf(start) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = pal.panel2, contentColor = pal.text) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text("Edit preset ${i + 1}", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("Long-press any preset to change it. Saved on this phone only.", color = pal.dim)
            Row(verticalAlignment = Alignment.CenterVertically) {
                PadButton("−", { v = stepSpeed(v, -1, unit, range) }, Modifier.size(72.dp), fontSize = 28.sp, radius = 36.dp, label = "Lower by 0.1")
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(fmtSpeed(v, unit), style = Numbers, fontSize = 72.sp, lineHeight = 72.sp)
                    Text(unit.speed, color = pal.dim)
                }
                PadButton("+", { v = stepSpeed(v, +1, unit, range) }, Modifier.size(72.dp), fontSize = 28.sp, radius = 36.dp, label = "Raise by 0.1")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PadButton("Reset", { v = default }, Modifier.weight(1f), height = 60.dp)
                PadButton("Save", { onSave(v) }, Modifier.weight(1f), bg = pal.accent, fg = pal.onAccent, height = 60.dp)
            }
        }
    }
}

