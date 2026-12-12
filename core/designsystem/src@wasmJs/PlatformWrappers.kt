package com.masfana.fanacumik.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.events.Event

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val current by rememberUpdatedState(onBack)
    DisposableEffect(enabled) {
        if (!enabled) {
            onDispose { }
        } else {
            // Keep one sentinel entry so the browser Back button drives in-app navigation.
            window.history.pushState(null, "", null)
            val listener: (Event) -> Unit = {
                window.history.pushState(null, "", null)
                current()
            }
            window.addEventListener("popstate", listener)
            onDispose { window.removeEventListener("popstate", listener) }
        }
    }
}

@Composable
actual fun ReaderPlatformEffect(
    fullscreen: Boolean,
    keepScreenOn: Boolean,
) {
    LaunchedEffect(fullscreen) {
        runCatching {
            if (fullscreen) {
                document.documentElement?.requestFullscreen()
            } else {
                document.exitFullscreen()
            }
        }
    }
}
