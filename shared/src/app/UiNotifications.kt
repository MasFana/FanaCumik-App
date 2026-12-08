package com.masfana.fanacumik.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * Messages a screen shows once, then forgets: a failed save, a refused action, a cache result.
 * State fields kept them up until the next successful attempt, so a banner could outlive the
 * condition it described.
 */
internal class UiNotifications {
    private val channel = Channel<String>(Channel.CONFLATED)
    val messages: Flow<String> = channel.receiveAsFlow()

    fun show(text: String) {
        channel.trySend(text)
    }
}

/** Latest notice, hidden again after [visibleMs]. */
@Composable
internal fun rememberNotice(messages: Flow<String>, visibleMs: Long = 6_000L): String? {
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(messages) {
        messages.collectLatest { text ->
            notice = text
            delay(visibleMs)
            if (notice == text) notice = null
        }
    }
    return notice
}