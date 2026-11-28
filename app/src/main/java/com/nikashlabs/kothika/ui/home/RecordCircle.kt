package com.nikashlabs.kothika.ui.home

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nikashlabs.kothika.ui.theme.KothikaTheme
import kotlinx.coroutines.launch

enum class CircleMode { Idle, Recording, Paused }

private const val HOLD_DELAY_MS = 150
private const val HOLD_MS = 900

/** Taps closer together than this count once, so a double tap can't start and immediately pause. */
private const val DEBOUNCE_MS = 400L

/** Press and hold-to-finish progress, shared by the gesture area and the circle that draws it. */
@Stable
class HoldState {
    val progress = Animatable(0f)
    var pressed by mutableStateOf(false)
        internal set

    /** True only while the ring is filling (not during the short pre-delay, not while it rewinds). */
    val holding: Boolean get() = progress.value > 0f && progress.targetValue == 1f
}

@Composable
fun rememberHoldState() = remember { HoldState() }

/**
 * Makes whatever it's applied to (the whole recorder screen) act like the record button:
 * tap to start / pause / resume, press and hold to finish. Children that handle their own taps
 * (buttons, the list panel) keep them; this only sees touches nobody else consumed.
 */
@Composable
fun Modifier.recordGestures(
    mode: CircleMode,
    hold: HoldState,
    onTap: () -> Unit,
    onHoldComplete: (() -> Unit)?,
): Modifier {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val tap by rememberUpdatedState(onTap)
    val holdDone by rememberUpdatedState(onHoldComplete)
    val currentMode by rememberUpdatedState(mode)
    val lastAction = remember { longArrayOf(0L) }
    val canHold = onHoldComplete != null

    fun debouncedTap() {
        val now = SystemClock.uptimeMillis()
        if (now - lastAction[0] < DEBOUNCE_MS) return
        lastAction[0] = now
        // A distinct buzz for start/resume vs pause, so an accidental tap doesn't go unnoticed.
        haptics.performHapticFeedback(
            if (currentMode == CircleMode.Recording) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn,
        )
        tap()
    }

    val tapLabel = when (mode) {
        CircleMode.Idle -> "Start recording"
        CircleMode.Recording -> "Pause recording"
        CircleMode.Paused -> "Resume recording"
    }
    return this
        .semantics {
            role = Role.Button
            contentDescription = tapLabel
            onClick(tapLabel) { debouncedTap(); true }
            if (canHold) onLongClick("Finish recording") { holdDone?.invoke(); true }
        }
        .pointerInput(canHold) {
            awaitEachGesture {
                val down = awaitFirstDown()
                hold.pressed = true
                var completed = false
                val holdJob = if (canHold) {
                    scope.launch {
                        hold.progress.snapTo(0f)
                        hold.progress.animateTo(1f, tween(HOLD_MS, delayMillis = HOLD_DELAY_MS, easing = LinearEasing))
                        completed = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        lastAction[0] = SystemClock.uptimeMillis()
                        holdDone?.invoke()
                        hold.progress.snapTo(0f)
                    }
                } else {
                    null
                }
                // Null if the touch was taken over, e.g. by the swipe-up to open the list.
                val up = waitForUpOrCancellation()
                hold.pressed = false
                if (!completed) {
                    holdJob?.cancel()
                    scope.launch { hold.progress.animateTo(0f, tween(150)) }
                    val quick = up != null && up.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis
                    if (quick) {
                        up.consume()
                        debouncedTap()
                    }
                }
            }
        }
}

/**
 * The record indicator. It draws state only; the screen around it handles the touches ([recordGestures]).
 * - Idle: the ring slowly "breathes".
 * - Recording: a filled core; the ring follows [level] (0..1).
 * - Paused: dimmed core.
 * - While holding to finish, a border fills around the circle and the icon turns to stop.
 */
@Composable
fun RecordCircle(mode: CircleMode, level: Float, hold: HoldState, modifier: Modifier = Modifier) {
    val breath by rememberInfiniteTransition(label = "breath").animateFloat(
        initialValue = 0.96f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breathScale",
    )
    val voice by animateFloatAsState(
        targetValue = if (mode == CircleMode.Recording) level.coerceIn(0f, 1f) else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "voice",
    )
    val core by animateFloatAsState(if (mode == CircleMode.Idle) 0f else 1f, tween(300), label = "core")
    val coreAlpha by animateFloatAsState(if (mode == CircleMode.Paused) 0.35f else 1f, tween(300), label = "coreAlpha")
    // Press feedback wherever the screen is touched.
    val pressScale by animateFloatAsState(if (hold.pressed) 0.95f else 1f, tween(120), label = "press")
    val colors = KothikaTheme.colors

    Box(modifier.size(240.dp).scale(pressScale), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val base = size.minDimension / 2f * 0.6f
            val ringScale = when (mode) {
                CircleMode.Idle -> breath
                CircleMode.Recording -> 1f + voice * 0.4f
                CircleMode.Paused -> 1f
            }
            drawCircle(
                color = colors.primary.copy(alpha = 0.75f),
                radius = base * ringScale,
                style = Stroke(width = 2.dp.toPx()),
            )
            if (core > 0f) {
                drawCircle(
                    color = colors.primary.copy(alpha = coreAlpha),
                    radius = base * 0.8f * core * (1f + voice * 0.12f),
                )
            }
            // Hold-to-finish progress around the outer edge.
            val progress = hold.progress.value
            if (progress > 0f) {
                val stroke = 4.dp.toPx()
                val r = size.minDimension / 2f - stroke
                drawArc(
                    color = colors.primary,
                    startAngle = -90f,
                    sweepAngle = 360f * progress,
                    useCenter = false,
                    topLeft = Offset(center.x - r, center.y - r),
                    size = Size(r * 2, r * 2),
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
        Icon(
            imageVector = when {
                // While a hold is filling the ring, show what letting it complete will do.
                hold.holding -> Icons.Rounded.Stop
                mode == CircleMode.Idle -> Icons.Rounded.Mic
                mode == CircleMode.Recording -> Icons.Rounded.Pause
                else -> Icons.Rounded.PlayArrow
            },
            contentDescription = null,
            tint = if (mode == CircleMode.Recording) colors.onPrimary else colors.text,
        )
    }
}
