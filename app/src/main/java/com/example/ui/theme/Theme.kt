package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val AutoDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = Color(0xFF002026),
    primaryContainer = Color(0xFF0D334D),
    onPrimaryContainer = Color(0xFFB3F4FF),
    secondary = FordCobaltLight,
    onSecondary = Color(0xFF071B3D),
    secondaryContainer = Color(0xFF172C4B),
    onSecondaryContainer = Color(0xFFD8E6FF),
    tertiary = TelemetryAmber,
    onTertiary = Color(0xFF281800),
    error = TelemetryRed,
    onError = Color.White,
    background = AutoBgDark,
    onBackground = TextPrimaryDark,
    surface = AutoSurfaceDark,
    onSurface = TextPrimaryDark,
    surfaceVariant = AutoSurfaceVariantDark,
    onSurfaceVariant = TextSecondaryDark,
    outline = AutoOutlineDark
)

private val AutoLightColorScheme = lightColorScheme(
    primary = FordCobalt,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF0F295C),
    secondary = ElectricCyanDark,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F7FA),
    onSecondaryContainer = Color(0xFF00363D),
    tertiary = TelemetryAmber,
    onTertiary = Color.White,
    error = TelemetryRed,
    onError = Color.White,
    background = AutoBgLight,
    onBackground = TextPrimaryLight,
    surface = AutoSurfaceLight,
    onSurface = TextPrimaryLight,
    surfaceVariant = AutoSurfaceVariantLight,
    onSurfaceVariant = TextSecondaryLight,
    outline = AutoOutlineLight
)

private val AutoShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp)
)

@Composable
fun FordMazdaFlasherTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) AutoDarkColorScheme else AutoLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = AutoShapes,
        content = content
    )
}
