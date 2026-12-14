package com.torrclient.rs.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme as TvMaterialTheme
import androidx.tv.material3.darkColorScheme as tvDarkColorScheme

private val CinemaM3ColorScheme = darkColorScheme(
    primary = CinemaColors.AccentPure,
    onPrimary = CinemaColors.BgCanvas,
    secondary = CinemaColors.AccentBrand,
    onSecondary = CinemaColors.TextPrimary,
    background = CinemaColors.BgCanvas,
    onBackground = CinemaColors.TextPrimary,
    surface = CinemaColors.BgSurface,
    onSurface = CinemaColors.TextPrimary,
    surfaceVariant = CinemaColors.BgSurfaceRaised,
    onSurfaceVariant = CinemaColors.TextSecondary,
    outline = CinemaColors.BorderSubtle,
    error = CinemaColors.StatusError,
    onError = CinemaColors.TextPrimary,
)

private val CinemaTvColorScheme = tvDarkColorScheme(
    primary = CinemaColors.AccentPure,
    onPrimary = CinemaColors.BgCanvas,
    secondary = CinemaColors.AccentBrand,
    onSecondary = CinemaColors.TextPrimary,
    background = CinemaColors.BgCanvas,
    onBackground = CinemaColors.TextPrimary,
    surface = CinemaColors.BgSurface,
    onSurface = CinemaColors.TextPrimary,
    surfaceVariant = CinemaColors.BgSurfaceRaised,
    onSurfaceVariant = CinemaColors.TextSecondary,
    border = CinemaColors.BorderSubtle,
    error = CinemaColors.StatusError,
    onError = CinemaColors.TextPrimary,
)

private val CinemaTypography = Typography(
    headlineLarge = TextStyle(
        fontSize = 28.sp,
        fontWeight = FontWeight.SemiBold,
        color = CinemaColors.TextPrimary,
    ),
    headlineMedium = TextStyle(
        fontSize = 22.sp,
        fontWeight = FontWeight.SemiBold,
        color = CinemaColors.TextPrimary,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        fontWeight = FontWeight.Medium,
        color = CinemaColors.TextPrimary,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        fontWeight = FontWeight.Normal,
        color = CinemaColors.TextSecondary,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = CinemaColors.TextSecondary,
    ),
)

/**
 * Tabular-numeral helper preventing horizontal jitter on dynamic speed/peer/buffer text.
 */
fun TextStyle.tnum(): TextStyle = copy(fontFeatureSettings = "tnum")

@Composable
fun CinemaTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = CinemaM3ColorScheme,
        typography = CinemaTypography,
    ) {
        TvMaterialTheme(
            colorScheme = CinemaTvColorScheme,
            content = content,
        )
    }
}
