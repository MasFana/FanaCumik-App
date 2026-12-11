package com.masfana.fanacumik.platform

import android.app.Activity
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.ConnectivityManager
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
import coil3.disk.DiskCache
import com.masfana.fanacumik.data.HistoryStore
import com.masfana.fanacumik.data.ReadingHistory
import com.masfana.fanacumik.data.SettingsStore
import com.masfana.fanacumik.data.createFileSettingsStore
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okio.Path.Companion.toPath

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

    private val okHttpClient: OkHttpClient = buildAppOkHttpClient()

    override fun createHttpClient(): HttpClient = createAppHttpClient(okHttpClient)

    override fun observeMemoryTrim(): Flow<Unit> = callbackFlow {
        val callback = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) trySend(Unit)
            }

            @Suppress("OVERRIDE_DEPRECATION")
            override fun onLowMemory() {
                trySend(Unit)
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        }
        appContext.registerComponentCallbacks(callback)
        awaitClose { appContext.unregisterComponentCallbacks(callback) }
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
                // A network switch leaves pooled sockets dead and OkHttp does not observe Android network changes.
                okHttpClient.connectionPool.evictAll()
                trySend(checkCurrent())
            }

            override fun onLost(network: Network) {
                okHttpClient.connectionPool.evictAll()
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
        // onDestroy has no coroutine scope to launch on; block briefly to flush before teardown.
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

internal actual fun decodedTileCacheBudgetBytes(): Long = 64L * 1024L * 1024L

internal actual suspend fun decodeHdWebtoonTiles(
    source: String,
    maxWidthPx: Int,
    currentRenderedWidthPx: Int,
    maxSingleHeightPx: Int,
    httpClient: HttpClient?,
): List<ImageBitmap> = withContext(Dispatchers.IO) {
    runCatching {
        // Remote strips stream to a temp file instead of being buffered whole: a long strip's
        // encoded response is held in RAM in full before a single tile exists.
        var tempFile: File? = null
        val decodePath: String
        if (source.startsWith("http://") || source.startsWith("https://")) {
            val client = httpClient ?: return@runCatching emptyList()
            val cacheDir = AndroidServicesHolder.peekOrNull()?.platform?.cacheDirPath
                ?: System.getProperty("java.io.tmpdir")
            if (cacheDir == null) return@runCatching emptyList()
            tempFile = downloadToTempFile(client, source, cacheDir) ?: return@runCatching emptyList()
            decodePath = tempFile.absolutePath
        } else {
            decodePath = source
        }
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(decodePath, bounds)
            val origW = bounds.outWidth
            val origH = bounds.outHeight
            if (origW <= 0 || origH <= 0) return@runCatching emptyList()

            if (origH <= maxSingleHeightPx && currentRenderedWidthPx >= origW) {
                return@runCatching emptyList()
            }

            // 192 MB of RGBA source at 4 bytes/px; a bigger strip is rejected so the caller keeps its
            // scaled base image instead of blowing the RAM budget. Pixel-count form keeps this in Long.
            if (origW.toLong() * origH > 48L * 1024L * 1024L) return@runCatching emptyList()

            // Decode at the largest power-of-two sample that still covers the cap, then scale the
            // region down: tiles never allocate at the source width.
            val capW = minOf(origW, maxWidthPx * 2).coerceAtLeast(1)
            var sample = 1
            while (sample * 2 <= origW / capW) sample *= 2

            @Suppress("DEPRECATION")
            val decoder = BitmapRegionDecoder.newInstance(decodePath, false)
            try {
                val effectiveTileHeight = maxOf(2048, ((origH + 24L - 1) / 24L).toInt())
                if (effectiveTileHeight > 8192) return@runCatching emptyList()
                val tileCount = ((origH.toLong() + effectiveTileHeight - 1) / effectiveTileHeight).coerceAtMost(24).toInt()
                val tiles = ArrayList<ImageBitmap>(tileCount)
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                var top = 0
                var totalTileBytes = 0L
                while (top < origH && tiles.size < 24) {
                    currentCoroutineContext().ensureActive()
                    val bottom = minOf(origH.toLong(), top.toLong() + effectiveTileHeight).toInt()
                    val dstTileH = (((bottom - top).toLong() * capW) / origW).toInt().coerceAtLeast(1)
                    val tileBytes = capW.toLong() * dstTileH.toLong() * 4L
                    if (tileBytes > 32L * 1024L * 1024L) return@runCatching emptyList()
                    totalTileBytes += tileBytes
                    if (totalTileBytes > 4L * decodedTileCacheBudgetBytes()) return@runCatching emptyList()
                    val decoded = decoder.decodeRegion(Rect(0, top, origW, bottom), opts)
                        ?: return@runCatching emptyList()
                    val scaled = if (decoded.width == capW) {
                        decoded
                    } else {
                        val scaledH = (decoded.height.toLong() * capW / decoded.width).toInt().coerceAtLeast(1)
                        Bitmap.createScaledBitmap(decoded, capW, scaledH, true).also {
                            if (it !== decoded) decoded.recycle()
                        }
                    }
                    tiles.add(scaled.asImageBitmap())
                    top = bottom
                }
                tiles
            } finally {
                decoder.recycle()
            }
        } finally {
            tempFile?.delete()
        }
    }.fold(
        onSuccess = { it },
        // Cancellation is not a decode failure: let it unwind so a page that left the reader stops here.
        onFailure = { if (it is CancellationException) throw it else emptyList() },
    )
}

private suspend fun downloadToTempFile(client: HttpClient, source: String, cacheDirPath: String): File? {
    val dir = File(cacheDirPath)
    if (!dir.isDirectory) return null
    val temp = File.createTempFile("hd_tile_", ".tmp", dir)
    return try {
        val ok = client.prepareGet(source).execute { response ->
            if (response.status.value !in 200..299) return@execute false
            val body = response.bodyAsChannel()
            val buf = ByteArray(64 * 1024)
            temp.outputStream().use { out ->
                while (!body.isClosedForRead) {
                    val read = body.readAvailable(buf, 0, buf.size)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                }
            }
            true
        }
        if (!ok || temp.length() == 0L) {
            temp.delete()
            null
        } else {
            temp
        }
    } catch (e: CancellationException) {
        temp.delete()
        throw e
    } catch (t: Throwable) {
        temp.delete()
        null
    }
}
