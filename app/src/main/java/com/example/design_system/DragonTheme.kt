package com.example.design_system

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

enum class ThemePreference(val label: String) {
    DARK("Dark (Default)"),
    LIGHT("Light"),
    SYSTEM("System")
}

data class DragonExtendedColors(
    val elevatedSurface: Color,
    val border: Color,
    val verified: Color,
    val experimental: Color,
    val error: Color,
    val isDark: Boolean
)

val LocalDragonColors = staticCompositionLocalOf {
    DragonExtendedColors(
        elevatedSurface = DragonColors.DarkElevatedSurface,
        border = DragonColors.DarkBorder,
        verified = DragonColors.Verified,
        experimental = DragonColors.Experimental,
        error = DragonColors.Error,
        isDark = true
    )
}

private val DragonDarkColorScheme = darkColorScheme(
    primary = DragonColors.Primary,
    onPrimary = DragonColors.PrimaryOnDark,
    primaryContainer = Color(0xFF0E2A42),
    onPrimaryContainer = DragonColors.Primary,
    secondary = DragonColors.Secondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF172554),
    onSecondaryContainer = Color(0xFF93C5FD),
    tertiary = DragonColors.Verified,
    onTertiary = Color(0xFF022C22),
    background = DragonColors.DarkBackground,
    onBackground = DragonColors.DarkTextPrimary,
    surface = DragonColors.DarkSurface,
    onSurface = DragonColors.DarkTextPrimary,
    surfaceVariant = DragonColors.DarkElevatedSurface,
    onSurfaceVariant = DragonColors.DarkTextSecondary,
    outline = DragonColors.DarkBorder,
    outlineVariant = DragonColors.DarkBorder,
    error = DragonColors.Error,
    onError = Color.White
)

private val DragonLightColorScheme = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = DragonColors.Secondary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDBEAFE),
    onSecondaryContainer = Color(0xFF1E3A8A),
    tertiary = Color(0xFF059669),
    onTertiary = Color.White,
    background = DragonColors.LightBackground,
    onBackground = DragonColors.LightTextPrimary,
    surface = DragonColors.LightSurface,
    onSurface = DragonColors.LightTextPrimary,
    surfaceVariant = DragonColors.LightElevatedSurface,
    onSurfaceVariant = DragonColors.LightTextSecondary,
    outline = DragonColors.LightBorder,
    outlineVariant = DragonColors.LightBorder,
    error = DragonColors.Error,
    onError = Color.White
)

private val DragonShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

@Composable
fun DragonDroidTheme(
    themePreference: ThemePreference = ThemePreference.DARK,
    content: @Composable () -> Unit
) {
    val useDark = when (themePreference) {
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
        ThemePreference.SYSTEM -> isSystemInDarkTheme()
    }

    val colorScheme = if (useDark) DragonDarkColorScheme else DragonLightColorScheme
    val extended = if (useDark) {
        DragonExtendedColors(
            elevatedSurface = DragonColors.DarkElevatedSurface,
            border = DragonColors.DarkBorder,
            verified = DragonColors.Verified,
            experimental = DragonColors.Experimental,
            error = DragonColors.Error,
            isDark = true
        )
    } else {
        DragonExtendedColors(
            elevatedSurface = DragonColors.LightElevatedSurface,
            border = DragonColors.LightBorder,
            verified = Color(0xFF059669),
            experimental = Color(0xFFD97706),
            error = DragonColors.Error,
            isDark = false
        )
    }

    CompositionLocalProvider(LocalDragonColors provides extended) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = DragonTypography,
            shapes = DragonShapes,
            content = content
        )
    }
}
