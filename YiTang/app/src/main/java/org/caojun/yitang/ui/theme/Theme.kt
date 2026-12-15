package org.caojun.yitang.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import org.caojun.widgets.theme.WidgetTheme

private val LightColors = lightColorScheme(
    primary = Color(0xFF1F6FEB),
    onPrimary = Color.White,
    secondary = Color(0xFF2DA44E),
    background = Color(0xFFF5F6F8),
    surface = Color.White,
    onBackground = Color(0xFF1B1F23),
    onSurface = Color(0xFF1B1F23),
    surfaceVariant = Color(0xFFE8EBEF),
    onSurfaceVariant = Color(0xFF5A6570),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF58A6FF),
    onPrimary = Color(0xFF0B1220),
    secondary = Color(0xFF3FB950),
    background = Color(0xFF14161A),
    surface = Color(0xFF1C2025),
    onBackground = Color(0xFFE6EDF3),
    onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF2A2F36),
    onSurfaceVariant = Color(0xFFA9B2BD),
)

/** 分段配色：步行灰、骑行橙、公交红、地铁蓝（与方案详情页保持一致） */
object LegColors {
    val Walk = Color(0xFF8C959F)
    val Ride = Color(0xFFE8710A)
    val Bus = Color(0xFFD1242F)
    val Subway = Color(0xFF1F6FEB)
    val Transfer = Color(0xFF8250DF)
}

@Composable
fun MixedTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
    ) {
        WidgetTheme { content() }
    }
}
