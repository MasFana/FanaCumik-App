package com.masfana.fanacumik.platform

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import coil3.PlatformContext
import coil3.compose.LocalPlatformContext
import coil3.disk.DiskCache
import com.masfana.fanacumik.app.App
import com.masfana.fanacumik.data.CustomDns
import com.masfana.fanacumik.data.HistoryStore
import com.masfana.fanacumik.data.ReadingHistory
import com.masfana.fanacumik.data.SettingsStore
import com.masfana.fanacumik.data.createFileSettingsStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okio.Path.Companion.toPath

private class JvmAppPlatform : AppPlatform {
    override val isAndroid: Boolean = false
    private val baseDir = File(System.getProperty("user.home"), ".fana-cumik")
    override val dataDirPath: String = File(baseDir, "data").absolutePath
    override val cacheDirPath: String = File(baseDir, "cache").absolutePath
    override val defaultFullscreen: Boolean = false
    override val defaultKeepScreenOn: Boolean = false
    override val memoryCacheMaxBytes: Long = 128L * 1024L * 1024L

    override fun ensureDirectories() {
        File(dataDirPath).mkdirs()
        File(cacheDirPath).mkdirs()
    }

    override fun createHttpClient(): HttpClient = HttpClient(OkHttp) {
        engine {
            dns = CustomDns
            // Default pool is 5 idle connections: a reader page opens two dozen image sockets at
            // once against one CDN host, so the surplus is discarded and re-handshakes on scroll.
            config { connectionPool(ConnectionPool(24, 5, TimeUnit.MINUTES)) }
        }
        install(HttpTimeout) {
            // Byte-gap stays short; the whole-request budget is the image path's (long webtoon
            // strips on slow links). API calls set their own 20s per request.
            connectTimeoutMillis = 10_000L
            socketTimeoutMillis = 30_000L
            requestTimeoutMillis = 120_000L
        }
    }

    override fun observeUnmeteredNetwork(): Flow<Boolean> = flowOf(true)

    override fun createDiskCache(name: String, maxSizeBytes: Long): DiskCache? {
        ensureDirectories()
        return DiskCache.Builder()
            .directory("$cacheDirPath/$name".toPath())
            .maxSizeBytes(maxSizeBytes)
            .build()
    }

    override fun createHistoryStore(dbPath: String): HistoryStore = ReadingHistory(dbPath)

    override fun createSettingsStore(scope: CoroutineScope): SettingsStore =
        createFileSettingsStore("$dataDirPath/reader.preferences_pb", scope)
}

private object JvmServicesHolder {
    @Volatile
    private var instance: AppServices? = null

    fun get(context: PlatformContext): AppServices {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: AppServices(
                platform = JvmAppPlatform(),
                platformContext = context,
            ).also { instance = it }
        }
    }
}

internal val LocalDesktopWindowState = compositionLocalOf<WindowState?> { null }

@Composable
internal actual fun rememberAppServices(): AppServices {
    val platformContext = LocalPlatformContext.current
    return remember(platformContext) {
        JvmServicesHolder.get(platformContext)
    }
}

@Composable
internal actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    // Desktop handles Back via Escape key and UI controls.
}

@Composable
internal actual fun ReaderPlatformEffect(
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

@Composable
fun DesktopApp(
    windowState: WindowState,
    closeRequest: Int,
    onReadyToClose: () -> Unit,
) {
    val services = rememberAppServices()
    val scope = rememberCoroutineScope()
    var showCloseError by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }

    LaunchedEffect(closeRequest) {
        if (closeRequest > 0 && !closing) {
            closing = true
            val ok = services.flushActiveCheckpoint()
            if (ok) {
                services.prepareForClose()
                closing = false
                services.close()
                onReadyToClose()
            } else {
                closing = false
                showCloseError = true
            }
        }
    }

    CompositionLocalProvider(LocalDesktopWindowState provides windowState) {
        App()
        if (showCloseError) {
            MaterialTheme {
                AlertDialog(
                    onDismissRequest = { showCloseError = false },
                    title = { Text("Progress couldn't be saved") },
                    text = {
                        Text("Your latest reading checkpoint could not be written to disk.")
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                showCloseError = false
                                scope.launch {
                                    val ok = services.flushActiveCheckpoint()
                                    if (ok) {
                                        services.prepareForClose()
                                        services.close()
                                        onReadyToClose()
                                    } else {
                                        showCloseError = true
                                    }
                                }
                            },
                        ) {
                            Text("Retry")
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = {
                                showCloseError = false
                                if (services.shouldClearCacheOnClose()) {
                                    scope.launch {
                                        services.clearAutoCaches()
                                        services.close()
                                        onReadyToClose()
                                    }
                                } else {
                                    scope.launch {
                                        services.close()
                                        onReadyToClose()
                                    }
                                }
                            },
                        ) {
                            Text("Close without saving")
                        }
                    },
                )
            }
        }
    }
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
        val bytes = if (source.startsWith("http://") || source.startsWith("https://")) {
            val resp = httpClient?.get(source) ?: return@runCatching emptyList()
            if (resp.status.value !in 200..299) return@runCatching emptyList()
            resp.bodyAsBytes()
        } else {
            val file = File(source)
            if (!file.isFile) return@runCatching emptyList()
            file.readBytes()
        }
        if (bytes.isEmpty()) return@runCatching emptyList()
        // Skia's Codec decodes into a caller-sized bitmap and scales when the size differs, so a strip
        // wider than the reader's cap never has to materialise at source resolution.
        val data = org.jetbrains.skia.Data.makeFromBytes(bytes)
        val codec = org.jetbrains.skia.Codec.makeFromData(data)
        try {
            val origW = codec.width
            val origH = codec.height
            if (origW <= 0 || origH <= 0) return@runCatching emptyList()
            if (origH <= maxSingleHeightPx && currentRenderedWidthPx >= origW) {
                return@runCatching emptyList()
            }
            // 192 MB of RGBA source at 4 bytes/px; a bigger strip is rejected so the caller keeps its
            // scaled base image instead of blowing the RAM budget. Pixel-count form keeps this in Long.
            if (origW.toLong() * origH > 48L * 1024L * 1024L) return@runCatching emptyList()
            val effectiveTileHeight = maxOf(2048, ((origH + 24L - 1) / 24L).toInt())
            if (effectiveTileHeight > 8192) return@runCatching emptyList()
            val tileCount = ((origH.toLong() + effectiveTileHeight - 1) / effectiveTileHeight).coerceAtMost(24).toInt()
            val capW = minOf(origW, maxWidthPx * 2).coerceAtLeast(1)
            val scaledOrigH = (origH.toLong() * capW / origW).toInt().coerceAtLeast(1)
            // Not every codec supports arbitrary scaling; keep the original full-resolution decode
            // as the fallback (and for the common case where the cap does not bite).
            val capped = if (capW < origW) runCatching { decodeScaled(codec, capW, scaledOrigH) }.getOrElse { if (it is CancellationException) throw it else null } else null
            val drawSrc = capped ?: org.jetbrains.skia.Image.makeFromEncoded(bytes)
            val drawSrcW = drawSrc.width.toFloat()
            val drawSrcH = drawSrc.height.toFloat()
            try {
                val tiles = ArrayList<ImageBitmap>(tileCount)
                var y = 0
                var totalTileBytes = 0L
                while (y < origH && tiles.size < 24) {
                    currentCoroutineContext().ensureActive()
                    val tileH = minOf(effectiveTileHeight, origH - y)
                    val srcTop = y.toFloat() * drawSrcH / origH.toFloat()
                    val srcBottom = (y + tileH).toFloat() * drawSrcH / origH.toFloat()
                    val dstTop = (y.toLong() * scaledOrigH / origH).toInt()
                    val dstBottom = ((y + tileH).toLong() * scaledOrigH / origH).toInt()
                    val dstTileH = (dstBottom - dstTop).coerceAtLeast(1)
                    val tileBytes = capW.toLong() * dstTileH.toLong() * 4L
                    if (tileBytes > 32L * 1024L * 1024L) return@runCatching emptyList()
                    totalTileBytes += tileBytes
                    if (totalTileBytes > 4L * decodedTileCacheBudgetBytes()) return@runCatching emptyList()
                    val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(capW, dstTileH)
                    try {
                        surface.canvas.drawImageRect(
                            drawSrc,
                            org.jetbrains.skia.Rect.makeLTRB(0f, srcTop, drawSrcW, srcBottom),
                            org.jetbrains.skia.Rect.makeWH(capW.toFloat(), dstTileH.toFloat()),
                            null,
                            true,
                        )
                        surface.makeImageSnapshot().use { snap ->
                            tiles.add(snap.toComposeImageBitmap())
                        }
                    } finally {
                        surface.close()
                    }
                    y += tileH
                }
                tiles
            } finally {
                drawSrc.close()
            }
        } finally {
            codec.close()
            data.close()
        }
    }.fold(
        onSuccess = { it },
        // Cancellation is not a decode failure: let it unwind so a page that left the reader stops here.
        onFailure = { if (it is CancellationException) throw it else emptyList() },
    )
}

private fun decodeScaled(
    codec: org.jetbrains.skia.Codec,
    width: Int,
    height: Int,
): org.jetbrains.skia.Image {
    val bitmap = org.jetbrains.skia.Bitmap()
    bitmap.allocPixels(codec.imageInfo.withWidthHeight(width, height))
    return try {
        codec.readPixels(bitmap)
        bitmapToImage(bitmap)
    } catch (t: Throwable) {
        bitmap.close()
        throw t
    }
}

private fun bitmapToImage(bitmap: org.jetbrains.skia.Bitmap): org.jetbrains.skia.Image =
    org.jetbrains.skia.Image.makeFromBitmap(bitmap.setImmutable()).also { bitmap.close() }
