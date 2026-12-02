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
import coil3.disk.DiskCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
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

    override fun ensureDirectories() {
        File(dataDirPath).mkdirs()
        File(cacheDirPath).mkdirs()
    }

    override fun createHttpClient(): HttpClient = HttpClient(OkHttp) {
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
    filePath: String,
    maxWidthPx: Int,
    currentRenderedWidthPx: Int,
    maxSingleHeightPx: Int,
): List<ImageBitmap> = withContext(Dispatchers.IO) {
    runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(filePath, bounds)
        val origW = bounds.outWidth
        val origH = bounds.outHeight
        if (origW <= 0 || origH <= 0) return@withContext emptyList()

        val targetW = minOf(origW, maxWidthPx).coerceAtLeast(1)
        if (origH <= maxSingleHeightPx || currentRenderedWidthPx >= targetW) {
            return@withContext emptyList()
        }

        @Suppress("DEPRECATION")
        val decoder = BitmapRegionDecoder.newInstance(filePath, false)
        try {
            val scale = targetW.toFloat() / origW.toFloat()
            val sliceOrigH = (2048f / scale).toInt().coerceIn(256, origH)
            val tiles = ArrayList<ImageBitmap>((origH + sliceOrigH - 1) / sliceOrigH)
            var top = 0
            while (top < origH) {
                val bottom = minOf(origH, top + sliceOrigH)
                val opts = BitmapFactory.Options().apply {
                    if (targetW < origW) {
                        inScaled = true
                        inDensity = origW
                        inTargetDensity = targetW
                    }
                }
                val decoded = decoder.decodeRegion(Rect(0, top, origW, bottom), opts)
                    ?: return@withContext emptyList()
                val finalBmp = if (decoded.width > targetW) {
                    val scaledH = ((bottom - top) * scale).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(decoded, targetW, scaledH, true).also { scaled ->
                        if (scaled !== decoded) decoded.recycle()
                    }
                } else {
                    decoded
                }
                tiles.add(finalBmp.asImageBitmap())
                top = bottom
            }
            tiles
        } finally {
            decoder.recycle()
        }
    }.getOrDefault(emptyList())
}
