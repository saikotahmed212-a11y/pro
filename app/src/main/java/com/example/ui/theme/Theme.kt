package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

enum class AppThemeMode(val label: String) {
    AUTO("Auto"),
    DARK("Dark"),
    LIGHT("Light"),
}

private val AutoPilotDarkScheme = darkColorScheme(
    primary = ElectricBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF172B4D),
    onPrimaryContainer = CyanAccent,
    secondary = CyanAccent,
    onSecondary = NavyCanvas,
    secondaryContainer = CardElevated,
    onSecondaryContainer = TextPrimaryDark,
    tertiary = Emerald,
    onTertiary = Color.White,
    background = NavyCanvas,
    onBackground = TextPrimaryDark,
    surface = NavySurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = CardDark,
    onSurfaceVariant = TextSecondaryDark,
    outline = CardStroke,
    error = Crimson,
    onError = Color.White,
)

private val AutoPilotLightScheme = lightColorScheme(
    primary = ElectricBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEAFE),
    onPrimaryContainer = Color(0xFF0B3B8C),
    secondary = DeepTeal,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE2E8F0),
    onSecondaryContainer = TextPrimaryLight,
    tertiary = Emerald,
    onTertiary = Color.White,
    background = LightCanvas,
    onBackground = TextPrimaryLight,
    surface = LightSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = Color(0xFFECF1F7),
    onSurfaceVariant = TextSecondaryLight,
    outline = LightStroke,
    error = Crimson,
    onError = Color.White,
)

@Composable
fun AutoPilotTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        AppThemeMode.AUTO -> isSystemInDarkTheme()
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
    }
    MaterialTheme(
        colorScheme = if (isDark) AutoPilotDarkScheme else AutoPilotLightScheme,
        typography = Typography,
        content = content,
    )
}
