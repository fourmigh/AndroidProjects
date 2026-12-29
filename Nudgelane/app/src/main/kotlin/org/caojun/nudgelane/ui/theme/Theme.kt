package org.caojun.nudgelane.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Teal = Color(0xFF0E6B6B)
private val TealDark = Color(0xFF0A4F55)
private val TealDeep = Color(0xFF0E3D47)
private val Gold = Color(0xFFB07A24)
private val SoftGold = Color(0xFFFFD98A)
private val Mint = Color(0xFF8FD6C9)

private val LightColors = lightColorScheme(
    primary = Teal,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFBDEBE2),
    onPrimaryContainer = Color(0xFF00201D),
    secondary = Gold,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE2B0),
    onSecondaryContainer = Color(0xFF2A1700),
    background = Color(0xFFF7FAF9),
    onBackground = Color(0xFF15201F),
    surface = Color(0xFFF7FAF9),
    onSurface = Color(0xFF15201F),
    surfaceVariant = Color(0xFFDCE9E6),
    onSurfaceVariant = Color(0xFF3F504D),
    outline = Color(0xFF6F7F7C),
)

private val DarkColors = darkColorScheme(
    primary = Mint,
    onPrimary = Color(0xFF003733),
    primaryContainer = TealDark,
    onPrimaryContainer = Color(0xFFBDEBE2),
    secondary = SoftGold,
    onSecondary = Color(0xFF422C00),
    secondaryContainer = Color(0xFF5F4200),
    onSecondaryContainer = Color(0xFFFFE2B0),
    background = Color(0xFF071C24),
    onBackground = Color(0xFFDDEAE7),
    surface = Color(0xFF0B242D),
    onSurface = Color(0xFFDDEAE7),
    surfaceVariant = Color(0xFF17343D),
    onSurfaceVariant = Color(0xFFB7CBC7),
    outline = Color(0xFF819491),
)

@Composable
fun NudgelaneTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
