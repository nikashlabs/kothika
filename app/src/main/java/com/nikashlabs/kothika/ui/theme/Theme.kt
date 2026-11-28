package com.nikashlabs.kothika.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity

/**
 * Bone and ink: the app's only colors. Light and dark use the same two, swapped.
 * The window/splash/launcher copies live in res/values(-night)/colors.xml; keep them in sync.
 */
@Immutable
data class KothikaColors(
    val bg: Color,
    val surface: Color,
    val border: Color,
    val text: Color,
    val textMuted: Color,
    val disabled: Color,
    val primary: Color,
    val onPrimary: Color,
    val error: Color,
)

private val Light = KothikaColors(
    bg = Color(0xFFEFEDE6),
    surface = Color(0xFFE4E3DC),
    border = Color(0xFFD6D4CE),
    text = Color(0xFF1C1D1F),
    textMuted = Color(0xFF646463),
    disabled = Color(0xFF9F9E9A),
    primary = Color(0xFF1C1D1F),
    onPrimary = Color(0xFFEFEDE6),
    error = Color(0xFFA33A36),
)

private val Dark = KothikaColors(
    bg = Color(0xFF1C1D1F),
    surface = Color(0xFF2B2C2D),
    border = Color(0xFF3E3E3F),
    text = Color(0xFFEFEDE6),
    textMuted = Color(0xFF9F9E9A),
    disabled = Color(0xFF6C6C6B),
    primary = Color(0xFFEFEDE6),
    onPrimary = Color(0xFF1C1D1F),
    error = Color(0xFFE8908A),
)

private val LocalKothikaColors = staticCompositionLocalOf { Light }
private val LocalKothikaType = staticCompositionLocalOf { kothikaType(dark = false, fontScale = 1f) }

/** Material components (dialogs, menus, sliders, snackbars) read these, so map every slot to a token. */
private fun KothikaColors.toScheme(dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary, onPrimary = onPrimary,
        primaryContainer = surface, onPrimaryContainer = text,
        inversePrimary = bg,
        secondary = primary, onSecondary = onPrimary,
        secondaryContainer = surface, onSecondaryContainer = text,
        tertiary = primary, onTertiary = onPrimary,
        tertiaryContainer = surface, onTertiaryContainer = text,
        background = bg, onBackground = text,
        surface = bg, onSurface = text,
        surfaceVariant = surface, onSurfaceVariant = textMuted,
        surfaceTint = bg,
        inverseSurface = text, inverseOnSurface = bg,
        error = error, onError = bg,
        errorContainer = surface, onErrorContainer = error,
        outline = border, outlineVariant = border,
        scrim = Light.text, // ink in both themes: a scrim should dim, never lighten
        surfaceBright = surface, surfaceDim = bg,
        surfaceContainerLowest = bg, surfaceContainerLow = surface,
        surfaceContainer = surface, surfaceContainerHigh = surface,
        surfaceContainerHighest = surface,
    )
}

object KothikaTheme {
    val colors: KothikaColors
        @Composable @ReadOnlyComposable get() = LocalKothikaColors.current
    val type: KothikaType
        @Composable @ReadOnlyComposable get() = LocalKothikaType.current
}

@Composable
fun KothikaTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (dark) Dark else Light
    val fontScale = LocalDensity.current.fontScale
    val type = remember(dark, fontScale) { kothikaType(dark, fontScale) }
    CompositionLocalProvider(LocalKothikaColors provides colors, LocalKothikaType provides type) {
        MaterialTheme(colorScheme = colors.toScheme(dark), typography = type.toMaterial(), content = content)
    }
}
