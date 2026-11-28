package com.muz.snap30.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.muz.snap30.data.AppThemeMode

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF2DD4BF),
    onPrimary = Color(0xFF042F2E),
    primaryContainer = Color(0xFF115E59),
    onPrimaryContainer = Color(0xFFCCFBF1),
    secondary = Color(0xFF34D399),
    onSecondary = Color(0xFF022C22),
    secondaryContainer = Color(0xFF065F46),
    onSecondaryContainer = Color(0xFFD1FAE5),
    tertiary = Color(0xFFFBBF24),
    onTertiary = Color(0xFF451A03),
    background = Color(0xFF0B1414),
    onBackground = Color(0xFFE6F4F1),
    surface = Color(0xFF101C1C),
    onSurface = Color(0xFFE6F4F1),
    surfaceVariant = Color(0xFF1A2B2B),
    onSurfaceVariant = Color(0xFF9FB7B5),
    outline = Color(0xFF2F4747),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = Color(0xFF7F1D1D),
    onErrorContainer = Color(0xFFFEE2E2)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF0F766E),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCCFBF1),
    onPrimaryContainer = Color(0xFF042F2E),
    secondary = Color(0xFF059669),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = Color(0xFF022C22),
    tertiary = Color(0xFFD97706),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFF4FAF9),
    onBackground = Color(0xFF0F1F1E),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F1F1E),
    surfaceVariant = Color(0xFFE6F2F0),
    onSurfaceVariant = Color(0xFF445E5C),
    outline = Color(0xFFBFD3D0),
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

object SnapColors {
    val GreenOk = Color(0xFF10B981)
    val BlueChoice = Color(0xFF0284C7)
    val YellowNotice = Color(0xFFD97706)
    val RedWarning = Color(0xFFDC2626)
}

@Composable
fun Snap30Theme(
    themeMode: AppThemeMode = AppThemeMode.SISTEM,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        AppThemeMode.SISTEM -> isSystemInDarkTheme()
        AppThemeMode.GELAP -> true
        AppThemeMode.CERAH -> false
    }

    MaterialTheme(
        colorScheme = if (useDark) DarkColorScheme else LightColorScheme,
        typography = Typography(),
        content = content
    )
}
