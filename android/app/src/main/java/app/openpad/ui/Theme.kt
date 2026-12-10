// Two palettes, matching the web app and the chosen mockups:
// OLED (dark mode) and Navy & amber (non-dark mode). Auto follows the system.
package app.openpad.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import app.openpad.data.ThemeChoice

data class Pal(
    val bg: Color, val panel: Color, val panel2: Color, val line: Color,
    val text: Color, val dim: Color, val accent: Color, val onAccent: Color,
    val stop: Color, val warn: Color, val ok: Color = Color(0xFF30D158),
)

val Oled = Pal(
    bg = Color(0xFF000000), panel = Color(0xFF111214), panel2 = Color(0xFF1C1D21), line = Color(0xFF26272C),
    text = Color(0xFFF2F3F5), dim = Color(0xFF9A9EA6), accent = Color(0xFF30D158), onAccent = Color(0xFF00210D),
    stop = Color(0xFFFF453A), warn = Color(0xFFFFB547),
)

val Navy = Pal(
    bg = Color(0xFF0F1117), panel = Color(0xFF181B24), panel2 = Color(0xFF222633), line = Color(0xFF2C3140),
    text = Color(0xFFF3F4F8), dim = Color(0xFF9AA0B4), accent = Color(0xFFFFB547), onAccent = Color(0xFF3D2A00),
    stop = Color(0xFFFF4F5E), warn = Color(0xFFFFB547),
)

val LocalPal = staticCompositionLocalOf { Oled }

@Composable
fun palFor(choice: ThemeChoice): Pal = palOf(choice, isSystemInDarkTheme())

fun palOf(choice: ThemeChoice, systemDark: Boolean): Pal = when (choice) {
    ThemeChoice.OLED -> Oled
    ThemeChoice.NAVY -> Navy
    ThemeChoice.AUTO -> if (systemDark) Oled else Navy
}

@Composable
fun OpenPadTheme(pal: Pal, content: @Composable () -> Unit) {
    // Remembered: a new ColorScheme on every recomposition (each BLE packet, tick or
    // rail drag) would make everything that reads MaterialTheme recompose too.
    val scheme = remember(pal) {
        darkColorScheme(
            primary = pal.accent, onPrimary = pal.onAccent,
            background = pal.bg, onBackground = pal.text,
            surface = pal.panel2, onSurface = pal.text, onSurfaceVariant = pal.dim,
            surfaceContainerLow = pal.panel2, surfaceContainerHigh = pal.panel2,
            error = pal.stop,
        )
    }
    MaterialTheme(colorScheme = scheme) {
        // Default text color for anything not inside a Surface (otherwise black on black).
        CompositionLocalProvider(LocalPal provides pal, LocalContentColor provides pal.text, content = content)
    }
}
