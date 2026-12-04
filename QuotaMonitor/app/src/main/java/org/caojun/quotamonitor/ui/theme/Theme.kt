package org.caojun.quotamonitor.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 界面调色板：浅色 / 深色两套，随系统主题切换。
 * 所有界面颜色从这里取，避免深色模式下出现“深底深字”。
 */
@Immutable
data class QuotaPalette(
    val background: Color,
    val surface: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val ok: Color,
    val warn: Color,
    val error: Color,
)

val LightQuotaPalette = QuotaPalette(
    background = Color(0xFFF5F6F8),
    surface = Color(0xFFFFFFFF),
    border = Color(0xFFE3E6EB),
    textPrimary = Color(0xFF1F2933),
    textSecondary = Color(0xFF6B7280),
    accent = Color(0xFF2F6BE6),
    ok = Color(0xFF1E9E64),
    warn = Color(0xFFD9822B),
    error = Color(0xFFC64545),
)

val DarkQuotaPalette = QuotaPalette(
    background = Color(0xFF12161C),
    surface = Color(0xFF1A1F27),
    border = Color(0xFF303844),
    textPrimary = Color(0xFFE5E7EB),
    textSecondary = Color(0xFF9CA3AF),
    accent = Color(0xFF7AA2FF),
    ok = Color(0xFF3ECF8E),
    warn = Color(0xFFF2B24C),
    error = Color(0xFFFF8A80),
)

val LocalQuotaPalette = staticCompositionLocalOf { LightQuotaPalette }

/** 取当前调色板：`QuotaColors.current.textPrimary`。 */
object QuotaColors {
    val current: QuotaPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalQuotaPalette.current
}

/** 进度条配色：按使用率分档（随主题自适应）。 */
@Composable
fun progressColor(fraction: Float?): Color {
    val palette = QuotaColors.current
    return when {
        fraction == null -> palette.accent
        fraction >= 0.9f -> palette.error
        fraction >= 0.7f -> palette.warn
        else -> palette.ok
    }
}

private val lightScheme = lightColorScheme(
    primary = LightQuotaPalette.accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE1EAFD),
    onPrimaryContainer = LightQuotaPalette.textPrimary,
    secondary = LightQuotaPalette.textPrimary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE8EAF0),
    onSecondaryContainer = LightQuotaPalette.textPrimary,
    background = LightQuotaPalette.background,
    onBackground = LightQuotaPalette.textPrimary,
    surface = LightQuotaPalette.surface,
    onSurface = LightQuotaPalette.textPrimary,
    surfaceVariant = Color(0xFFEEF0F4),
    onSurfaceVariant = LightQuotaPalette.textSecondary,
    outline = LightQuotaPalette.border,
    error = LightQuotaPalette.error,
)

private val darkScheme = darkColorScheme(
    primary = DarkQuotaPalette.accent,
    onPrimary = Color(0xFF0B1B3A),
    primaryContainer = Color(0xFF1E3A6E),
    onPrimaryContainer = Color(0xFFDCE7FF),
    secondary = Color(0xFFCBD5E1),
    onSecondary = Color(0xFF12161C),
    secondaryContainer = Color(0xFF2A3140),
    onSecondaryContainer = Color(0xFFE5E7EB),
    background = DarkQuotaPalette.background,
    onBackground = DarkQuotaPalette.textPrimary,
    surface = DarkQuotaPalette.surface,
    onSurface = DarkQuotaPalette.textPrimary,
    surfaceVariant = Color(0xFF242B35),
    onSurfaceVariant = DarkQuotaPalette.textSecondary,
    outline = DarkQuotaPalette.border,
    error = DarkQuotaPalette.error,
)

/** 字体只定义字号/字重，不写死颜色，让文字自动继承 LocalContentColor（按钮等在深色下自适应）。 */
private val typography = Typography(
    titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun QuotaTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val palette = if (dark) DarkQuotaPalette else LightQuotaPalette
    CompositionLocalProvider(LocalQuotaPalette provides palette) {
        MaterialTheme(
            colorScheme = if (dark) darkScheme else lightScheme,
            typography = typography,
            content = content,
        )
    }
}
