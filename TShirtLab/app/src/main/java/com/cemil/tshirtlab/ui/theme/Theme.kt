package com.cemil.tshirtlab.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Purple = Color(0xFF7C5CFF)
private val PurpleDim = Color(0xFF5B3FD6)
private val Teal = Color(0xFF3DDC97)
private val Ink = Color(0xFF111318)
private val InkSurface = Color(0xFF1A1D24)
private val InkSurfaceHigh = Color(0xFF242833)

private val DarkColors = darkColorScheme(
    primary = Purple,
    onPrimary = Color.White,
    primaryContainer = PurpleDim,
    onPrimaryContainer = Color.White,
    secondary = Teal,
    onSecondary = Ink,
    background = Ink,
    onBackground = Color(0xFFE8E9ED),
    surface = InkSurface,
    onSurface = Color(0xFFE8E9ED),
    surfaceVariant = InkSurfaceHigh,
    onSurfaceVariant = Color(0xFFB9BDC7),
    error = Color(0xFFFF6B6B),
)

private val LightColors = lightColorScheme(
    primary = PurpleDim,
    secondary = Color(0xFF12A46A),
)

@Composable
fun TShirtLabTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}

/**
 * Checkerboard colour behind transparent cut-outs. v0.6.0: these were two near-identical dark greys
 * (0xFF2A2E38 / 0xFF1F222A), so on a dark theme the "transparency" the user must verify was
 * invisible. They now follow the theme and keep a real contrast, which is the whole point of the
 * checkerboard.
 */
val CheckerLight: Color
    @Composable get() = if (isSystemInDarkTheme()) Color(0xFF4A505E) else Color(0xFFD8DBE2)

val CheckerDark: Color
    @Composable get() = if (isSystemInDarkTheme()) Color(0xFF23262E) else Color(0xFFF3F4F7)
val MaskOverlayColor = Color(0xFF7C5CFF)
