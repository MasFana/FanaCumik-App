package com.masfana.fanacumik.platform

import androidx.compose.runtime.Composable
import coil3.EventListener
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.annotation.ExperimentalCoilApi
import coil3.decode.DataSource
import coil3.disk.DiskCache
import coil3.getExtra
import coil3.memory.MemoryCache
import coil3.network.cachecontrol.CacheControlCacheStrategy
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.ImageResult
import coil3.request.SuccessResult
import com.masfana.fanacumik.cache.CacheManager
import com.masfana.fanacumik.cache.CacheSnapshot
import com.masfana.fanacumik.cache.LocalStorageBridge
import com.masfana.fanacumik.cache.OtherCacheCategory
import com.masfana.fanacumik.cache.createLocalStorageBridge
import com.masfana.fanacumik.data.CachePolicy
import com.masfana.fanacumik.data.DanglingPruneResult
import com.masfana.fanacumik.data.DnsConfig
import com.masfana.fanacumik.data.DnsSettings
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.HistoryStore
import com.masfana.fanacumik.data.ImageUrls
import com.masfana.fanacumik.data.MangaApi
import com.masfana.fanacumik.data.MangaRepository
import com.masfana.fanacumik.data.ManifestCacheStore
import com.masfana.fanacumik.data.SettingsStore
import com.masfana.fanacumik.reader.READER_PAGE_IMAGE_EXTRA
import com.masfana.fanacumik.reader.ReaderPreferences
import com.masfana.fanacumik.reader.ReaderSettings
import io.ktor.client.HttpClient
import io.ktor.http.Url
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal interface AppPlatform {
    val isAndroid: Boolean
    val isDesktop: Boolean get() = false
    val dataDirPath: String
    val cacheDirPath: String
    val defaultFullscreen: Boolean
    val defaultKeepScreenOn: Boolean

    fun ensureDirectories()
    fun createHttpClient(): HttpClient
    fun observeUnmeteredNetwork(): Flow<Boolean>
    fun observeMemoryTrim(): Flow<Unit> = emptyFlow()

    /** Null when the platform has no filesystem (web/wasm) — caches stay memory-only there. */
    fun createDiskCache(name: String, maxSizeBytes: Long): DiskCache?

    fun createHistoryStore(dbPath: String): HistoryStore

    fun createSettingsStore(scope: CoroutineScope): SettingsStore

    /** Web serves the API through a same-origin proxy to avoid CORS; native targets call it directly. */
    val apiOrigin: Url get() = Url("https://api.fmo.qzz.io/")

    /** Web rewrites remote image URLs onto its same-origin image proxy; native targets fetch directly. */
    fun imageProxyUrl(url: String): String = url

    /** False where the platform owns DNS (web): the DoH resolver only exists on OkHttp targets. */
    val supportsCustomDns: Boolean get() = true

    val memoryCacheMaxBytes: Long get() = AppServices.IMAGE_MEMORY_CACHE_MAX_BYTES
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
    private val budgetCheckMutex = Mutex()
    private var pendingBudgetCheckJob: Job? = null
    private var beforeCacheClear: (suspend () -> Unit)? = null

    private val coverRecordQueue = Channel<Pair<String, String>>(Channel.UNLIMITED)

    var activeFlushCheckpoint: (suspend () -> Boolean)? = null

    @Volatile
    private var currentSettings: ReaderSettings = ReaderSettings(
        fullscreen = platform.defaultFullscreen,
        keepScreenOn = platform.defaultKeepScreenOn,
    )

    val activeClearCacheOnClose: Boolean
        get() = currentSettings.clearCacheOnClose

    val metadataDiskCache: DiskCache? by lazy {
        platform.createDiskCache("metadata-v1", MangaRepository.METADATA_CACHE_MAX_BYTES)
    }

    val imageDiskCache: DiskCache? by lazy {
        platform.createDiskCache("images-v1", IMAGE_DISK_CACHE_MAX_BYTES)
    }

    val isUnmeteredNetwork: StateFlow<Boolean> = platform.observeUnmeteredNetwork()
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = !platform.isAndroid,
        )

    @OptIn(ExperimentalCoilApi::class)
    private val coilCacheStrategy = CacheControlCacheStrategy()

    @OptIn(ExperimentalCoilApi::class)
    val imageLoader: ImageLoader = ImageLoader.Builder(platformContext)
        .memoryCache {
            MemoryCache.Builder()
                .maxSizeBytes(platform.memoryCacheMaxBytes)
                .build()
        }
        .diskCache { imageDiskCache }
        .eventListener(
            object : EventListener() {
                override fun onSuccess(request: coil3.request.ImageRequest, result: SuccessResult) {
                    val isReaderPageImage = request.getExtra(READER_PAGE_IMAGE_EXTRA)
                    if (result.dataSource == DataSource.NETWORK && isAutoDiskCachingAllowed()) {
                        scheduleBudgetCheck(
                            if (isReaderPageImage) {
                                READER_PAGE_BUDGET_CHECK_DEBOUNCE_MS
                            } else {
                                BUDGET_CHECK_DEBOUNCE_MS
                            },
                        )
                    }
                    if (isReaderPageImage) return
                    if (!isAutoDiskCachingAllowed()) return
                    val dataStr = request.data.toString()
                    if (!dataStr.startsWith("http://") && !dataStr.startsWith("https://")) return
                    if (result.diskCacheKey != null || result.dataSource == DataSource.NETWORK || result.dataSource == DataSource.DISK) {
                        coverRecordQueue.trySend(dataStr to (result.diskCacheKey ?: dataStr))
                    }
                }
            },
        )
        .components {
            add(
                coil3.intercept.Interceptor { chain ->
                    val req = chain.request
                    val resultChain = if (req.diskCachePolicy.writeEnabled && !isAutoDiskCachingAllowed()) {
                        val dataStr = req.data.toString()
                        val isRemote = dataStr.startsWith("http://") || dataStr.startsWith("https://")
                        if (isRemote) {
                            chain.withRequest(
                                req.newBuilder().diskCachePolicy(coil3.request.CachePolicy.READ_ONLY).build(),
                            )
                        } else {
                            chain
                        }
                    } else {
                        chain
                    }
                    resultChain.proceed()
                },
            )
            add(
                KtorNetworkFetcherFactory(
                    httpClient = { httpClient },
                    cacheStrategy = { coilCacheStrategy },
                ),
            )
        }
        .build()

    val history: HistoryStore = platform.createHistoryStore(
        dbPath = "${platform.dataDirPath}/history.db",
    )
    val manifestStore: ManifestCacheStore = history as ManifestCacheStore

    val repository: MangaRepository = MangaRepository(
        api = api,
        metadataDiskCache = metadataDiskCache,
        scope = scope,
        shouldDiskCache = { isAutoDiskCachingAllowed() },
        localChapterPages = { source, mangaId, chapterId -> cacheManager.readLocalChapterPages(source, mangaId, chapterId) },
        onDiskEntryWritten = { key, bytes, label ->
            cacheManager.recordMetadataCached(key = key, bytes = bytes, label = label)
            scheduleBudgetCheck()
        },
        onDiskEntryRemoved = { key ->
            cacheManager.removeMetadataRecord(key)
        },
        onSeriesDetailsLoaded = { source, details ->
            // Fire-and-forget like the chapter path below: opening a series must not await an upsert
            // per chapter.
            scope.launch { cacheManager.syncSeriesManifest(source, details) }
        },
        onChapterPagesLoaded = { source, chapterId, pages ->
            // Fire-and-forget so chapter open does not await manifest IO; forced (403/404)
            // recovery still awaits its own sync via the view model's syncChapterManifestIfFresh.
            scope.launch {
                manifestStore.getChapterManifest(source, chapterId)?.let { ch ->
                    cacheManager.syncChapterManifest(
                        sourceId = source,
                        mangaId = ch.mangaId,
                        chapterId = chapterId,
                        chapterTitle = ch.chapterTitle,
                        chapterNumber = ch.chapterNumber,
                        pageUrls = pages.pages,
                    )
                }
            }
        },
    )

    internal val localStorageBridge: LocalStorageBridge =
        createLocalStorageBridge(platform.dataDirPath, platform.cacheDirPath)

    val cacheManager: CacheManager = CacheManager(
        bridge = localStorageBridge,
        manifestStore = manifestStore,
        scope = scope,
        imageDiskCacheProvider = { imageDiskCache },
        memoryCacheProvider = { imageLoader.memoryCache },
        metadataDiskCacheProvider = { metadataDiskCache },
        repositoryProvider = { repository },
        httpClient = httpClient,
        onChapterDownloaded = { chapter ->
            // A saved chapter is worth resuming, so History lists it at that chapter until it is read;
            // an existing checkpoint is the user's real position and stays untouched.
            if (history.latestForManga(chapter.sourceId, chapter.mangaId) == null) {
                history.upsertCheckpoint(
                    HistoryCheckpoint(
                        sourceId = chapter.sourceId,
                        mangaId = chapter.mangaId,
                        chapterId = chapter.chapterId,
                        mangaTitle = chapter.mangaTitle,
                        chapterTitle = chapter.chapterTitle,
                        pageIndex = 0,
                        pageCount = chapter.totalPages,
                        offsetFraction = 0f,
                        completed = false,
                        updatedAtMs = chapter.updatedAtMs,
                        coverUrl = chapter.coverUrl,
                        chapterNumber = chapter.chapterNumber,
                    ),
                )
            }
        },
    )

    val preferences: ReaderPreferences = ReaderPreferences(
        store = platform.createSettingsStore(scope),
        defaultFullscreen = platform.defaultFullscreen,
        defaultKeepScreenOn = platform.defaultKeepScreenOn,
    )

    init {
        scope.launch(ioDispatcher) { drainCoverRecords() }
        scope.launchEnsureDirs()
        scope.launch {
            var previousMaxMb: Int? = null
            preferences.settings.collect { loaded ->
                currentSettings = loaded
                DnsConfig.update(
                    DnsSettings(
                        enabled = loaded.dnsEnabled,
                        provider = loaded.dnsProvider,
                        customEndpoints = loaded.dnsCustomEndpoints,
                    ),
                )
                val prev = previousMaxMb
                previousMaxMb = loaded.maxCacheSizeMb
                if (prev == null || loaded.maxCacheSizeMb < prev) {
                    scope.launch { enforceCacheBudget() }
                }
            }
        }
        scope.launch(ioDispatcher) {
            // Once per launch, behind the first requests: give them the dispatcher and the disk first.
            delay(INITIAL_MAINTENANCE_DELAY_MS)
            cacheManager.warmLocalIndex()
            cacheManager.pruneDanglingData()
            enforceCacheBudget()
        }
    }

    fun isAutoDiskCachingAllowed(): Boolean = currentSettings.cacheEnabled

    fun shouldClearCacheOnClose(): Boolean = currentSettings.clearCacheOnClose

    fun setCachePolicyState(
        cacheEnabled: Boolean,
        maxCacheSizeMb: Int,
        clearCacheOnClose: Boolean,
    ) {
        val clampedMb = maxCacheSizeMb.coerceIn(
            ReaderSettings.MAX_CACHE_SIZE_MIN_MB,
            ReaderSettings.MAX_CACHE_SIZE_MAX_MB,
        )
        val prevMb = currentSettings.maxCacheSizeMb
        currentSettings = currentSettings.copy(
            cacheEnabled = cacheEnabled,
            maxCacheSizeMb = clampedMb,
            clearCacheOnClose = clearCacheOnClose,
        )
        if (clampedMb < prevMb) {
            scope.launch { enforceCacheBudget() }
        }
    }

    fun lookupImageDiskSizeBytes(diskKey: String): Long? =
        runCatching {
            val disk = imageDiskCache ?: return@runCatching null
            disk.openSnapshot(diskKey)?.use { snap ->
                disk.fileSystem.metadataOrNull(snap.data)?.size ?: 0L
            }
        }.getOrNull()

    fun scheduleBudgetCheck(debounceMs: Long = BUDGET_CHECK_DEBOUNCE_MS) {
        scope.launch {
            budgetCheckMutex.withLock {
                if (pendingBudgetCheckJob?.isActive == true) return@withLock
                pendingBudgetCheckJob = scope.launch(ioDispatcher) {
                    delay(debounceMs)
                    enforceCacheBudget()
                }
            }
        }
    }

    fun registerBeforeCacheClear(handler: (suspend () -> Unit)?) {
        beforeCacheClear = handler
    }

    suspend fun combinedCacheSizeBytes(): Long = withContext(ioDispatcher) {
        cacheMutex.withLock {
            cacheManager.totalCacheBytes()
        }
    }

    suspend fun inspectCacheSnapshot(): CacheSnapshot =
        cacheManager.inspectSnapshot(currentSettings.maxCacheSizeMb.toLong() * 1024L * 1024L)

    suspend fun pruneDanglingData(): DanglingPruneResult = withContext(ioDispatcher) {
        cacheMutex.withLock {
            cacheManager.pruneDanglingData()
        }
    }

    suspend fun enforceCacheBudget() {
        withContext(ioDispatcher) {
            cacheMutex.withLock {
                cacheManager.enforceAutoCacheBudget(
                    currentSettings.maxCacheSizeMb.toLong() * 1024L * 1024L,
                )
            }
        }
    }

    suspend fun clearCaches(): Result<Unit> = clearAutoCaches()

    suspend fun clearAutoCaches(): Result<Unit> = withContext(ioDispatcher) {
        cacheMutex.withLock {
            runCatching {
                beforeCacheClear?.invoke()
                cacheManager.clearAutoCachesOnly()
            }
        }
    }

    suspend fun clearLocalChapters(): Result<Unit> = withContext(ioDispatcher) {
        cacheMutex.withLock {
            runCatching {
                cacheManager.clearLocalChaptersOnly()
            }
        }
    }

    suspend fun clearAllCaches(): Result<Unit> = withContext(ioDispatcher) {
        cacheMutex.withLock {
            runCatching {
                beforeCacheClear?.invoke()
                cacheManager.clearEverything()
            }
        }
    }

    suspend fun flushActiveCheckpoint(): Boolean {
        val handler = activeFlushCheckpoint ?: return true
        return handler()
    }

    suspend fun prepareForClose() {
        runCatching { flushActiveCheckpoint() }
        if (currentSettings.clearCacheOnClose) {
            clearAutoCaches()
        }
    }

    suspend fun handleAppClose() {
        prepareForClose()
        close()
    }

    fun clearMemoryAndIndexOnWebHide() {
        if (currentSettings.clearCacheOnClose) {
            runCatching { imageLoader.memoryCache?.clear() }
            scope.launch { clearAutoCaches() }
        }
    }

    suspend fun close() {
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

    private suspend fun drainCoverRecords() {
        while (true) {
            val batch = ArrayList<Pair<String, String>>(COVER_RECORD_BATCH_MAX_SIZE)
            batch.add(coverRecordQueue.receive())
            withTimeoutOrNull(COVER_RECORD_BATCH_WINDOW_MS) {
                while (batch.size < COVER_RECORD_BATCH_MAX_SIZE) {
                    batch.add(coverRecordQueue.receive())
                }
            }
            for ((url, diskKey) in batch) {
                val bytes = lookupImageDiskSizeBytes(diskKey) ?: continue
                cacheManager.recordOtherImageCached(
                    url = url,
                    diskKey = diskKey,
                    bytes = bytes,
                    category = OtherCacheCategory.COVER,
                )
            }
        }
    }

    companion object {
        const val IMAGE_MEMORY_CACHE_MAX_BYTES: Long = 48L * 1024L * 1024L
        // Coil's hard cap only, and it must stay at the largest budget the settings allow so it can
        // never contradict the user's choice: the ledger enforces the chosen budget.
        const val IMAGE_DISK_CACHE_MAX_BYTES: Long =
            ReaderSettings.MAX_CACHE_SIZE_MAX_MB.toLong() * 1024L * 1024L
        private const val INITIAL_MAINTENANCE_DELAY_MS: Long = 2000L
        private const val BUDGET_CHECK_DEBOUNCE_MS: Long = 2000L
        private const val READER_PAGE_BUDGET_CHECK_DEBOUNCE_MS: Long = 5_000L
        private const val COVER_RECORD_BATCH_WINDOW_MS: Long = 500L
        private const val COVER_RECORD_BATCH_MAX_SIZE: Int = 128
    }
}
@Composable
internal expect fun rememberAppServices(): AppServices
