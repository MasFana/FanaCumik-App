package com.masfana.fanacumik

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import coil3.PlatformContext
import coil3.compose.LocalPlatformContext
import coil3.disk.DiskCache
import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.w3c.dom.events.Event

private class WebAppPlatform : AppPlatform {
    override val isAndroid: Boolean = false
    override val dataDirPath: String = "fana-cumik"
    override val cacheDirPath: String = "fana-cumik-cache"
    override val defaultFullscreen: Boolean = false
    override val defaultKeepScreenOn: Boolean = false

    override fun ensureDirectories() = Unit

    override fun createHttpClient(): HttpClient = HttpClient(Js) {
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000L
            socketTimeoutMillis = 30_000L
            requestTimeoutMillis = 30_000L
        }
    }

    override fun observeUnmeteredNetwork(): Flow<Boolean> = flowOf(true)

    // Browser storage is not a filesystem for Coil; images stay in the memory cache only.
    override fun createDiskCache(name: String, maxSizeBytes: Long): DiskCache? = null

    override fun createHistoryStore(dbPath: String): HistoryStore = ReadingHistory()

    override fun createSettingsStore(scope: CoroutineScope): SettingsStore = LocalStorageSettingsStore()

    override val apiOrigin: Url = Url("${window.location.origin}/api/")

    override fun imageProxyUrl(url: String): String =
        "${window.location.origin}/img?u=${url.encodeURLParameter()}"
}

private object WebServicesHolder {
    private var instance: AppServices? = null

    fun get(context: PlatformContext): AppServices {
        instance?.let { return it }
        return AppServices(
            platform = WebAppPlatform(),
            platformContext = context,
        ).also { instance = it }
    }
}

@Composable
internal actual fun rememberAppServices(): AppServices {
    val platformContext = LocalPlatformContext.current
    return remember(platformContext) { WebServicesHolder.get(platformContext) }
}

@Composable
internal actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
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
internal actual fun ReaderPlatformEffect(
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