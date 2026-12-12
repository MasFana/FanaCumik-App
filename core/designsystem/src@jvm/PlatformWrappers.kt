package com.masfana.fanacumik.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.window.WindowPlacement

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    // Desktop handles Back via Escape key and UI controls.
}

@Composable
actual fun ReaderPlatformEffect(
    fullscreen: Boolean,
    keepScreenOn: Boolean,
) {
    val windowState = LocalDesktopWindowState.current ?: return
    val savedPlacement = remember { mutableStateOf<WindowPlacement?>(null) }

    DisposableEffect(windowState, fullscreen) {
        if (fullscreen) {
            if (windowState.placement != WindowPlacement.Fullscreen) {
                savedPlacement.value = windowState.placement
                windowState.placement = WindowPlacement.Fullscreen
            }
        } else {
            savedPlacement.value?.let { prior ->
                if (windowState.placement == WindowPlacement.Fullscreen) {
                    windowState.placement = prior
                }
                savedPlacement.value = null
            }
        }
        onDispose {
            savedPlacement.value?.let { prior ->
                if (windowState.placement == WindowPlacement.Fullscreen) {
                    windowState.placement = prior
                }
                savedPlacement.value = null
            }
        }
    }
}
