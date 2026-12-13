package com.masfana.fanacumik.design

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val STATIC_PULSE: () -> Float = { 1f }

/**
 * One pulse per loading section. The returned lambda reads the animated value in the draw phase,
 * so the blocks it feeds repaint every frame instead of recomposing every frame.
 */
@Composable
fun rememberSkeletonPulse(reduceMotion: Boolean = false): () -> Float {
    if (reduceMotion) return STATIC_PULSE
    val transition = rememberInfiniteTransition(label = "skeleton")
    val pulse = transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 850), RepeatMode.Reverse),
        label = "skeleton_pulse",
    )
    return remember(transition) { { pulse.value } }
}

/**
 * A placeholder block. Screens assemble the shape of the row or card they are standing in for from
 * these blocks, sized against the real element.
 */
@Composable
fun FanaSkeleton(
    modifier: Modifier = Modifier,
    pulse: () -> Float = STATIC_PULSE,
    shape: Shape = MaterialTheme.shapes.small,
) {
    val base = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(modifier.clip(shape).drawBehind { drawRect(base.copy(alpha = pulse())) })
}

/** A text-shaped block: exactly one line of [style], so a placeholder row is as tall as the real one. */
@Composable
fun FanaSkeletonText(
    style: TextStyle,
    pulse: () -> Float = STATIC_PULSE,
    widthFraction: Float = 1f,
    modifier: Modifier = Modifier,
) {
    val lineHeight = with(LocalDensity.current) {
        (if (style.lineHeight.isSp) style.lineHeight else 16.sp).toDp()
    }
    FanaSkeleton(
        modifier = modifier.fillMaxWidth(widthFraction).height(lineHeight),
        pulse = pulse,
    )
}
