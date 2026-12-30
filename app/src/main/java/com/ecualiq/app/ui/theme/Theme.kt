package com.ecualiq.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val EcualiQDarkColorScheme = darkColorScheme(
    primary = EcualiQAccent,
    onPrimary = EcualiQBackground,
    secondary = EcualiQViolet,
    onSecondary = EcualiQForeground,
    tertiary = EcualiQViolet,
    onTertiary = EcualiQForeground,
    error = EcualiQDestructive,
    onError = EcualiQForeground,
    background = EcualiQBackground,
    onBackground = EcualiQForeground,
    surface = EcualiQCard,
    onSurface = EcualiQForeground,
    surfaceVariant = EcualiQMuted,
    onSurfaceVariant = EcualiQMutedForeground,
    outline = EcualiQBorder,
    outlineVariant = EcualiQBorder,
)

@Composable
fun EcualiQTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = EcualiQDarkColorScheme,
        typography = EcualiQTypography,
        content = content,
    )
}
