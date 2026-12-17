package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val SphereCamDarkColorScheme = darkColorScheme(
    primary = SphereTeal,
    onPrimary = TextOnAccent,
    primaryContainer = ObservatorySlateElevated,
    onPrimaryContainer = SphereTeal,
    secondary = SphereCyan,
    onSecondary = TextOnAccent,
    secondaryContainer = ObservatorySlate,
    onSecondaryContainer = TextPrimary,
    tertiary = SphereAmber,
    background = ObservatoryNavy,
    onBackground = TextPrimary,
    surface = ObservatorySlate,
    onSurface = TextPrimary,
    surfaceVariant = ObservatorySlateElevated,
    onSurfaceVariant = TextSecondary,
    outline = ObservatoryBorder,
    error = SphereError,
)

@Composable
fun SphereCamTheme(
    content: @Composable () -> Unit,
) {
    // Camera viewfinder apps use a dark optical observatory scheme to keep glare off the preview
    MaterialTheme(
        colorScheme = SphereCamDarkColorScheme,
        typography = SphereCamTypography,
        content = content,
    )
}
