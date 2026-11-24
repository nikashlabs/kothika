package com.smmehrab.murmur.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Sage = Color(0xFF9DB8B8)

/** Background of the pull-up murmurs panel. */
val PanelColor = Color(0xFF111111)

private val MurmurColors = darkColorScheme(
    primary = Sage,
    onPrimary = Color.Black,
    background = Color.Black,
    onBackground = Color(0xFFE8E8E8),
    surface = Color.Black,
    onSurface = Color(0xFFE8E8E8),
    surfaceVariant = Color(0xFF161616),
    onSurfaceVariant = Color(0xFF9A9A9A),
    outline = Color(0xFF3A3A3A),
    error = Color(0xFFE57373),
)

@Composable
fun MurmurTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = MurmurColors, content = content)
}
