package com.techierocky.offlinetalk.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.techierocky.offlinetalk.data.model.ThemeMode

object RadioColors {
    val NavyDeep = Color(0xFF0B1020)
    val CharcoalCard = Color(0xFF131C31)
    val CharcoalElevated = Color(0xFF1B2742)
    val BorderSlate = Color(0xFF283552)

    val CyanAccent = Color(0xFF06B6D4)
    val CyanGlow = Color(0xFF22D3EE)
    val BlueAccent = Color(0xFF3B82F6)
    val BlueSoft = Color(0xFF60A5FA)

    val EmeraldLive = Color(0xFF10B981)
    val AmberWait = Color(0xFFF59E0B)
    val CrimsonTransmit = Color(0xFFEF4444)

    val TextPrimaryDark = Color(0xFFF1F5F9)
    val TextSecondaryDark = Color(0xFF94A3B8)

    val LightBg = Color(0xFFF4F7FB)
    val LightCard = Color(0xFFFFFFFF)
    val LightElevated = Color(0xFFE8EEF8)
    val LightBorder = Color(0xFFCBD5E1)
    val TextPrimaryLight = Color(0xFF0F172A)
    val TextSecondaryLight = Color(0xFF475569)
}

private val DarkColorScheme = darkColorScheme(
    primary = RadioColors.CyanAccent,
    onPrimary = Color(0xFF04131A),
    primaryContainer = Color(0xFF0E3A4D),
    onPrimaryContainer = RadioColors.CyanGlow,
    secondary = RadioColors.BlueAccent,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF172C54),
    onSecondaryContainer = RadioColors.BlueSoft,
    tertiary = RadioColors.EmeraldLive,
    background = RadioColors.NavyDeep,
    onBackground = RadioColors.TextPrimaryDark,
    surface = RadioColors.CharcoalCard,
    onSurface = RadioColors.TextPrimaryDark,
    surfaceVariant = RadioColors.CharcoalElevated,
    onSurfaceVariant = RadioColors.TextSecondaryDark,
    outline = RadioColors.BorderSlate,
    error = RadioColors.CrimsonTransmit,
    onError = Color.White
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF0C4A6E),
    secondary = Color(0xFF2563EB),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDBEAFE),
    onSecondaryContainer = Color(0xFF1E3A8A),
    tertiary = Color(0xFF059669),
    background = RadioColors.LightBg,
    onBackground = RadioColors.TextPrimaryLight,
    surface = RadioColors.LightCard,
    onSurface = RadioColors.TextPrimaryLight,
    surfaceVariant = RadioColors.LightElevated,
    onSurfaceVariant = RadioColors.TextSecondaryLight,
    outline = RadioColors.LightBorder,
    error = Color(0xFFDC2626),
    onError = Color.White
)

private val AppTypography = Typography(
    displaySmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        letterSpacing = (-0.3).sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        letterSpacing = 0.2.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 0.5.sp
    )
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun OfflineTalkTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (useDark) DarkColorScheme else LightColorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
