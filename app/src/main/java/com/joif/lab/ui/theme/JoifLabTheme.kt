package com.joif.lab.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object LabColors {
    val Background = Color(0xFF060E24)
    val Surface = Color(0xFF0D1B3E)
    val SurfaceElevated = Color(0xFF142754)
    val Accent = Color(0xFF05A4CE)
    val AccentGlow = Color(0xFF4BD4E4)
    val Success = Color(0xFF10E3A2)
    val Warning = Color(0xFFF59E0B)
    val Danger = Color(0xFFEF4444)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF9FB4D4)
    val Border = Color(0xFF1F386E)
}

private val LabDarkColorScheme = darkColorScheme(
    primary = LabColors.Accent,
    onPrimary = LabColors.Background,
    primaryContainer = LabColors.SurfaceElevated,
    onPrimaryContainer = LabColors.AccentGlow,
    secondary = LabColors.Success,
    onSecondary = LabColors.Background,
    tertiary = LabColors.Warning,
    background = LabColors.Background,
    onBackground = LabColors.TextPrimary,
    surface = LabColors.Surface,
    onSurface = LabColors.TextPrimary,
    surfaceVariant = LabColors.SurfaceElevated,
    onSurfaceVariant = LabColors.TextSecondary,
    outline = LabColors.Border,
    error = LabColors.Danger,
    onError = LabColors.TextPrimary
)

private val LabTypography = Typography(
    titleLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp
    ),
    bodyMedium = TextStyle(
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp
    )
)

@Composable
fun JoifLabTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LabDarkColorScheme,
        typography = LabTypography,
        content = content
    )
}
