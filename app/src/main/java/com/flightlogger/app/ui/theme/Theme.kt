package com.flightlogger.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

val NavyDeep = Color(0xFF0B1F3A)
val SkyPrimary = Color(0xFF0284C7)
val SkyBright = Color(0xFF38BDF8)
val AmberPending = Color(0xFFD97706)
val AmberContainer = Color(0xFFFEF3C7)
val EmeraldVerified = Color(0xFF059669)
val EmeraldContainer = Color(0xFFD1FAE5)
val SlateSurface = Color(0xFFF4F7FB)

@Immutable
data class FlightExtendedColors(
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color
)

private val LightExtendedColors = FlightExtendedColors(
    success = Color(0xFF059669),
    successContainer = Color(0xFFD1FAE5),
    onSuccessContainer = Color(0xFF065F46),
    warning = Color(0xFFD97706),
    warningContainer = Color(0xFFFEF3C7),
    onWarningContainer = Color(0xFF92400E)
)

private val DarkExtendedColors = FlightExtendedColors(
    success = Color(0xFF34D399),
    successContainer = Color(0xFF0B3B2E),
    onSuccessContainer = Color(0xFF6EE7B7),
    warning = Color(0xFFFBBF24),
    warningContainer = Color(0xFF3F2B0B),
    onWarningContainer = Color(0xFFFDE68A)
)

val LocalFlightColors = staticCompositionLocalOf { LightExtendedColors }
val LocalIsDarkTheme = staticCompositionLocalOf { false }

private val LightColors = lightColorScheme(
    primary = NavyDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E6FA),
    onPrimaryContainer = NavyDeep,
    secondary = SkyPrimary,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0C4A6E),
    tertiary = AmberPending,
    background = SlateSurface,
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE8EFF7),
    onSurfaceVariant = Color(0xFF475569),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF8FAFD),
    surfaceContainer = Color(0xFFF1F5FA),
    surfaceContainerHigh = Color(0xFFEAEFF6),
    surfaceContainerHighest = Color(0xFFE2E8F0),
    outline = Color(0xFFCBD5E1)
)

private val DarkColors = darkColorScheme(
    primary = SkyBright,
    onPrimary = NavyDeep,
    primaryContainer = Color(0xFF16355E),
    onPrimaryContainer = Color(0xFFE0F2FE),
    secondary = Color(0xFF7DD3FC),
    onSecondary = NavyDeep,
    secondaryContainer = Color(0xFF0C4A6E),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = Color(0xFFFBBF24),
    background = Color(0xFF09121E),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF111C2D),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1B2B42),
    onSurfaceVariant = Color(0xFF94A3B8),
    surfaceContainerLowest = Color(0xFF060D16),
    surfaceContainerLow = Color(0xFF0E1826),
    surfaceContainer = Color(0xFF111C2D),
    surfaceContainerHigh = Color(0xFF162438),
    surfaceContainerHighest = Color(0xFF1D2E47),
    outline = Color(0xFF334155)
)

@Composable
fun FlightLoggerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val extendedColors = if (darkTheme) DarkExtendedColors else LightExtendedColors
    CompositionLocalProvider(
        LocalFlightColors provides extendedColors,
        LocalIsDarkTheme provides darkTheme
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            content = content
        )
    }
}
