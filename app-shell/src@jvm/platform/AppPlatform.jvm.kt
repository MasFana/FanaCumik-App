package com.masfana.fanacumik.platform

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.WindowState
import coil3.PlatformContext
import coil3.compose.LocalPlatformContext
import coil3.disk.DiskCache
import com.masfana.fanacumik.app.App
import com.masfana.fanacumik.data.HistoryStore
import com.masfana.fanacumik.data.SettingsStore
import com.masfana.fanacumik.data.createReadingHistoryStore
import com.masfana.fanacumik.data.createSettingsStore
import io.ktor.client.HttpClient
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import okio.Path.Companion.toPath

private class JvmAppPlatform : AppPlatform {
    override val isAndroid: Boolean = false
    override val isDesktop: Boolean = true
    private val baseDir = File(System.getProperty("user.home"), ".fana-cumik")
    override val dataDirPath: String = File(baseDir, "data").absolutePath
    override val cacheDirPath: String = File(baseDir, "cache").absolutePath
    override val defaultFullscreen: Boolean = false
    override val defaultKeepScreenOn: Boolean = false
    // A quarter of the heap, never above the old fixed cap: a low-RAM machine gets a smaller bitmap cache.
    override val memoryCacheMaxBytes: Long =
        (Runtime.getRuntime().maxMemory() / 4).coerceAtMost(128L * 1024L * 1024L)

    override fun ensureDirectories() {
        File(dataDirPath).mkdirs()
        File(cacheDirPath).mkdirs()
    }

    override fun createHttpClient(): HttpClient = createAppHttpClient()

    override fun observeUnmeteredNetwork(): Flow<Boolean> = flowOf(true)

    override fun createDiskCache(name: String, maxSizeBytes: Long): DiskCache? {
        ensureDirectories()
        return DiskCache.Builder()
            .directory("$cacheDirPath/$name".toPath())
            .maxSizeBytes(maxSizeBytes)
            .build()
    }

    override fun createHistoryStore(dbPath: String): HistoryStore = createReadingHistoryStore(dbPath)
    override fun createSettingsStore(scope: CoroutineScope): SettingsStore =
        createSettingsStore(dataDirPath, scope)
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

@Composable
internal actual fun rememberAppServices(): AppServices {
    val platformContext = LocalPlatformContext.current
    return remember(platformContext) {
        JvmServicesHolder.get(platformContext)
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
