package com.masfana.fanacumik

import androidx.compose.runtime.Composable
import coil3.ImageLoader
import coil3.request.ImageResult
import coil3.PlatformContext
import coil3.annotation.ExperimentalCoilApi
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.cachecontrol.CacheControlCacheStrategy
import coil3.network.ktor3.KtorNetworkFetcherFactory
import io.ktor.client.HttpClient
import io.ktor.http.Url
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class MangaKey(
    val sourceId: String,
    val mangaId: String,
)

internal interface AppPlatform {
    val isAndroid: Boolean
    val dataDirPath: String
    val cacheDirPath: String
    val defaultFullscreen: Boolean
    val defaultKeepScreenOn: Boolean

    fun ensureDirectories()
    fun createHttpClient(): HttpClient
    fun observeUnmeteredNetwork(): Flow<Boolean>

    /** Null when the platform has no filesystem (web/wasm) — caches stay memory-only there. */
    fun createDiskCache(name: String, maxSizeBytes: Long): DiskCache?

    fun createHistoryStore(dbPath: String): HistoryStore

    fun createSettingsStore(scope: CoroutineScope): SettingsStore

    /** Web serves the API through a same-origin proxy to avoid CORS; native targets call it directly. */
    val apiOrigin: Url get() = Url("https://api.fmo.qzz.io/")

    /** Web rewrites remote image URLs onto its same-origin image proxy; native targets fetch directly. */
    fun imageProxyUrl(url: String): String = url
}

internal class AppServices(
    val platform: AppPlatform,
    platformContext: PlatformContext,
) {
    init {
        ImageUrls.install(platform::imageProxyUrl)
    }

    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val httpClient: HttpClient = platform.createHttpClient()
    val api: MangaApi = MangaApi(httpClient, origin = platform.apiOrigin)

    private val cacheMutex = Mutex()
    private var beforeCacheClear: (suspend () -> Unit)? = null

    var activeFlushCheckpoint: (suspend () -> Boolean)? = null

    val metadataDiskCache: DiskCache? by lazy {
        platform.createDiskCache("metadata-v1", MangaRepository.METADATA_CACHE_MAX_BYTES)
    }

    val imageDiskCache: DiskCache? by lazy {
        platform.createDiskCache("images-v1", IMAGE_DISK_CACHE_MAX_BYTES)
    }

    @OptIn(ExperimentalCoilApi::class)
    val imageLoader: ImageLoader = ImageLoader.Builder(platformContext)
        .memoryCache {
            MemoryCache.Builder()
                .maxSizeBytes(IMAGE_MEMORY_CACHE_MAX_BYTES)
                .build()
        }
        .diskCache { imageDiskCache }
        .components {
            add(
                KtorNetworkFetcherFactory(
                    httpClient = { httpClient },
                    cacheStrategy = { CacheControlCacheStrategy() },
                ),
            )
        }
        .build()

    val repository: MangaRepository = MangaRepository(
        api = api,
        metadataDiskCache = metadataDiskCache,
        scope = scope,
    )

    val preferences: ReaderPreferences = ReaderPreferences(
        store = platform.createSettingsStore(scope),
        defaultFullscreen = platform.defaultFullscreen,
        defaultKeepScreenOn = platform.defaultKeepScreenOn,
    )

    val history: HistoryStore = platform.createHistoryStore(
        dbPath = "${platform.dataDirPath}/history.db",
    )

    val isUnmeteredNetwork: StateFlow<Boolean> = platform.observeUnmeteredNetwork()
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = !platform.isAndroid,
        )

    init {
        scope.launchEnsureDirs()
    }

    fun registerBeforeCacheClear(handler: (suspend () -> Unit)?) {
        beforeCacheClear = handler
    }

    suspend fun combinedCacheSizeBytes(): Long = withContext(ioDispatcher) {
        cacheMutex.withLock {
            val meta = repository.diskCacheSizeBytes()
            val img = runCatching { imageDiskCache?.size ?: 0L }.getOrDefault(0L)
            meta + img
        }
    }

    suspend fun clearCaches(): Result<Unit> = withContext(ioDispatcher) {
        cacheMutex.withLock {
            runCatching {
                beforeCacheClear?.invoke()
                repository.clearAll()
                imageLoader.memoryCache?.clear()
                imageDiskCache?.clear()
                Unit
            }
        }
    }

    suspend fun flushActiveCheckpoint(): Boolean {
        val handler = activeFlushCheckpoint ?: return true
        return handler()
    }

    fun close() {

        runCatching { history.close() }
        runCatching { imageLoader.shutdown() }
        runCatching { metadataDiskCache?.shutdown() }
        runCatching { imageDiskCache?.shutdown() }
        runCatching { httpClient.close() }
        scope.cancel()
    }

    private fun CoroutineScope.launchEnsureDirs() {
        launch(ioDispatcher) {
            runCatching { platform.ensureDirectories() }
        }
    }

    companion object {
        const val IMAGE_MEMORY_CACHE_MAX_BYTES: Long = 48L * 1024L * 1024L
        const val IMAGE_DISK_CACHE_MAX_BYTES: Long = 512L * 1024L * 1024L
    }
}
@Composable
internal expect fun rememberAppServices(): AppServices

@Composable
internal expect fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit)

@Composable
internal expect fun ReaderPlatformEffect(
    fullscreen: Boolean,
    keepScreenOn: Boolean,
)
