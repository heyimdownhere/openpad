// The walk screen (canvas board H with F's goal strip): today's step goal,
// big stacked stats on the left, a speed rail with 0.5 mph marks on the
// right (thumb side), three presets and a huge START/STOP at the bottom.
// The stats are the user's pick (✎ in the header, or long-press the stats).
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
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
import app.openpad.GoalUi
import app.openpad.PlanUi
import app.openpad.WalkUi
import app.openpad.session.Goal
import app.openpad.session.GoalKind
import app.openpad.session.PART_NAMES
import app.openpad.session.goalDistance
import app.openpad.session.PLANS
import app.openpad.session.Plan
import app.openpad.ble.Conn
import app.openpad.data.DEFAULT_TILES
import app.openpad.data.MAX_TILES
import app.openpad.data.Tile
import app.openpad.ftms.SpeedRange
import app.openpad.ftms.SpeedUnit
import app.openpad.ftms.fmtDist
import app.openpad.ftms.fmtPace
import app.openpad.ftms.fmtSpeed
import app.openpad.ftms.fmtTime
import app.openpad.ftms.fromSpeed
import app.openpad.ftms.railMarks
import app.openpad.ftms.stepSpeed
import java.text.NumberFormat
import kotlinx.coroutines.delay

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
    val setLayout: (List<Tile>, Boolean) -> Unit,
    val saveNow: () -> Unit,
    val hold: () -> Unit,
    val startPlan: (Plan) -> Unit,
    val startGoal: (Goal, Int) -> Unit,
    val endPlan: () -> Unit,
)

@Composable
fun WalkScreen(ui: WalkUi, a: WalkActions) {
    val pal = LocalPal.current
    var editing by remember { mutableStateOf<Int?>(null) }
    var customizing by remember { mutableStateOf(false) }
    var choosingPlan by remember { mutableStateOf(false) }
    var choosingGoal by remember { mutableStateOf(false) }
    val canAdjust = ui.connected && ui.running

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // header
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(48.dp)) {
            val dot = when (ui.conn) { Conn.CONNECTED -> pal.ok; Conn.CONNECTING -> pal.warn; Conn.DISCONNECTED -> pal.dim }
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(dot))
                Spacer(Modifier.width(8.dp))
                Text(
                    when (ui.conn) {
                        Conn.CONNECTED -> ui.deviceName ?: "Connected"
                        Conn.CONNECTING -> "Connecting…"
                        Conn.DISCONNECTED -> if (ui.wanted) "Reconnecting…" else "Disconnected"
                    },
                    color = pal.dim, fontSize = 15.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (ui.demo) {
                    Text("  DEMO", color = pal.warn, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    androidx.compose.material3.TextButton(onClick = a.cancel) { Text("Exit", color = pal.accent) }
                }
                if (!ui.connected && !ui.running) {
                    androidx.compose.material3.TextButton(onClick = a.cancel) { Text("Cancel", color = pal.accent) }
                }
            }
            if (ui.connected && ui.plan == null && ui.goal == null) PadButton("Plans", { choosingPlan = true }, height = 40.dp, fontSize = 15.sp, radius = 12.dp,
                label = "Plans and goals for this walk")
            IconText("✎", "Customize screen", { customizing = true })
            IconText("☰", "History", a.history)
            IconText("⚙", "Settings", a.settings)
        }

        if (ui.goalBar) GoalStrip(ui.stepsToday, ui.stepGoal)

        // main: stacked stats on the left, speed rail on the right (thumb side)
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Stats(ui, Modifier.weight(1f).fillMaxHeight().pointerInput(Unit) { detectTapGestures(onLongPress = { customizing = true }) })
            Column(Modifier.width(96.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StepButton("+", { a.nudge(+1) }, Modifier.fillMaxWidth(), enabled = canAdjust, label = "Faster")
                SpeedRail(ui.target ?: ui.speed, ui.effectiveRange, ui.unit, canAdjust, a.setTarget, Modifier.weight(1f).fillMaxWidth())
                StepButton("−", { a.nudge(-1) }, Modifier.fillMaxWidth(), enabled = canAdjust, label = "Slower")
            }
        }

        // Belt stopped mid-walk: count down to the automatic save, offer Pause and Finish.
        if (ui.sessionActive && !ui.running) PausedCard(ui.saveInMs, ui.held, a.hold, a.saveNow)
        ui.plan?.let { PlanCard(it, ui.unit, a.endPlan) }
        ui.goal?.let { GoalCard(it, ui.unit, a.endPlan) }

        // presets: tap = go, long-press = edit
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ui.presets.forEachIndexed { i, v ->
                val on = ui.running && ui.target != null && kotlin.math.abs(ui.target - v) < 0.05
                PresetButton(fmtSpeed(v, ui.unit), on, ui.connected, { a.preset(i) }, { editing = i },
                    "Walk at ${fmtSpeed(v, ui.unit)} ${ui.unit.speed}, hold to edit", Modifier.weight(1f))
            }
        }

        val stop = ui.running
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PadButton(
                if (stop) "STOP" else "START", a.main, Modifier.weight(1f),
                bg = if (stop) pal.stop else pal.accent, fg = if (stop) androidx.compose.ui.graphics.Color.White else pal.onAccent,
                enabled = ui.connected || stop, height = 84.dp, fontSize = 26.sp, weight = FontWeight.ExtraBold, radius = 22.dp,
            )
        }
    }

    if (choosingPlan) {
        PlanSheet(ui.presets, ui.unit, onPick = { choosingPlan = false; a.startPlan(it) },
            onGoal = { choosingPlan = false; choosingGoal = true }, onDismiss = { choosingPlan = false })
    }

    if (choosingGoal) {
        GoalSheet(ui, onStart = { g, i -> choosingGoal = false; a.startGoal(g, i) }, onDismiss = { choosingGoal = false })
    }

    if (customizing) {
        Customize(ui.tiles, ui.goalBar, a.setLayout, onDismiss = { customizing = false })
    }

    editing?.let { i ->
        PresetEditor(i, ui.presets[i], ui.unit, ui.range, a.defaultPreset(i), onSave = { a.savePreset(i, it); editing = null }, onDismiss = { editing = null })
    }
}

/** Today's steps against the daily goal: a line of text over a thin bar. */
@Composable
private fun GoalStrip(steps: Int, goal: Int) {
    val pal = LocalPal.current
    val nf = remember { NumberFormat.getIntegerInstance() }
    val f = if (goal > 0) (steps.toFloat() / goal).coerceIn(0f, 1f) else 0f
    val pct = if (goal > 0) (steps * 100L / goal).toInt() else 0
    Column(verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "${nf.format(steps)} of ${nf.format(goal)} steps today" }) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(nf.format(steps), style = Numbers, fontSize = 20.sp, color = pal.text)
            Text(" / ${nf.format(goal)} steps today", color = pal.dim, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text("$pct%", color = if (pct >= 100) pal.accent else pal.dim, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(pal.line)) {
            Box(Modifier.fillMaxWidth(f).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(pal.accent))
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, color = LocalPal.current.dim, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp)
}

@Composable
private fun BigStat(label: String, value: String, size: Int, unit: String? = null, modifier: Modifier = Modifier) {
    val pal = LocalPal.current
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Label(label)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = Numbers, fontSize = size.sp, lineHeight = (size + 4).sp, color = pal.text, maxLines = 1)
            if (unit != null) Text(" $unit", color = pal.dim, fontSize = 15.sp, modifier = Modifier.padding(bottom = 4.dp))
        }
    }
}

@Composable
private fun Rule() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(LocalPal.current.line))
}

private const val DASH = "–"

/** One stat as shown: a caps label, the value, and an optional unit. */
private class TileView(val label: String, val value: String, val unit: String?)

private fun tileName(t: Tile) = when (t) {
    Tile.SPEED -> "Speed"; Tile.TIME -> "Time"; Tile.DISTANCE -> "Distance"
    Tile.STEPS -> "Steps"; Tile.KCAL -> "Calories"; Tile.PACE -> "Pace"
    Tile.AVG_SPEED -> "Average speed"; Tile.MAX_SPEED -> "Top speed"
    Tile.CADENCE -> "Cadence (steps/min)"; Tile.GOAL_LEFT -> "Steps to goal"; Tile.CLOCK -> "Clock"
}

private fun tileView(t: Tile, ui: WalkUi, clock: String, nf: NumberFormat): TileView {
    val s = ui.summary
    val u = ui.unit
    return when (t) {
        Tile.SPEED -> TileView("SPEED", fmtSpeed(ui.speed, u), u.speed)
        Tile.TIME -> TileView("TIME", fmtTime(s?.seconds), null)
        Tile.DISTANCE -> TileView("DISTANCE", fmtDist(s?.distance, u), u.dist)
        Tile.STEPS -> TileView("STEPS", s?.steps?.let(nf::format) ?: if (ui.reading.steps != null) "0" else DASH, null)
        Tile.KCAL -> TileView("KCAL", s?.energy?.toString() ?: if (ui.reading.energy != null) "0" else DASH, null)
        Tile.PACE -> TileView("PACE", fmtPace(ui.speed, u), "/${u.dist}")
        Tile.AVG_SPEED -> TileView("AVG SPEED", if (s != null && s.seconds > 0) fmtSpeed(s.avgSpeed, u) else DASH, u.speed)
        Tile.MAX_SPEED -> TileView("TOP SPEED", if (s != null && s.maxSpeed > 0) fmtSpeed(s.maxSpeed, u) else DASH, u.speed)
        Tile.CADENCE -> TileView("CADENCE",
            if (s?.steps != null && s.seconds >= 30) "${Math.round(s.steps * 60.0 / s.seconds)}" else DASH, "spm")
        Tile.GOAL_LEFT -> TileView("TO GOAL", nf.format(maxOf(0, ui.stepGoal - ui.stepsToday)), "steps")
        Tile.CLOCK -> TileView("CLOCK", clock, null)
    }
}

/** The user's stats: the first one huge, the next two large, the rest small in pairs. */
@Composable
private fun Stats(ui: WalkUi, modifier: Modifier) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val clock = if (Tile.CLOCK in ui.tiles) {
        val fmt = remember { android.text.format.DateFormat.getTimeFormat(ctx) }
        produceState(fmt.format(java.util.Date())) { while (true) { delay(5_000); value = fmt.format(java.util.Date()) } }.value
    } else ""
    val nf = remember { NumberFormat.getIntegerInstance() }
    val views = ui.tiles.map { tileView(it, ui, clock, nf) }
    Column(modifier) {
        views.firstOrNull()?.let { h ->
            Column(Modifier.padding(top = 8.dp, bottom = 14.dp)) {
                Label(listOfNotNull(h.label, h.unit?.uppercase(), ui.stateText.uppercase()).joinToString(" · "))
                val size = when (h.value.length) { in 0..4 -> 104; 5 -> 92; 6 -> 78; else -> 66 }
                Text(h.value, style = Numbers, fontSize = size.sp, lineHeight = (size - 4).sp, letterSpacing = (-3).sp, color = pal.text, maxLines = 1,
                    modifier = Modifier.semantics { contentDescription = "${h.label.lowercase()} ${h.value} ${h.unit ?: ""}" })
            }
        }
        views.drop(1).take(2).forEachIndexed { i, v ->
            Rule()
            BigStat(v.label, v.value, if (i == 0) 48 else 40, v.unit, Modifier.padding(vertical = 14.dp))
        }
        views.drop(3).chunked(2).forEachIndexed { i, pair ->
            if (i == 0) Rule()
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { BigStat(it.label, it.value, 26, it.unit, Modifier.weight(1f)) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** Pick which stats show and in what order. Changes apply at once and stay on this phone. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun Customize(tiles: List<Tile>, goalBar: Boolean, onChange: (List<Tile>, Boolean) -> Unit, onDismiss: () -> Unit) {
    val pal = LocalPal.current
    fun set(l: List<Tile>) = onChange(l, goalBar)
    fun move(i: Int, d: Int) = set(tiles.toMutableList().apply { add(i + d, removeAt(i)) })
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = pal.panel2, contentColor = pal.text) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Customize walk screen", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text("The first stat is the biggest. Saved on this phone only.", color = pal.dim)
            Label("SHOWN")
            tiles.forEachIndexed { i, t ->
                val size = when (i) { 0 -> "Huge"; 1, 2 -> "Large"; else -> "Small" }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(tileName(t), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text(size, color = pal.dim, fontSize = 13.sp)
                    }
                    PadButton("↑", { move(i, -1) }, Modifier.size(48.dp), enabled = i > 0, height = 48.dp, fontSize = 18.sp, label = "Move ${tileName(t)} up")
                    PadButton("↓", { move(i, +1) }, Modifier.size(48.dp), enabled = i < tiles.lastIndex, height = 48.dp, fontSize = 18.sp, label = "Move ${tileName(t)} down")
                    PadButton("✕", { set(tiles - t) }, Modifier.size(48.dp), enabled = tiles.size > 1, height = 48.dp, fontSize = 16.sp, label = "Remove ${tileName(t)}")
                }
            }
            val hidden = Tile.entries - tiles.toSet()
            if (hidden.isNotEmpty()) {
                Label(if (tiles.size >= MAX_TILES) "ADD (REMOVE ONE FIRST, $MAX_TILES MAX)" else "ADD")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    hidden.forEach { t -> PadButton("+ ${tileName(t)}", { set(tiles + t) }, enabled = tiles.size < MAX_TILES, height = 44.dp, label = "Add ${tileName(t)}") }
                }
            }
            Label("DAILY GOAL BAR")
            Choices(listOf(true to "Show", false to "Hide"), goalBar) { onChange(tiles, it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PadButton("Reset", { onChange(DEFAULT_TILES, true) }, Modifier.weight(1f), height = 56.dp)
                PadButton("Done", onDismiss, Modifier.weight(1f), bg = pal.accent, fg = pal.onAccent, height = 56.dp)
            }
        }
    }
}

/** Vertical slider: drag or tap anywhere on it to set speed. */
@Composable
private fun SpeedRail(value: Double, range: SpeedRange, unit: SpeedUnit, enabled: Boolean, onChange: (Double) -> Unit, modifier: Modifier) {
    val pal = LocalPal.current
    val view = LocalView.current
    val change by rememberUpdatedState(onChange)
    val f = if (value > 0) ((value - range.min) / (range.max - range.min)).coerceIn(0.0, 1.0).toFloat() else 0f
    val marks = remember(range, unit) { railMarks(range, unit) }
    val marksKmh = remember(marks) { marks.map { fromSpeed(it, unit) } }
    fun fracOf(kmh: Double) = ((kmh - range.min) / (range.max - range.min)).coerceIn(0.0, 1.0).toFloat()
    fun yOf(kmh: Double, h: Float) = (1f - fracOf(kmh)) * h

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
            .pointerInput(enabled, range, unit) {
                if (!enabled) return@pointerInput
                fun valueAt(y: Float) = range.min + (1f - y / size.height).coerceIn(0f, 1f) * (range.max - range.min)
                fun at(y: Float) = change(valueAt(y))
                awaitEachGesture {
                    val down = awaitFirstDown()
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    // A tap close to a mark lands exactly on it (e.g. 2.5 mph, not 2.47).
                    val snapPx = 16.dp.toPx()
                    val mark = marksKmh.minByOrNull { kotlin.math.abs(yOf(it, size.height.toFloat()) - down.position.y) }
                    if (mark != null && kotlin.math.abs(yOf(mark, size.height.toFloat()) - down.position.y) < snapPx) change(mark)
                    else at(down.position.y)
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
        Box(Modifier.align(Alignment.BottomStart).offset(x = 10.dp, y = -(h * f) + 4.dp).width(30.dp).height(8.dp)
            .clip(RoundedCornerShape(4.dp)).background(androidx.compose.ui.graphics.Color.White))
        // Marks every 0.5 mph (1 km/h): a number and a tick on the right edge.
        // Skipped while the rail is shorter than one label (Android can measure it at 0 height while
        // the window resizes or goes to the background): the clamp below would have an empty range and crash.
        if (h >= 24.dp) marks.forEachIndexed { i, m ->
            val mf = fracOf(marksKmh[i])
            val onFill = value > 0 && mf <= f
            val whole = kotlin.math.abs(m - Math.round(m)) < 1e-6
            val c = if (onFill) pal.onAccent else pal.dim
            val y = (h * (1f - mf)).coerceIn(12.dp, h - 12.dp) - 12.dp
            Row(Modifier.align(Alignment.TopEnd).offset(y = y).height(24.dp).padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (whole) "%.0f".format(m) else "%.1f".format(m), color = c, fontSize = 13.sp,
                    fontWeight = if (whole) FontWeight.Bold else FontWeight.Medium)
                Box(Modifier.width(if (whole) 14.dp else 8.dp).height(2.dp).clip(RoundedCornerShape(1.dp)).background(c))
            }
        }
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
                StepButton("−", { v = stepSpeed(v, -1, unit, range) }, Modifier.size(72.dp), height = 72.dp, radius = 36.dp, label = "Lower by 0.1")
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(fmtSpeed(v, unit), style = Numbers, fontSize = 72.sp, lineHeight = 72.sp)
                    Text(unit.speed, color = pal.dim)
                }
                StepButton("+", { v = stepSpeed(v, +1, unit, range) }, Modifier.size(72.dp), height = 72.dp, radius = 36.dp, label = "Raise by 0.1")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PadButton("Reset", { v = default }, Modifier.weight(1f), height = 60.dp)
                PadButton("Save", { onSave(v) }, Modifier.weight(1f), bg = pal.accent, fg = pal.onAccent, height = 60.dp)
            }
        }
    }
}


/** "Belt stopped" card: countdown ring to the automatic save, Pause to stop the countdown, Finish to save now. */
@Composable
private fun PausedCard(saveInMs: Long?, held: Boolean, hold: () -> Unit, finish: () -> Unit) {
    val pal = LocalPal.current
    val left = saveInMs ?: 0L
    val frac = if (held) 1f else (left.toFloat() / app.openpad.session.PAUSE_GRACE_MS).coerceIn(0f, 1f)
    Row(
        Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp)).background(pal.panel)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val w = 4.dp.toPx()
                val inset = w / 2
                val sz = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
                val tl = androidx.compose.ui.geometry.Offset(inset, inset)
                drawArc(pal.line, 0f, 360f, false, tl, sz, style = androidx.compose.ui.graphics.drawscope.Stroke(w))
                drawArc(pal.accent, -90f, 360f * frac, false, tl, sz,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round))
            }
            Text(when { held -> "❚❚"; saveInMs == null -> "…"; else -> fmtTime(((left + 999) / 1000).toInt()) },
                fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f)) {
            Text(if (held) "Walk paused" else "Belt stopped", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(if (held) "Start the belt to carry on" else "Saves to History on its own", fontSize = 13.sp, color = pal.dim)
        }
        if (!held) StepButton("Pause", hold, height = 48.dp, radius = 14.dp, fontSize = 16.sp, label = "Pause this walk: don't save it, so you can carry on later")
        StepButton("Finish", finish, height = 48.dp, radius = 14.dp, fontSize = 16.sp, label = "Finish and save this walk now")
    }
}

/** Pick a hands-free plan. Speeds come from the presets, so plans follow your own pace. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlanSheet(presets: List<Double>, unit: SpeedUnit, onPick: (Plan) -> Unit, onGoal: () -> Unit, onDismiss: () -> Unit) {
    val pal = LocalPal.current
    val speeds = PART_NAMES.indices.joinToString(" · ") { "${PART_NAMES[it]} ${fmtSpeed(presets[it], unit)}" }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = pal.panel2, contentColor = pal.text) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Walk to a goal", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            SheetRow("Distance or steps", null, "At your goal the belt stops, or your phone just tells you", "Set a goal for this walk", onGoal)
            Text("Hands-free plans", fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
            Text("OpenPad changes the speed for you and stops the belt at the end. STOP, − / +, the rail or a preset take back control.",
                color = pal.dim)
            Text("Your presets: $speeds ${unit.speed}", color = pal.dim, fontSize = 14.sp)
            PLANS.forEach { p ->
                SheetRow(p.name, "${p.seconds / 60} min", p.about, "Start ${p.name}, ${p.seconds / 60} minutes: ${p.about}") { onPick(p) }
            }
            PadButton("Cancel", onDismiss, Modifier.fillMaxWidth(), height = 56.dp)
        }
    }
}

/** One tappable choice in a sheet: a name, an optional value on the right, and a line about it. */
@Composable
private fun SheetRow(name: String, value: String?, about: String, label: String, onClick: () -> Unit) {
    val pal = LocalPal.current
    androidx.compose.material3.Surface(
        onClick = onClick, shape = RoundedCornerShape(16.dp), color = pal.panel, contentColor = pal.text,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (value != null) Text(value, color = pal.accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Text(about, color = pal.dim, fontSize = 13.sp)
        }
    }
}

/** Set a goal for this walk. Remembers the last choice, so the usual one is a single tap on Start. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GoalSheet(ui: WalkUi, onStart: (Goal, Int) -> Unit, onDismiss: () -> Unit) {
    val pal = LocalPal.current
    val unit = ui.unit
    val nf = remember { NumberFormat.getIntegerInstance() }
    val last = remember { ui.lastGoal }
    var kind by remember { mutableStateOf(last.kind) }
    var stop by remember { mutableStateOf(last.stop) }
    var preset by remember { mutableStateOf(1) }
    val walked = if (ui.sessionActive) ui.summary?.distance ?: 0 else 0
    var meters by remember { mutableStateOf(goalDistance(last.amount, 0, unit)) }
    val stepsLeft = maxOf(0, ui.stepGoal - ui.stepsToday)
    val reached = if (kind == GoalKind.STEPS) stepsLeft == 0 else meters <= walked
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = pal.panel2, contentColor = pal.text) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Walk to a goal", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Choices(listOf(GoalKind.DISTANCE to "Distance", GoalKind.STEPS to "Today's steps"), kind) { kind = it }
            if (kind == GoalKind.DISTANCE) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StepButton("−", { meters = goalDistance(meters, -1, unit) }, Modifier.size(72.dp), height = 72.dp, radius = 36.dp, label = "Shorter")
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("%.1f".format(app.openpad.ftms.distIn(meters, unit)), style = Numbers, fontSize = 60.sp, lineHeight = 60.sp)
                        Text(if (unit == SpeedUnit.MPH) "miles" else "km", color = pal.dim)
                    }
                    StepButton("+", { meters = goalDistance(meters, +1, unit) }, Modifier.size(72.dp), height = 72.dp, radius = 36.dp, label = "Longer")
                }
                if (walked > 0) Text("Counts this whole walk: ${fmtDist(walked, unit)} ${unit.dist} so far.", color = pal.dim)
            } else {
                Text(if (stepsLeft > 0) "${nf.format(stepsLeft)} steps to go" else "Already reached today", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("Today's goal is ${nf.format(ui.stepGoal)} steps. Change it in Settings.", color = pal.dim)
            }
            Label("WHEN YOU GET THERE")
            Choices(listOf(true to "Stop the belt", false to "Just tell me"), stop) { stop = it }
            if (ui.running) Text("The belt keeps its speed.", color = pal.dim)
            else {
                Label("START AT (${unit.speed.uppercase()})")
                Choices(ui.presets.mapIndexed { i, v -> i to fmtSpeed(v, unit) }, preset) { preset = it }
            }
            Text("STOP, a speed change or the remote ends the goal.", color = pal.dim, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PadButton("Cancel", onDismiss, Modifier.weight(1f), height = 60.dp)
                PadButton(if (ui.running) "Set goal" else "Start belt", {
                    onStart(Goal(kind, if (kind == GoalKind.STEPS) ui.stepGoal else meters, stop), preset)
                }, Modifier.weight(1f), bg = pal.accent, fg = pal.onAccent, enabled = !reached, height = 60.dp)
            }
        }
    }
}

/** The goal in progress: what's left, what happens there, and End. */
@Composable
private fun GoalCard(g: GoalUi, unit: SpeedUnit, end: () -> Unit) {
    val nf = remember { NumberFormat.getIntegerInstance() }
    val steps = g.goal.kind == GoalKind.STEPS
    ProgressCard(
        title = if (steps) "GOAL · ${nf.format(g.goal.amount)} STEPS TODAY" else "GOAL · ${fmtDist(g.goal.amount, unit)} ${unit.dist.uppercase()}",
        sub = if (g.goal.stop) "Then the belt stops" else "Then your phone tells you",
        progress = g.pos.progress, endLabel = "End the goal and keep walking at this speed", end = end,
    ) {
        Text(if (steps) nf.format(g.pos.left) else fmtDist(g.pos.left, unit), style = Numbers, fontSize = 18.sp)
        Text(if (steps) " steps to go" else " ${unit.dist} to go", color = LocalPal.current.dim, fontSize = 14.sp)
    }
}

/** A plan in progress: this part, its speed and time left, what comes next, and End. */
@Composable
private fun PlanCard(p: PlanUi, unit: SpeedUnit, end: () -> Unit) {
    ProgressCard(
        title = "${p.name.uppercase()} · ${fmtTime(p.totalLeft)} LEFT",
        sub = if (p.next != null && p.nextKmh != null) "Next: ${p.next} ${fmtSpeed(p.nextKmh, unit)} ${unit.speed}" else "Then the belt stops",
        progress = p.progress, endLabel = "End the plan and keep walking at this speed", end = end,
    ) {
        Text("${p.part} ${fmtSpeed(p.kmh, unit)}", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(" ${unit.speed} · ", color = LocalPal.current.dim, fontSize = 14.sp)
        Text(fmtTime(p.partLeft), style = Numbers, fontSize = 18.sp)
    }
}

@Composable
private fun ProgressCard(title: String, sub: String, progress: Float, endLabel: String, end: () -> Unit, main: @Composable () -> Unit) {
    val pal = LocalPal.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(pal.panel)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Label(title)
                Row(verticalAlignment = Alignment.Bottom) { main() }
                Text(sub, color = pal.dim, fontSize = 13.sp)
            }
            StepButton("End", end, height = 48.dp, radius = 14.dp, fontSize = 16.sp, label = endLabel)
        }
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(pal.line)) {
            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(pal.accent))
        }
    }
}
