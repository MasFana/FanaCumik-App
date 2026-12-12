package com.masfana.fanacumik.platform

import androidx.compose.runtime.Composable

@Composable
expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

@Composable
expect fun ReaderPlatformEffect(
    fullscreen: Boolean,
    keepScreenOn: Boolean,
)
