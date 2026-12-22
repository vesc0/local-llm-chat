package com.localllm.chat.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class AppExtendedColors(
    val groupedBackground: Color,
    val cardSurface: Color,
    val pillSurface: Color,
    val pillBorder: Color,
    val separator: Color,
    val segmentedTrack: Color,
    val segmentedSelected: Color,
    val success: Color,
    val badgeBlue: Color,
)

private val LightExtendedColors = AppExtendedColors(
    groupedBackground = Color(0xFFF2F2F7),
    cardSurface = Color(0xFFFFFFFF),
    pillSurface = Color(0xFFF2F2F7),
    pillBorder = Color(0x1F000000),
    separator = Color(0xFFE5E5EA),
    segmentedTrack = Color(0xFFE5E5EA),
    segmentedSelected = Color(0xFFFFFFFF),
    success = Color(0xFF34C759),
    badgeBlue = Color(0xFF007AFF),
)

private val DarkExtendedColors = AppExtendedColors(
    groupedBackground = Color(0xFF000000),
    cardSurface = Color(0xFF1C1C1E),
    pillSurface = Color(0xFF1C1C1E),
    pillBorder = Color(0x26FFFFFF),
    separator = Color(0xFF38383A),
    segmentedTrack = Color(0xFF2C2C2E),
    segmentedSelected = Color(0xFF636366),
    success = Color(0xFF30D158),
    badgeBlue = Color(0xFF0A84FF),
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF007AFF),
    onPrimary = Color.White,
    primaryContainer = Color(0x1F007AFF),
    onPrimaryContainer = Color(0xFF007AFF),
    secondary = Color(0xFF5856D6),
    onSecondary = Color.White,
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF000000),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF000000),
    surfaceVariant = Color(0xFFF2F2F7),
    onSurfaceVariant = Color(0xFF6C6C70),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F2F7),
    surfaceContainer = Color(0xFFF2F2F7),
    surfaceContainerHigh = Color(0xFFE5E5EA),
    outline = Color(0xFFC6C6C8),
    outlineVariant = Color(0xFFE5E5EA),
    error = Color(0xFFFF3B30),
    onError = Color.White,
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF0A84FF),
    onPrimary = Color.White,
    primaryContainer = Color(0x2E0A84FF),
    onPrimaryContainer = Color(0xFF0A84FF),
    secondary = Color(0xFF5E5CE6),
    onSecondary = Color.White,
    background = Color(0xFF000000),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF1C1C1E),
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF1C1C1E),
    onSurfaceVariant = Color(0xFF8E8E93),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF1C1C1E),
    surfaceContainer = Color(0xFF1C1C1E),
    surfaceContainerHigh = Color(0xFF2C2C2E),
    outline = Color(0xFF48484A),
    outlineVariant = Color(0xFF38383A),
    error = Color(0xFFFF453A),
    onError = Color.White,
)

val LocalAppColors = staticCompositionLocalOf { LightExtendedColors }

object AppTheme {
    val colors: AppExtendedColors
        @Composable get() = LocalAppColors.current
}

@Composable
fun LocalLLMChatTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors
    CompositionLocalProvider(LocalAppColors provides extendedColors) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
            content = content,
        )
    }
}
