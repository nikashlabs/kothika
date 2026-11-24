package com.smmehrab.murmur.ui.home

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.smmehrab.murmur.ui.theme.Sage
import kotlinx.coroutines.launch

enum class CircleMode { Idle, Recording, Paused }

private const val HOLD_DELAY_MS = 150
private const val HOLD_MS = 900

/**
 * The central record button.
 * - Idle: the ring slowly "breathes". Tap to start.
 * - Recording: a filled core; the ring follows [level] (0..1). Tap to pause.
 * - Paused: dimmed core. Tap to resume.
 * - Recording or paused: press and hold to finish; a border fills around the circle while holding.
 */
@Composable
fun RecordCircle(
    mode: CircleMode,
    level: Float,
    onTap: () -> Unit,
    onHoldComplete: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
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

    val hold = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val tap by rememberUpdatedState(onTap)
    val holdDone by rememberUpdatedState(onHoldComplete)
    val canHold = onHoldComplete != null
    // True only while the ring is filling (not during the short pre-delay, not while it rewinds).
    val holding = hold.value > 0f && hold.targetValue == 1f

    val tapLabel = when (mode) {
        CircleMode.Idle -> "Start recording"
        CircleMode.Recording -> "Pause recording"
        CircleMode.Paused -> "Resume recording"
    }

    Box(
        modifier = modifier
            .size(240.dp)
            .clip(CircleShape)
            .semantics {
                role = Role.Button
                onClick(tapLabel) { tap(); true }
                if (canHold) onLongClick("Finish recording") { holdDone?.invoke(); true }
            }
            .pointerInput(canHold) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var completed = false
                    val holdJob = if (canHold) {
                        scope.launch {
                            hold.snapTo(0f)
                            hold.animateTo(1f, tween(HOLD_MS, delayMillis = HOLD_DELAY_MS, easing = LinearEasing))
                            completed = true
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            holdDone?.invoke()
                            hold.snapTo(0f)
                        }
                    } else {
                        null
                    }
                    val up = waitForUpOrCancellation()
                    if (!completed) {
                        holdJob?.cancel()
                        scope.launch { hold.animateTo(0f, tween(150)) }
                        val quick = up != null && up.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis
                        if (quick) {
                            up.consume()
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            tap()
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val base = size.minDimension / 2f * 0.6f
            val ringScale = when (mode) {
                CircleMode.Idle -> breath
                CircleMode.Recording -> 1f + voice * 0.4f
                CircleMode.Paused -> 1f
            }
            drawCircle(
                color = Sage.copy(alpha = 0.75f),
                radius = base * ringScale,
                style = Stroke(width = 2.dp.toPx()),
            )
            if (core > 0f) {
                drawCircle(
                    color = Sage.copy(alpha = coreAlpha),
                    radius = base * 0.8f * core * (1f + voice * 0.12f),
                )
            }
            // Hold-to-finish progress around the outer edge.
            if (hold.value > 0f) {
                val stroke = 4.dp.toPx()
                val r = size.minDimension / 2f - stroke
                drawArc(
                    color = Sage,
                    startAngle = -90f,
                    sweepAngle = 360f * hold.value,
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
                holding -> Icons.Rounded.Stop
                mode == CircleMode.Idle -> Icons.Rounded.Mic
                mode == CircleMode.Recording -> Icons.Rounded.Pause
                else -> Icons.Rounded.PlayArrow
            },
            contentDescription = null,
            tint = if (mode == CircleMode.Recording) Color.Black else MaterialTheme.colorScheme.onBackground,
        )
    }
}
