package com.smmehrab.murmur.ui.home

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.smmehrab.murmur.ui.theme.Sage

/**
 * The central record button.
 * Idle: the ring slowly "breathes". Recording: a filled core appears and the ring follows [level] (0..1).
 */
@Composable
fun RecordCircle(
    recording: Boolean,
    level: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val breath by rememberInfiniteTransition(label = "breath").animateFloat(
        initialValue = 0.96f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breathScale",
    )
    val voice by animateFloatAsState(
        targetValue = if (recording) level.coerceIn(0f, 1f) else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "voice",
    )
    val core by animateFloatAsState(
        targetValue = if (recording) 1f else 0f,
        animationSpec = tween(300),
        label = "core",
    )
    val label = if (recording) "Stop recording" else "Start recording"

    Box(
        modifier = modifier
            .size(240.dp)
            .clip(CircleShape)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val base = size.minDimension / 2f * 0.6f
            val ringScale = if (recording) 1f + voice * 0.4f else breath
            drawCircle(
                color = Sage.copy(alpha = 0.75f),
                radius = base * ringScale,
                style = Stroke(width = 2.dp.toPx()),
            )
            if (core > 0f) {
                drawCircle(color = Sage, radius = base * 0.8f * core * (1f + voice * 0.12f))
            }
        }
        Icon(
            imageVector = if (recording) Icons.Rounded.Stop else Icons.Rounded.Mic,
            contentDescription = label,
            tint = if (recording) Color.Black else MaterialTheme.colorScheme.onBackground,
        )
    }
}
