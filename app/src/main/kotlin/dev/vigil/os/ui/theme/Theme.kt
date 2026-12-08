package dev.vigil.os.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkScheme = darkColorScheme(
    primary = VigilAccent,
    onPrimary = VigilDarkBackground,
    primaryContainer = VigilAccentDeep,
    onPrimaryContainer = VigilDarkTextPrimary,
    secondary = Color(0xFF7FD1B9),
    onSecondary = VigilDarkBackground,
    background = VigilDarkBackground,
    onBackground = VigilDarkTextPrimary,
    surface = VigilDarkSurface,
    onSurface = VigilDarkTextPrimary,
    surfaceVariant = VigilDarkSurfaceVariant,
    onSurfaceVariant = VigilDarkTextSecondary,
    outline = VigilDarkBorder,
    error = RiskCritical,
)

private val LightScheme = lightColorScheme(
    primary = VigilAccentDeep,
    onPrimary = Color.White,
    primaryContainer = VigilAccent,
    onPrimaryContainer = VigilDarkBackground,
    secondary = Color(0xFF2E8B6E),
    onSecondary = Color.White,
    background = VigilLightBackground,
    onBackground = VigilLightTextPrimary,
    surface = VigilLightSurface,
    onSurface = VigilLightTextPrimary,
    surfaceVariant = VigilLightSurfaceVariant,
    onSurfaceVariant = VigilLightTextSecondary,
    outline = VigilLightBorder,
    error = RiskCritical,
)

/** Returns the semantic risk color for a band name, valid in both themes. */
fun riskColor(bandLabel: String): Color = when (bandLabel) {
    "Secure" -> RiskSecure
    "Low" -> RiskLow
    "Elevated" -> RiskElevated
    "High" -> RiskHigh
    "Critical" -> RiskCritical
    else -> RiskSecure
}

@Composable
fun VigilTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = VigilTypography,
        content = content,
    )
}
