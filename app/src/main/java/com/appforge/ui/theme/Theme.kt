package com.appforge.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Design tokens from core/designsystem/design-tokens.json (WCAG AA verified, stage 3).
private val LightColors = lightColorScheme(
    primary = Color(0xFF9A3412), onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF0F766E), onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFFFFFBF5), onBackground = Color(0xFF1C1917),
    surface = Color(0xFFFFFFFF), onSurface = Color(0xFF1C1917),
    onSurfaceVariant = Color(0xFF57534E),
    error = Color(0xFFB91C1C), onError = Color(0xFFFFFFFF),
    outline = Color(0xFFD6D3CD),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFFFDBA74), onPrimary = Color(0xFF431407),
    secondary = Color(0xFF5EEAD4), onSecondary = Color(0xFF042F2E),
    background = Color(0xFF121110), onBackground = Color(0xFFF5F0E8),
    surface = Color(0xFF1C1917), onSurface = Color(0xFFF5F0E8),
    onSurfaceVariant = Color(0xFFD6D3CD),
    error = Color(0xFFFCA5A5), onError = Color(0xFF450A0A),
    outline = Color(0xFF44403C),
)

@Composable
fun AppForgeTheme(themeMode: String = "system", content: @Composable () -> Unit) {
    val dark = when (themeMode) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, content = content)
}

fun parseHexColor(hex: String, fallback: Color = Color(0xFF9A3412)): Color =
    try {
        Color(android.graphics.Color.parseColor(hex))
    } catch (e: Exception) {
        fallback
    }
