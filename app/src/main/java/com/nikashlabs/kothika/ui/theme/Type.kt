package com.nikashlabs.kothika.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.nikashlabs.kothika.R

/** Weights the styles below use. 350 and 450 are in-between weights of the variable font. */
private val Weights = listOf(300, 350, 400, 450, 500)

/** Figtree, bundled (variable, wght 300–900). Glyphs it lacks fall back to the system font. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
val Figtree = FontFamily(
    Weights.map { w ->
        Font(R.font.figtree, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    },
)

/** The only text styles in the app. Screens pick one of these; they never set sizes or weights. */
@Immutable
data class KothikaType(
    val display: TextStyle,
    val heading: TextStyle,
    val title: TextStyle,
    val body: TextStyle,
    val caption: TextStyle,
    val button: TextStyle,
    /** Recording timer: tabular digits so it doesn't shift sideways as it counts. */
    val timer: TextStyle,
)

/** Display and timer stop growing past this multiple of their size, however large the system text is. */
private const val MAX_LARGE_TEXT_SCALE = 1.3f

/**
 * @param fontScale the system text size; body and caption scale fully, display and timer are capped.
 * Light text on a dark background renders thinner, so dark mode is one step heavier for the light styles.
 */
fun kothikaType(dark: Boolean, fontScale: Float): KothikaType {
    // sp already includes fontScale; shrink capped styles back down to MAX_LARGE_TEXT_SCALE.
    val cap = if (fontScale > MAX_LARGE_TEXT_SCALE) MAX_LARGE_TEXT_SCALE / fontScale else 1f
    val trim = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
    fun style(size: Float, line: Float, weight: Int, spacing: Float, scale: Float = 1f, tnum: Boolean = false) =
        TextStyle(
            fontFamily = Figtree,
            fontSize = (size * scale).sp,
            lineHeight = (line * scale).sp,
            fontWeight = FontWeight(weight),
            letterSpacing = spacing.em,
            fontFeatureSettings = if (tnum) "tnum" else null,
            lineHeightStyle = trim,
        )
    return KothikaType(
        display = style(34f, 40f, if (dark) 350 else 300, -0.01f, scale = cap),
        heading = style(24f, 30f, if (dark) 450 else 400, -0.01f),
        title = style(17f, 22f, 500, 0f),
        body = style(16f, 24f, 400, 0f),
        // Captions carry durations and playback times, so their digits are tabular too.
        caption = style(13f, 18f, 400, 0.01f, tnum = true),
        button = style(15f, 20f, 500, 0.005f),
        timer = style(56f, 64f, if (dark) 350 else 300, -0.02f, scale = cap, tnum = true),
    )
}

/** Material components (buttons, dialogs, menus, snackbars) use these slots; all map to the styles above. */
fun KothikaType.toMaterial() = Typography(
    displayLarge = display, displayMedium = display, displaySmall = display,
    headlineLarge = heading, headlineMedium = heading, headlineSmall = heading,
    titleLarge = heading, titleMedium = title, titleSmall = title,
    bodyLarge = body, bodyMedium = body, bodySmall = caption,
    labelLarge = button, labelMedium = caption, labelSmall = caption,
)
