package org.caojun.webfilm.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.caojun.player.PlayerPreferences
import org.caojun.widgets.theme.WidgetTheme

private val DarkBackground = Color(0xFF0E0E12)
private val DarkSurface = Color(0xFF16161C)

/** 宿主配色；primary 由设置里的播放器强调色驱动，播放器和 App 共用。 */
private fun webFilmColors(accent: Color) = darkColorScheme(
    primary = accent,
    onPrimary = if (accent.luminance() > 0.55f) Color(0xFF241009) else Color.White,
    primaryContainer = accent.copy(alpha = 0.28f).compositeOver(DarkSurface),
    onPrimaryContainer = accent,
    secondary = Color(0xFFB9BCC8),
    onSecondary = Color(0xFF1B1B20),
    background = DarkBackground,
    onBackground = Color(0xFFE8E8EE),
    surface = DarkSurface,
    onSurface = Color(0xFFE8E8EE),
    surfaceVariant = Color(0xFF23232B),
    onSurfaceVariant = Color(0xFFA9ADB8),
    outline = Color(0xFF3A3A44),
    error = Color(0xFFFF6B6B),
)

@Composable
fun WebFilmTheme(
    accent: Color = Color(PlayerPreferences.DEFAULT_ACCENT),
    content: @Composable () -> Unit,
) {
    MaterialTheme(colorScheme = webFilmColors(accent)) {
        WidgetTheme {
            content()
        }
    }
}
