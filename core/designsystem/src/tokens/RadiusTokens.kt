package com.masfana.fanacumik.design

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
data class RadiusTokens(
    val bar: Dp = 2.dp,
    val chip: Dp = 8.dp,
    val card: Dp = 12.dp,
    val sheet: Dp = 16.dp,
    val cover: Dp = 20.dp,
    val hero: Dp = 28.dp,
    val pill: Dp = 999.dp,
)

val FanaRadii = RadiusTokens()
