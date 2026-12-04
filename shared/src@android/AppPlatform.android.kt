package com.masfana.fanacumik

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.ConnectivityManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Network
import android.net.NetworkCapabilities
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.LocalPlatformContext
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import coil3.disk.DiskCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath
import java.io.File

private class AndroidAppPlatform(
    private val appContext: Context,
) : AppPlatform {
    override val isAndroid: Boolean = true
    override val dataDirPath: String = appContext.filesDir.absolutePath
    override val cacheDirPath: String = appContext.cacheDir.absolutePath
    override val defaultFullscreen: Boolean = true
    override val defaultKeepScreenOn: Boolean = true
    override val memoryCacheMaxBytes: Long = 96L * 1024L * 1024L

    override fun ensureDirectories() {
        File(dataDirPath).mkdirs()
        File(cacheDirPath).mkdirs()
    }

    override fun createHttpClient(): HttpClient = HttpClient(OkHttp) {
        engine { dns = CustomDns }
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000L
            socketTimeoutMillis = 30_000L
            requestTimeoutMillis = 30_000L
        }
    }

    override fun observeUnmeteredNetwork(): Flow<Boolean> = callbackFlow {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            trySend(false)
            close()
            return@callbackFlow
        }

        fun checkCurrent(): Boolean {
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            return isUnmeteredValidated(caps)
        }

        trySend(checkCurrent())

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(checkCurrent())
            }

            override fun onLost(network: Network) {
                trySend(checkCurrent())
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                trySend(checkCurrent())
            }
        }

        val registered = runCatching {
            cm.registerDefaultNetworkCallback(callback)
            true
        }.getOrDefault(false)

        if (!registered) {
            trySend(false)
        }

        awaitClose {
            if (registered) {
                runCatching { cm.unregisterNetworkCallback(callback) }
            }
        }
    }.distinctUntilChanged()

    private fun isUnmeteredValidated(caps: NetworkCapabilities): Boolean {
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return hasInternet && unmetered
    }

    override fun createDiskCache(name: String, maxSizeBytes: Long): DiskCache? {
        ensureDirectories()
        return DiskCache.Builder()
            .directory(File(cacheDirPath, name).absolutePath.toPath())
            .maxSizeBytes(maxSizeBytes)
            .build()
    }

    override fun createHistoryStore(dbPath: String): HistoryStore = ReadingHistory(dbPath)

    override fun createSettingsStore(scope: CoroutineScope): SettingsStore =
        createFileSettingsStore(File(dataDirPath, "reader.preferences_pb").absolutePath, scope)
}

private object AndroidServicesHolder {
    @Volatile
    private var instance: AppServices? = null

    fun peekOrNull(): AppServices? = instance

    fun get(context: Context): AppServices {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: run {
                val appContext = context.applicationContext
                AppServices(
                    platform = AndroidAppPlatform(appContext),
                    platformContext = appContext,
                ).also { instance = it }
            }
        }
    }
}

fun clearAndroidAutoCacheOnDestroyIfEnabled(context: Context) {
    val services = AndroidServicesHolder.peekOrNull() ?: return
    if (services.shouldClearCacheOnClose()) {
        runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(1500L) {
                services.prepareForClose()
            }
        }
    }
}

@Composable
internal actual fun rememberAppServices(): AppServices {
    val platformContext = LocalPlatformContext.current
    return remember(platformContext) {
        AndroidServicesHolder.get(platformContext)
    }
}

@Composable
internal actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    BackHandler(enabled = enabled, onBack = onBack)
}

@Composable
internal actual fun ReaderPlatformEffect(
    fullscreen: Boolean,
    keepScreenOn: Boolean,
) {
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = remember(view) { view.context.findActivity() }

    DisposableEffect(activity, view, lifecycleOwner, fullscreen, keepScreenOn) {
        val window = activity?.window
        if (window == null) {
            return@DisposableEffect onDispose { }
        }
        val controller = WindowCompat.getInsetsController(window, view)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        fun applyBars(hide: Boolean) {
            if (hide) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }

        fun applyKeepAwake(awake: Boolean) {
            if (awake) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }

        applyBars(fullscreen)
        applyKeepAwake(keepScreenOn)

        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    applyBars(fullscreen)
                    applyKeepAwake(keepScreenOn)
                }
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    applyKeepAwake(false)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            applyKeepAwake(false)
            applyBars(false)
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

internal actual suspend fun decodeHdWebtoonTiles(
    source: String,
    maxWidthPx: Int,
    currentRenderedWidthPx: Int,
    maxSingleHeightPx: Int,
    httpClient: HttpClient?,
): List<ImageBitmap> = withContext(Dispatchers.IO) {
    runCatching {
        val isRemote = source.startsWith("http://") || source.startsWith("https://")
        val remoteBytes = if (isRemote) {
            val bytes = httpClient?.get(source)?.bodyAsBytes()
            if (bytes == null || bytes.isEmpty()) return@runCatching emptyList()
            bytes
        } else {
            null
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (remoteBytes != null) {
            BitmapFactory.decodeByteArray(remoteBytes, 0, remoteBytes.size, bounds)
        } else {
            BitmapFactory.decodeFile(source, bounds)
        }
        val origW = bounds.outWidth
        val origH = bounds.outHeight
        if (origW <= 0 || origH <= 0) return@withContext emptyList()

        if (origH <= maxSingleHeightPx && currentRenderedWidthPx >= origW) {
            return@withContext emptyList()
        }

        @Suppress("DEPRECATION")
        val decoder = if (remoteBytes != null) {
            BitmapRegionDecoder.newInstance(remoteBytes, 0, remoteBytes.size, false)
        } else {
            BitmapRegionDecoder.newInstance(source, false)
        }
        try {
            val effectiveTileHeight = maxOf(2048, (origH + 24 - 1) / 24)
            if (effectiveTileHeight > 8192) return@withContext emptyList()
            val tileCount = ((origH + effectiveTileHeight - 1) / effectiveTileHeight).coerceAtMost(24)
            val tiles = ArrayList<ImageBitmap>(tileCount)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = 1
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            var top = 0
            while (top < origH && tiles.size < 24) {
                val bottom = minOf(origH, top + effectiveTileHeight)
                val decoded = decoder.decodeRegion(Rect(0, top, origW, bottom), opts)
                    ?: return@withContext emptyList()
                tiles.add(decoded.asImageBitmap())
                top = bottom
            }
            tiles
        } finally {
            decoder.recycle()
        }
    }.getOrDefault(emptyList())
}
