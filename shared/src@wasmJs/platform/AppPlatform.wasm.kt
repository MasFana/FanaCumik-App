package com.masfana.fanacumik.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import coil3.PlatformContext
import coil3.compose.LocalPlatformContext
import coil3.disk.DiskCache
import com.masfana.fanacumik.data.HistoryStore
import com.masfana.fanacumik.data.LocalStorageSettingsStore
import com.masfana.fanacumik.data.ReadingHistory
import com.masfana.fanacumik.data.SettingsStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.js
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.w3c.dom.events.Event

/** Canonical deployed origin; its `/api` and `/img` Pages Functions are CORS-open. */
private const val DEPLOYED_PROXY_ORIGIN = "https://app.fmo.qzz.io"

private class WebAppPlatform : AppPlatform {
    override val isAndroid: Boolean = false
    override val dataDirPath: String = "fana-cumik"
    override val cacheDirPath: String = "fana-cumik-cache"
    override val defaultFullscreen: Boolean = false
    override val defaultKeepScreenOn: Boolean = false
    override val memoryCacheMaxBytes: Long = 36L * 1024L * 1024L
    override val supportsCustomDns: Boolean = false
    override fun ensureDirectories() = Unit

    override fun createHttpClient(): HttpClient = HttpClient(Js) {
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000L
            socketTimeoutMillis = 30_000L
            requestTimeoutMillis = 30_000L
        }
    }

    override fun observeUnmeteredNetwork(): Flow<Boolean> =
        flowOf(runCatching { isUnmeteredConnectionJs() }.getOrDefault(true))

    // Browser storage is not a filesystem for Coil; images stay in the memory cache only.
    override fun createDiskCache(name: String, maxSizeBytes: Long): DiskCache? = null

    override fun createHistoryStore(dbPath: String): HistoryStore = ReadingHistory()

    override fun createSettingsStore(scope: CoroutineScope): SettingsStore = LocalStorageSettingsStore()

    // A plain static dev server (`./kotlin run -m webApp`) serves no /api or /img proxy, and the
    // upstream API sends no CORS headers, so local runs borrow the deployed CORS-open proxy instead
    // of failing every request with a bare 404.
    // shortcut: local dev depends on the deployed proxy; drop it once a local wrangler proxy is wired.
    private val proxyOrigin: String = runCatching {
        val origin = window.location.origin
        val isLocalDev = origin.startsWith("http://localhost") ||
            origin.startsWith("http://127.0.0.1") ||
            origin.startsWith("http://[::1]") ||
            origin.startsWith("file:")
        if (isLocalDev) DEPLOYED_PROXY_ORIGIN else origin
    }.getOrDefault(DEPLOYED_PROXY_ORIGIN)

    override val apiOrigin: Url = Url("$proxyOrigin/api/")

    override fun imageProxyUrl(url: String): String =
        "$proxyOrigin/img?u=${url.encodeURLParameter()}"
}

@OptIn(ExperimentalWasmJsInterop::class)
private fun isUnmeteredConnectionJs(): Boolean = js(
    "typeof navigator === 'undefined' || !navigator.connection || (navigator.connection.saveData !== true && navigator.connection.effectiveType !== '2g' && navigator.connection.effectiveType !== 'slow-2g')",
)

@OptIn(ExperimentalWasmJsInterop::class)
private fun isDocumentHiddenJs(): Boolean = js(
    "typeof document !== 'undefined' && document.visibilityState === 'hidden'",
)

private object WebServicesHolder {
    private var instance: AppServices? = null
    private var lifecycleRegistered = false

    fun get(context: PlatformContext): AppServices {
        instance?.let { return it }
        return AppServices(
            platform = WebAppPlatform(),
            platformContext = context,
        ).also { services ->
            instance = services
            registerLifecycleFlush(services)
        }
    }

    private fun registerLifecycleFlush(services: AppServices) {
        if (lifecycleRegistered) return
        lifecycleRegistered = true
        val history = services.history as? ReadingHistory
        window.addEventListener("pagehide") {
            history?.flushSync()
            if (services.shouldClearCacheOnClose()) {
                services.imageLoader.memoryCache?.clear()
                services.scope.launch { services.clearAutoCaches() }
            }
        }
        document.addEventListener("visibilitychange") {
            if (runCatching { isDocumentHiddenJs() }.getOrDefault(false)) {
                history?.flushSync()
            }
        }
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