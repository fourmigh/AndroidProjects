package org.caojun.quicksettings.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import org.caojun.widgets.theme.WidgetTheme

private val Colors = darkColorScheme(
    primary = Color(0xFFFF7A45),
    onPrimary = Color(0xFF241009),
    primaryContainer = Color(0xFF3A2118),
    onPrimaryContainer = Color(0xFFFFD9C7),
    secondary = Color(0xFF8FB3FF),
    onSecondary = Color(0xFF0B1E3D),
    background = Color(0xFF121218),
    onBackground = Color(0xFFE6E7EB),
    surface = Color(0xFF1B1B22),
    onSurface = Color(0xFFE6E7EB),
    surfaceVariant = Color(0xFF23232B),
    onSurfaceVariant = Color(0xFFA9ADB8),
    outline = Color(0xFF3A3A44),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF2B0B0B),
)

@Composable
fun QuickSettingsTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors) {
        WidgetTheme(content = content)
    }
}
