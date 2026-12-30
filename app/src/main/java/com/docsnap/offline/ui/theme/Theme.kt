package com.docsnap.offline.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF0F6B5C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFA7F0DF),
    onPrimaryContainer = Color(0xFF00201A),
    secondary = Color(0xFF3E5F5A),
    background = Color(0xFFF6F8F7),
    surface = Color.White,
    onSurface = Color(0xFF191C1B)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF7FD5C2),
    onPrimary = Color(0xFF00372F),
    primaryContainer = Color(0xFF005044),
    onPrimaryContainer = Color(0xFFA7F0DF),
    secondary = Color(0xFFA9CBC4),
    background = Color(0xFF111413),
    surface = Color(0xFF191C1B),
    onSurface = Color(0xFFE0E3E1)
)

@Composable
fun DocSnapTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
