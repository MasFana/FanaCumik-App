package com.masfana.fanacumik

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
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import coil3.PlatformContext
import coil3.compose.LocalPlatformContext
import coil3.disk.DiskCache
import kotlinx.coroutines.CoroutineScope
import okio.Path.Companion.toPath
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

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
        engine { dns = CustomDns }
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000L
            socketTimeoutMillis = 30_000L
            requestTimeoutMillis = 30_000L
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
                                    services.close()
                                    onReadyToClose()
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

internal actual suspend fun decodeHdWebtoonTiles(
    source: String,
    maxWidthPx: Int,
    currentRenderedWidthPx: Int,
    maxSingleHeightPx: Int,
    httpClient: HttpClient?,
): List<ImageBitmap> = withContext(Dispatchers.IO) {
    runCatching {
        val bytes = if (source.startsWith("http://") || source.startsWith("https://")) {
            httpClient?.get(source)?.bodyAsBytes() ?: return@runCatching emptyList()
        } else {
            val file = File(source)
            if (!file.isFile) return@runCatching emptyList()
            file.readBytes()
        }
        if (bytes.isEmpty()) return@runCatching emptyList()
        val skiaImg = org.jetbrains.skia.Image.makeFromEncoded(bytes)
        try {
            val origW = skiaImg.width
            val origH = skiaImg.height
            if (origW <= 0 || origH <= 0) return@runCatching emptyList()
            if (origH <= maxSingleHeightPx && currentRenderedWidthPx >= origW) {
                return@runCatching emptyList()
            }
            val effectiveTileHeight = maxOf(2048, (origH + 24 - 1) / 24)
            if (effectiveTileHeight > 8192) return@runCatching emptyList()
            val tileCount = ((origH + effectiveTileHeight - 1) / effectiveTileHeight).coerceAtMost(24)
            val tiles = ArrayList<ImageBitmap>(tileCount)
            var y = 0
            while (y < origH && tiles.size < 24) {
                val tileH = minOf(effectiveTileHeight, origH - y)
                val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(origW, tileH)
                try {
                    surface.canvas.drawImageRect(
                        skiaImg,
                        org.jetbrains.skia.Rect.makeLTRB(0f, y.toFloat(), origW.toFloat(), (y + tileH).toFloat()),
                        org.jetbrains.skia.Rect.makeWH(origW.toFloat(), tileH.toFloat()),
                        org.jetbrains.skia.SamplingMode.DEFAULT,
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
            skiaImg.close()
        }
    }.getOrDefault(emptyList())
}
