package app.openpad.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Tabular figures so numbers don't jitter as they change. */
val Numbers = TextStyle(fontFeatureSettings = "tnum", fontWeight = FontWeight.ExtraBold)

@Composable
fun rememberTap(): () -> Unit {
    val view = LocalView.current
    return { view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
}

@Composable
fun PadButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    bg: Color = LocalPal.current.panel,
    fg: Color = LocalPal.current.text,
    enabled: Boolean = true,
    height: Dp = 52.dp,
    fontSize: TextUnit = 16.sp,
    weight: FontWeight = FontWeight.SemiBold,
    radius: Dp = 16.dp,
    label: String? = null,
) {
    val tap = rememberTap()
    Surface(
        onClick = { tap(); onClick() },
        enabled = enabled,
        shape = RoundedCornerShape(radius),
        color = bg,
        contentColor = fg,
        modifier = modifier
            .defaultMinSize(minHeight = height)
            .alpha(if (enabled) 1f else 0.4f)
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(text, fontSize = fontSize, fontWeight = weight, letterSpacing = if (fontSize > 20.sp) 1.5.sp else 0.sp)
        }
    }
}

@Composable
fun IconText(glyph: String, label: String, onClick: () -> Unit) {
    val tap = rememberTap()
    Surface(onClick = { tap(); onClick() }, color = Color.Transparent, contentColor = LocalPal.current.text,
        shape = RoundedCornerShape(12.dp), modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
        Box(contentAlignment = Alignment.Center) { Text(glyph, fontSize = 22.sp) }
    }
}

/** What's done of something, as a thin bar. */
@Composable
fun ProgressBar(fraction: Float, height: Dp) {
    val pal = LocalPal.current
    val shape = RoundedCornerShape(height / 2)
    Box(Modifier.fillMaxWidth().height(height).clip(shape).background(pal.line)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(shape).background(pal.accent))
    }
}

/** A row of equal-width choice buttons (units, theme). */
@Composable
fun <T> Choices(options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    val pal = LocalPal.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((v, label) in options) {
            val sel = v == selected
            PadButton(label, { onPick(v) }, Modifier.weight(1f), bg = if (sel) pal.accent else pal.panel, fg = if (sel) pal.onAccent else pal.text)
        }
    }
}

/**
 * + / − speed steps: light accent tint with a 2 dp accent edge (design repo, option C).
 * Lights up solid accent while pressed. Disabled keeps a faint outline instead of
 * fading away, so the buttons stay findable.
 */
@Composable
fun StepButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 56.dp,
    radius: Dp = 18.dp,
    label: String? = null,
    fontSize: TextUnit = 28.sp,
) {
    val pal = LocalPal.current
    val tap = rememberTap()
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val edge = if (enabled) pal.accent else pal.text.copy(alpha = 0.25f)
    Surface(
        onClick = { tap(); onClick() },
        enabled = enabled,
        shape = RoundedCornerShape(radius),
        color = when { !enabled -> Color.Transparent; pressed -> pal.accent; else -> pal.accent.copy(alpha = 0.14f) },
        contentColor = when { !enabled -> pal.text.copy(alpha = 0.35f); pressed -> pal.onAccent; else -> pal.accent },
        interactionSource = source,
        border = BorderStroke(2.dp, edge),
        modifier = modifier
            .defaultMinSize(minHeight = height)
            .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(text, fontSize = fontSize, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 16.dp))
        }
    }
}
