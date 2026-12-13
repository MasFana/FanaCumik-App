package com.masfana.fanacumik.design

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * A placeholder block for content that has not arrived yet, so a screen can lay out the shape of
 * what is coming instead of a spinner in the middle of an empty surface. The block pulses unless
 * [reduceMotion] is on.
 */
@Composable
fun FanaSkeleton(
    modifier: Modifier = Modifier,
    reduceMotion: Boolean = false,
    shape: Shape = MaterialTheme.shapes.small,
) {
    val base = MaterialTheme.colorScheme.surfaceContainerHighest
    val pulse = if (reduceMotion) 1f else rememberSkeletonPulse()
    Box(modifier.clip(shape).background(base.copy(alpha = pulse)))
}

@Composable
private fun rememberSkeletonPulse(): Float {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val pulse by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 850), RepeatMode.Reverse),
        label = "skeleton_pulse",
    )
    return pulse
}

/** One cover card: the 2:3 cover art plus the title lines [MangaCoverCard] shows. */
@Composable
fun FanaSkeletonCard(
    reduceMotion: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FanaSkeleton(
            reduceMotion = reduceMotion,
            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
        )
        FanaSkeleton(reduceMotion = reduceMotion, modifier = Modifier.fillMaxWidth(0.9f).height(12.dp))
        FanaSkeleton(reduceMotion = reduceMotion, modifier = Modifier.fillMaxWidth(0.55f).height(12.dp))
    }
}

/** One row with a thumbnail and two lines, the shape the source and history rows use. */
@Composable
fun FanaSkeletonRow(
    reduceMotion: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FanaSkeleton(reduceMotion = reduceMotion, modifier = Modifier.size(56.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FanaSkeleton(reduceMotion = reduceMotion, modifier = Modifier.fillMaxWidth(0.7f).height(14.dp))
            FanaSkeleton(reduceMotion = reduceMotion, modifier = Modifier.fillMaxWidth(0.4f).height(12.dp))
        }
    }
}
