package com.masfana.fanacumik.vm

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.PlatformContext
import com.masfana.fanacumik.cache.CacheManager
import com.masfana.fanacumik.cache.CacheSnapshot
import com.masfana.fanacumik.cache.CachedChapterGroup
import com.masfana.fanacumik.cache.CachedImageEntry
import com.masfana.fanacumik.cache.CachedOtherEntry
import com.masfana.fanacumik.cache.CachedSeriesGroup
import com.masfana.fanacumik.cache.ChapterDownloadKey
import com.masfana.fanacumik.cache.ChapterDownloadProgress
import com.masfana.fanacumik.cache.OtherCacheCategory
import com.masfana.fanacumik.catalog.formatChapterNumber
import com.masfana.fanacumik.data.ApiException
import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.ChapterPages
import com.masfana.fanacumik.data.DnsProvider
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.Manga
import com.masfana.fanacumik.data.MangaChapterMetaUpdate
import com.masfana.fanacumik.data.MangaDetails
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.data.RepoResult
import com.masfana.fanacumik.data.Source
import com.masfana.fanacumik.data.isValidHttpsImageUrl
import com.masfana.fanacumik.data.latestCheckpoint
import com.masfana.fanacumik.platform.AppServices
import com.masfana.fanacumik.platform.currentTimeMillis
import com.masfana.fanacumik.reader.ImageScaleType
import com.masfana.fanacumik.reader.ImageTargetSize
import com.masfana.fanacumik.reader.PageImageState
import com.masfana.fanacumik.reader.ReaderChapterSegment
import com.masfana.fanacumik.reader.ReaderImageController
import com.masfana.fanacumik.reader.ReaderImageKey
import com.masfana.fanacumik.reader.ReaderMode
import com.masfana.fanacumik.reader.ReaderPageSlot
import com.masfana.fanacumik.reader.ReaderSettings
import com.masfana.fanacumik.reader.SegmentContent
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface AppRoute {
    data object Sources : AppRoute
    data class Browse(val sourceId: String) : AppRoute
    data object History : AppRoute
    data class Details(val mangaKey: MangaKey) : AppRoute
    data class Reader(val mangaKey: MangaKey) : AppRoute
    data object CacheManager : AppRoute
}

internal fun chapterHeroKey(sourceId: String, mangaId: String, chapterId: String): String =
    "chapter_title|$sourceId|$mangaId|$chapterId"

// Local reads finish in a few ms; hold spinner briefly so pull gesture visibly completes.
private const val MIN_REFRESH_SPINNER_MS = 350L
private const val HISTORY_PULL_COOLDOWN_MS = 60_000L
private const val HISTORY_PASSIVE_SYNC_TTL_MS = 3_600_000L
private const val RATE_LIMIT_COOLDOWN_MS = 60_000L

internal fun reconcileWebtoonSegments(
    segments: List<ReaderChapterSegment>,
    freshChapters: List<Chapter>,
): List<ReaderChapterSegment> {
    if (segments.isEmpty()) return emptyList()
    val indexById = HashMap<String, Int>(freshChapters.size)
    freshChapters.forEachIndexed { idx, ch -> indexById[ch.id] = idx }
    return segments.mapNotNull { seg ->
        val newIdx = indexById[seg.chapter.id] ?: return@mapNotNull null
        val fresh = freshChapters[newIdx]
        if (seg.chapterIndex == newIdx && seg.chapter == fresh) seg else seg.copy(chapterIndex = newIdx, chapter = fresh)
    }
}
internal fun deduplicateChapters(chapters: List<Chapter>): List<Chapter> {
    if (chapters.size <= 1) return chapters
    val seenIds = HashSet<String>(chapters.size)
    return chapters.filter { seenIds.add(it.id) }
}

@Immutable
internal data class DetailsPrimaryAction(
    val label: String,
    val chapter: Chapter,
    val isReread: Boolean,
)

private fun formatChapterBadge(chapter: Chapter): String =
    when {
        chapter.number > 0.0 -> "Ch. ${formatChapterNumber(chapter.number)}"
        chapter.title.isNotBlank() -> chapter.title.trim().take(18)
        else -> "chapter"
    }

internal fun resolveDetailsPrimaryAction(
    chapters: List<Chapter>,
    historyByChapterId: Map<String, HistoryCheckpoint>,
    latestForManga: HistoryCheckpoint?,
): Pair<DetailsPrimaryAction?, String?> {
    if (chapters.isEmpty()) return null to null
    if (latestForManga == null) {
        return DetailsPrimaryAction("Read first chapter", chapters.last(), isReread = false) to null
    }
    val idx = chapters.indexOfFirst { it.id == latestForManga.chapterId }
    if (idx < 0) {
        return DetailsPrimaryAction("Read first chapter", chapters.last(), isReread = false) to "Saved chapter is no longer available"
    }
    val currentChapter = chapters[idx]
    if (!latestForManga.completed) {
        return DetailsPrimaryAction("Resume ${formatChapterBadge(currentChapter)}", currentChapter, isReread = false) to null
    }
    val newerNeighbor = chapters.getOrNull(idx - 1)
    val isEligibleNext = newerNeighbor != null &&
        newerNeighbor.number > currentChapter.number &&
        historyByChapterId[newerNeighbor.id]?.completed != true
    return if (isEligibleNext) {
        DetailsPrimaryAction("Read next chapter", newerNeighbor, isReread = false) to null
    } else {
        DetailsPrimaryAction("Read again", currentChapter, isReread = true) to null
    }
}

/**
 * One list-load phase per screen, so a screen cannot report two loads at once. Starting a newer
 * load supersedes the older one, which is what the paging generations already enforce on results.
 */
internal enum class LoadPhase {
    IDLE,
    INITIAL,
    REFRESHING,
    APPENDING,
    LOADING_MORE,
}

@Immutable
internal data class BrowseUiState(
    val sources: List<Source> = emptyList(),
    val sourcesLoading: Boolean = true,
    val sourcesError: String? = null,
    val selectedSourceId: String? = null,
    val searchQuery: String = "",
    val searchExpanded: Boolean = false,
    val items: List<Manga> = emptyList(),
    val nextPage: Int = 1,
    val hasMore: Boolean = true,
    val phase: LoadPhase = LoadPhase.IDLE,
    val initialError: String? = null,
    val appendError: String? = null,
    val latestHistory: HistoryCheckpoint? = null,
) {
    val isInitialLoading: Boolean get() = phase == LoadPhase.INITIAL
    val isRefreshing: Boolean get() = phase == LoadPhase.REFRESHING
    val isAppending: Boolean get() = phase == LoadPhase.APPENDING
}

@Immutable
internal data class DetailsUiState(
    val mangaKey: MangaKey? = null,
    val seedTitle: String = "",
    val seedCover: String = "",
    val details: MangaDetails? = null,
    val chapters: List<Chapter> = emptyList(),
    val historyByChapterId: Map<String, HistoryCheckpoint> = emptyMap(),
    val latestForManga: HistoryCheckpoint? = null,
    val primaryAction: DetailsPrimaryAction? = null,
    val unavailableNotice: String? = null,
    val phase: LoadPhase = LoadPhase.IDLE,
    val isStaleSavedData: Boolean = false,
    val error: String? = null,
    val selection: ChapterSelection = ChapterSelection.None,
) {
    val isLoading: Boolean get() = phase == LoadPhase.INITIAL
    val isRefreshing: Boolean get() = phase == LoadPhase.REFRESHING
    val selectingChapters: Boolean get() = selection is ChapterSelection.Active
    val selectedChapterIds: Set<String>
        get() = (selection as? ChapterSelection.Active)?.ids ?: emptySet()
}

/** Chapter multi-select in a series. [Active] with an empty set is a normal "select mode" entry. */
internal sealed interface ChapterSelection {
    data object None : ChapterSelection
    data class Active(val ids: Set<String>) : ChapterSelection
}

@Immutable
internal data class HistoryUiState(
    val items: List<HistoryCheckpoint> = emptyList(),
    val searchQuery: String = "",
    val searchExpanded: Boolean = false,
    val phase: LoadPhase = LoadPhase.IDLE,
    val isSyncingChapters: Boolean = false,
    val hasMore: Boolean = true,
    val error: String? = null,
) {
    val isLoading: Boolean get() = phase == LoadPhase.INITIAL
    val isRefreshing: Boolean get() = phase == LoadPhase.REFRESHING
    val isLoadingMore: Boolean get() = phase == LoadPhase.LOADING_MORE
}

internal enum class AutoNextStatus {
    IDLE,
    LOADING,
    FAILED,
}

/** Pending scroll restore for the reader. The generation makes each request a distinct key. */
internal data class RestoreRequest(
    val generation: Long,
    val pageIndex: Int,
    val offsetFraction: Float,
    val isRereadPending: Boolean,
)

/** Chapter body lifecycle. [Loading] may carry the pages still on screen during a reload. */
internal sealed interface ChapterContent {
    data object Idle : ChapterContent
    data class Loading(val previousPages: List<String> = emptyList()) : ChapterContent
    data class Ready(val pages: List<String>, val isStale: Boolean = false) : ChapterContent
    data class Empty(val isStale: Boolean = false) : ChapterContent
    data class Failed(val message: String) : ChapterContent
}

@Immutable
internal data class ReaderUiState(
    val mangaKey: MangaKey? = null,
    val mangaTitle: String = "",
    val coverUrl: String = "",
    val chapters: List<Chapter> = emptyList(),
    val currentChapterIndex: Int = -1,
    val hasAuthoritativeChapterList: Boolean = true,
    val mode: ReaderMode = ReaderMode.WEBTOON,
    val content: ChapterContent = ChapterContent.Idle,
    val currentPageIndex: Int = 0,
    val zoomActive: Boolean = false,
    val chromeVisible: Boolean = true,
    val autoScrollPlaying: Boolean = false,
    val chapterEndReached: Boolean = false,
    val autoNextStatus: AutoNextStatus = AutoNextStatus.IDLE,
    val autoNextError: String? = null,
    val restore: RestoreRequest? = null,
    val saveWarning: String? = null,
    val heroOriginKey: String? = null,
    val showChaptersOverlay: Boolean = false,
    val historyByChapterId: Map<String, HistoryCheckpoint> = emptyMap(),
    val webtoonSegments: List<ReaderChapterSegment> = emptyList(),
) {
    /** Pages currently renderable: the loaded body, or the previous body during a reload. */
    val pages: List<String>
        get() = when (val c = content) {
            is ChapterContent.Ready -> c.pages
            is ChapterContent.Loading -> c.previousPages
            else -> emptyList()
        }
    val isLoadingManifest: Boolean get() = content is ChapterContent.Loading
    val isStaleManifest: Boolean
        get() = when (val c = content) {
            is ChapterContent.Ready -> c.isStale
            is ChapterContent.Empty -> c.isStale
            else -> false
        }
    val manifestError: String? get() = (content as? ChapterContent.Failed)?.message
    /** Builds the next restore request, keeping the generation strictly increasing. */
    fun nextRestore(pageIndex: Int, offsetFraction: Float, isRereadPending: Boolean) = RestoreRequest(
        generation = (restore?.generation ?: 0L) + 1L,
        pageIndex = pageIndex,
        offsetFraction = offsetFraction,
        isRereadPending = isRereadPending,
    )
    val currentChapter: Chapter? get() = chapters.getOrNull(currentChapterIndex)
    val previousChapter: Chapter? get() = chapters.getOrNull(currentChapterIndex + 1)
    val nextChapter: Chapter? get() = chapters.getOrNull(currentChapterIndex - 1)
    val canManualPrevious: Boolean get() = previousChapter != null
    val canManualNext: Boolean get() = nextChapter != null
    val strictNewerIncompleteNext: Chapter?
        get() {
            val cur = currentChapter ?: return null
            val next = nextChapter ?: return null
            if (next.number <= cur.number) return null
            if (historyByChapterId[next.id]?.completed == true) return null
            return next
        }
}

internal data class SettingsSheetUiState(
    val open: Boolean = false,
    val showPerMangaMode: Boolean = false,
    val cacheSizeBytes: Long? = null,
    val cacheFeedback: String? = null,
    val clearingCache: Boolean = false,
)

internal data class CacheManagerUiState(
    val isLoading: Boolean = false,
    val snapshot: CacheSnapshot? = null,
    val workingKey: String? = null,
    val feedback: String? = null,
)

internal class MangaAppViewModel(
    private val services: AppServices,
    platformContext: PlatformContext,
    private val clockMs: () -> Long = { currentTimeMillis() },
) : ViewModel() {
    @Volatile
    private var webtoonFlatSlotMeta: List<Pair<Chapter, Int>> = emptyList()
    @Volatile
    private var webtoonChapterPageCounts: Map<String, Int> = emptyMap()
    @Volatile
    private var cachedWebtoonSegmentsRef: List<ReaderChapterSegment>? = null
    @Volatile
    private var cachedWebtoonSingleChapterId: String? = null
    @Volatile
    private var cachedWebtoonSinglePagesRef: List<String>? = null

    private var imagePlanSequence = 0L
    val imageController = ReaderImageController(
        imageLoader = services.imageLoader,
        platformContext = platformContext,
        scope = viewModelScope,
        localPagePathResolver = { chapterId, pageIndex ->
            val readerState = _reader.value
            val sourceId = readerState.mangaKey?.sourceId ?: return@ReaderImageController null
            if (chapterId.startsWith("webtoon:")) {
                val (ch, realIdx) = webtoonFlatSlotMeta.getOrNull(pageIndex) ?: return@ReaderImageController null
                services.cacheManager.resolveLocalPagePath(sourceId, ch.id, realIdx)
            } else {
                services.cacheManager.resolveLocalPagePath(sourceId, chapterId, pageIndex)
            }
        },
        onPageImageCached = { chapterId, pageIndex, url, diskKey, bytes, widthPx, heightPx ->
            val readerState = _reader.value
            val key = readerState.mangaKey ?: return@ReaderImageController
            val resolvedChapter: Chapter?
            val resolvedPageIndex: Int
            val resolvedTotalPages: Int
            if (chapterId.startsWith("webtoon:")) {
                val meta = webtoonFlatSlotMeta.getOrNull(pageIndex) ?: return@ReaderImageController
                resolvedChapter = meta.first
                resolvedPageIndex = meta.second
                resolvedTotalPages = webtoonChapterPageCounts[resolvedChapter.id]
                    ?: readerState.webtoonSegments.firstOrNull { it.chapter.id == resolvedChapter.id }?.pages?.size
                    ?: 0
            } else {
                resolvedChapter = readerState.chapters.firstOrNull { it.id == chapterId }
                    ?: readerState.currentChapter?.takeIf { it.id == chapterId }
                resolvedPageIndex = pageIndex
                resolvedTotalPages = if (readerState.currentChapter?.id == chapterId) {
                    readerState.pages.size
                } else {
                    readerState.webtoonSegments.firstOrNull { it.chapter.id == chapterId }?.pages?.size ?: 0
                }
            }
            if (resolvedChapter != null) {
                services.cacheManager.recordReaderPageCached(
                    sourceId = key.sourceId,
                    mangaId = key.mangaId,
                    mangaTitle = readerState.mangaTitle,
                    coverUrl = readerState.coverUrl,
                    chapterId = resolvedChapter.id,
                    chapterTitle = resolvedChapter.title,
                    chapterNumber = resolvedChapter.number,
                    totalPages = resolvedTotalPages,
                    pageIndex = resolvedPageIndex,
                    url = url,
                    diskKey = diskKey,
                    bytes = bytes,
                    widthPx = widthPx,
                    heightPx = heightPx,
                )
            }
        },
        diskSizeLookup = { diskKey ->
            runCatching {
                services.imageDiskCache?.openSnapshot(diskKey)?.use { snap ->
                    services.imageDiskCache?.fileSystem?.metadataOrNull(snap.data)?.size
                }
            }.getOrNull()
        },
        httpClient = services.httpClient,
    )

    private val _backStack = MutableStateFlow<List<AppRoute>>(listOf(AppRoute.Sources))
    val backStack: StateFlow<List<AppRoute>> = _backStack.asStateFlow()

    private val _browse = MutableStateFlow(BrowseUiState())
    val browse: StateFlow<BrowseUiState> = _browse.asStateFlow()

    private val _details = MutableStateFlow(DetailsUiState())
    val details: StateFlow<DetailsUiState> = _details.asStateFlow()

    private val _history = MutableStateFlow(HistoryUiState())
    val history: StateFlow<HistoryUiState> = _history.asStateFlow()

    private val _reader = MutableStateFlow(ReaderUiState())
    val reader: StateFlow<ReaderUiState> = _reader.asStateFlow()

    private val _settings = MutableStateFlow(ReaderSettings(fullscreen = services.platform.defaultFullscreen, keepScreenOn = services.platform.defaultKeepScreenOn))
    val settings: StateFlow<ReaderSettings> = _settings.asStateFlow()

    private val _settingsSheet = MutableStateFlow(SettingsSheetUiState())
    val settingsSheet: StateFlow<SettingsSheetUiState> = _settingsSheet.asStateFlow()

    private val _cacheManagerState = MutableStateFlow(CacheManagerUiState())
    val cacheManagerState: StateFlow<CacheManagerUiState> = _cacheManagerState.asStateFlow()

    val localDownloads: StateFlow<Map<ChapterDownloadKey, ChapterDownloadProgress>> =
        services.cacheManager.downloadProgress

    val localCompletedDownloads: StateFlow<Map<MangaKey, Map<String, ChapterDownloadProgress>>> =
        services.cacheManager.localCompletedChapters

    val isUnmeteredNetwork: StateFlow<Boolean> = services.isUnmeteredNetwork
    val supportsLocalDisk: Boolean
        get() = services.cacheManager.supportsLocalDisk


    private var browseJob: Job? = null
    private var searchDebounceJob: Job? = null
    private var browseGeneration: Long = 0L

    private var detailsJob: Job? = null
    private var detailsGeneration: Long = 0L
    private var cacheRefreshJob: Job? = null
    private var cacheRefreshGeneration: Long = 0L
    private var sourcesJob: Job? = null
    private var sourcesGeneration: Long = 0L
    private var historyGeneration: Long = 0L
    private var manifestJob: Job? = null
    private var readerSessionJob: Job? = null
    private var readerSessionGeneration: Long = 0L
    private var autoNextJob: Job? = null
    private var modeObserveJob: Job? = null
    private var webtoonSegmentJob: Job? = null
    private var historyChapterSyncJob: Job? = null
    private var historySyncGeneration = 0L
    private var pendingFlushJob: Job? = null
    private val attemptedCoverBackfillKeys = HashSet<MangaKey>()
    private val sourceRateLimitUntilMs = HashMap<String, Long>()
    private var readerTargetSize: ImageTargetSize? = null

    private val historyWriteMutex = Mutex()
    private var historyClearGeneration: Long = 0L

    private class PendingCheckpoint(
        val sourceId: String,
        val mangaId: String,
        val chapterId: String,
        val mangaTitle: String,
        val coverUrl: String,
        val chapterTitle: String,
        val chapterNumber: Double,
        val chapterTotal: Int?,
        val chaptersSyncedAtMs: Long,
        val pageIndex: Int,
        val pageCount: Int,
        val offsetFraction: Float,
        val completed: Boolean,
        val scrollPx: Float,
        val clearGeneration: Long,
    )

    private var pendingCheckpoint: PendingCheckpoint? = null

    /** Drops the unflushed checkpoint. Callers flush it first when it still has to reach the store. */
    private fun clearPendingCheckpointState(resetPosition: Boolean = false) {
        pendingCheckpoint = null
        lastPersistedSignature = null
        settleFlushEvents.tryEmit(null)
        if (resetPosition) {
            lastPersistedPageIndex = -1
            lastPersistedScrollPx = 0f
        }
    }

    private var lastPersistedSignature: String? = null
    private var lastPersistedAtMs: Long = 0L
    private var lastPersistedScrollPx: Float = 0f
    private var lastPersistedPageIndex: Int = -1
    private var detailsHistoryDirty: Boolean = false
    private var latestHistoryDirty: Boolean = false
    private val settleFlushEvents = MutableSharedFlow<PendingCheckpoint?>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    init {
        services.registerBeforeCacheClear {
            imageController.cancelInFlightKeepDisplayedReady()
        }
        services.activeFlushCheckpoint = {
            flushPendingCheckpoint()
        }

        viewModelScope.launch {
            services.preferences.settings.collect { loaded ->
                _settings.value = loaded
            }
        }

        viewModelScope.launch {
            @OptIn(FlowPreview::class)
            services.history.revision
                .debounce(250L)
                .collectLatest {
                    refreshHistoryIndicators()
                }
        }

        viewModelScope.launch {
            @OptIn(FlowPreview::class)
            settleFlushEvents
                .debounce(750L)
                .collect { emitted ->
                    if (emitted != null && pendingCheckpoint != null) {
                        pendingCheckpoint?.let { flushSpecificCheckpoint(it) }
                    }
                }
        }

        loadSources(forceRefresh = false)
    }

    override fun onCleared() {
        services.registerBeforeCacheClear(null)
        services.activeFlushCheckpoint = null
        super.onCleared()
    }

    private suspend fun refreshHistoryIndicators() {
        val stack = _backStack.value
        val topRoute = stack.lastOrNull()

        if (topRoute == AppRoute.Sources || topRoute == AppRoute.History) {
            latestHistoryDirty = false
            val latest = runCatching { services.history.latestGlobal() }.getOrNull()
            _browse.update { it.copy(latestHistory = latest) }
            if (latest != null) {
                syncHistoryChapters(listOf(latest), explicitPull = false)
            }
        } else {
            latestHistoryDirty = true
        }

        val detailsKey = _details.value.mangaKey
        if (detailsKey != null) {
            if (topRoute is AppRoute.Reader) {
                detailsHistoryDirty = true
            } else if (stack.any { it is AppRoute.Details && it.mangaKey == detailsKey }) {
                detailsHistoryDirty = false
                refreshDetailsHistory(detailsKey)
            }
        }

        val readerKey = _reader.value.mangaKey
        if (readerKey != null && topRoute is AppRoute.Reader) {
            val pending = pendingCheckpoint
            if (pending != null &&
                pending.sourceId == readerKey.sourceId &&
                pending.mangaId == readerKey.mangaId &&
                pending.clearGeneration == historyClearGeneration
            ) {
                // Reader writes only the current chapter, so patch that row instead of re-querying.
                _reader.update { st ->
                    if (st.mangaKey != readerKey) {
                        st
                    } else {
                        val existing = st.historyByChapterId[pending.chapterId]
                        val entry = pending.toHistoryCheckpoint(
                            updatedAtMs = existing?.updatedAtMs ?: 0L,
                            coverFallback = existing?.coverUrl.orEmpty(),
                        )
                        if (existing == entry) {
                            st
                        } else {
                            st.copy(historyByChapterId = st.historyByChapterId + (pending.chapterId to entry))
                        }
                    }
                }
            } else {
                val map = runCatching {
                    services.history.entriesForManga(readerKey.sourceId, readerKey.mangaId)
                }.getOrNull()
                if (map != null) {
                    _reader.update { it.copy(historyByChapterId = map) }
                }
            }
        }

        if (topRoute == AppRoute.History) {
            loadHistory(refresh = true)
        }
    }

    private suspend fun refreshDetailsHistory(detailsKey: MangaKey) {
        val map = runCatching {
            services.history.entriesForManga(detailsKey.sourceId, detailsKey.mangaId)
        }.getOrNull() ?: return
        val latestManga = map.values.latestCheckpoint()
        _details.update { st ->
            if (st.mangaKey != detailsKey) return@update st
            val (action, _) = resolveDetailsPrimaryAction(st.chapters, map, latestManga)
            st.copy(
                historyByChapterId = map,
                latestForManga = latestManga,
                primaryAction = action ?: st.primaryAction,
            )
        }
    }

    fun loadSources(forceRefresh: Boolean = false) {
        sourcesJob?.cancel()
        val gen = ++sourcesGeneration
        sourcesJob = viewModelScope.launch {
            val startedAtMs = currentTimeMillis()
            _browse.update { it.copy(sourcesLoading = true, sourcesError = null) }
            try {
                val res = services.repository.sources(forceRefresh = forceRefresh)
                val list = res.value
                val savedSource = services.preferences.settings.first().lastSourceId
                val current = _browse.value.selectedSourceId
                val chosen = when {
                    current != null && list.any { it.id == current } -> current
                    savedSource != null && list.any { it.id == savedSource } -> savedSource
                    else -> list.firstOrNull()?.id
                }
                if (forceRefresh) {
                    val remaining = MIN_REFRESH_SPINNER_MS - (currentTimeMillis() - startedAtMs)
                    if (remaining > 0L) delay(remaining)
                }
                _browse.update {
                    it.copy(
                        sources = list,
                        sourcesLoading = false,
                        sourcesError = null,
                        selectedSourceId = chosen,
                    )
                }
                if (_backStack.value.lastOrNull() is AppRoute.Browse && chosen != null) {
                    loadBrowsePage(reset = true, forceRefresh = forceRefresh)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _browse.update {
                    it.copy(
                        sourcesLoading = false,
                        sourcesError = t.message ?: "Could not load sources.",
                    )
                }
            } finally {
                if (gen == sourcesGeneration) {
                    _browse.update { if (it.sourcesLoading) it.copy(sourcesLoading = false) else it }
                }
            }
        }
    }

    fun openSource(sourceId: String) {
        val sameSource = _browse.value.selectedSourceId == sourceId && _browse.value.items.isNotEmpty()
        searchDebounceJob?.cancel()
        _browse.update {
            it.copy(
                selectedSourceId = sourceId,
                searchQuery = "",
                searchExpanded = false,
                items = if (sameSource) it.items else emptyList(),
                nextPage = if (sameSource) it.nextPage else 1,
                hasMore = if (sameSource) it.hasMore else true,
                initialError = null,
                appendError = null,
            )
        }
        _backStack.update { stack ->
            stack.filterNot { it is AppRoute.Browse } + AppRoute.Browse(sourceId)
        }
        viewModelScope.launch {
            runCatching { services.preferences.setLastSourceId(sourceId) }
        }
        if (!sameSource) {
            loadBrowsePage(reset = true, forceRefresh = false)
        }
    }

    fun setBrowseSearchExpanded(expanded: Boolean) {
        if (expanded) {
            _browse.update { it.copy(searchExpanded = true) }
        } else {
            val hadQuery = _browse.value.searchQuery.isNotBlank()
            searchDebounceJob?.cancel()
            _browse.update { it.copy(searchExpanded = false, searchQuery = "") }
            if (hadQuery) {
                loadBrowsePage(reset = true, forceRefresh = false)
            }
        }
    }

    fun onSearchQueryChanged(query: String) {
        _browse.update { it.copy(searchQuery = query) }
        searchDebounceJob?.cancel()
        val trimmed = query.trim()
        searchDebounceJob = viewModelScope.launch {
            if (trimmed.isNotEmpty()) {
                delay(350L)
            }
            loadBrowsePage(reset = true, forceRefresh = false)
        }
    }

    fun submitSearchImmediate() {
        searchDebounceJob?.cancel()
        loadBrowsePage(reset = true, forceRefresh = false)
    }

    fun refreshBrowse() {
        loadBrowsePage(reset = true, forceRefresh = true)
    }

    fun loadNextBrowsePage() {
        val st = _browse.value
        if (st.selectedSourceId == null ||
            st.isInitialLoading ||
            st.isRefreshing ||
            st.isAppending ||
            st.appendError != null ||
            !st.hasMore
        ) {
            return
        }
        loadBrowsePage(reset = false, forceRefresh = false)
    }

    fun retryBrowseAppend() {
        _browse.update { it.copy(appendError = null) }
        loadBrowsePage(reset = false, forceRefresh = false)
    }

    private fun loadBrowsePage(reset: Boolean, forceRefresh: Boolean) {
        val sourceId = _browse.value.selectedSourceId ?: return
        val query = _browse.value.searchQuery
        val trimmed = query.trim()
        val targetPage = if (reset) 1 else _browse.value.nextPage
        if (reset) {
            browseJob?.cancel()
            browseGeneration += 1L
        }
        val gen = browseGeneration

        browseJob = viewModelScope.launch {
            val startedAtMs = currentTimeMillis()
            _browse.update { st ->
                if (reset) {
                    val keepItems = st.items.isNotEmpty() && st.items.first().sourceId == sourceId
                    st.copy(
                        phase = if (keepItems) LoadPhase.REFRESHING else LoadPhase.INITIAL,
                        initialError = null,
                        appendError = null,
                        items = if (keepItems) st.items else emptyList(),
                        nextPage = 1,
                        hasMore = true,
                    )
                } else {
                    st.copy(phase = LoadPhase.APPENDING, appendError = null)
                }
            }
            try {
                val res = if (trimmed.isEmpty()) {
                    services.repository.latest(sourceId, targetPage, forceRefresh)
                } else {
                    services.repository.search(sourceId, trimmed, targetPage, forceRefresh)
                }
                if (gen != browseGeneration) return@launch
                if (reset && forceRefresh) {
                    val remaining = MIN_REFRESH_SPINNER_MS - (currentTimeMillis() - startedAtMs)
                    if (remaining > 0L) delay(remaining)
                    if (gen != browseGeneration) return@launch
                }
                val incoming = res.value
                _browse.update { st ->
                    val existingKeys = if (reset) HashSet() else st.items.mapTo(HashSet()) { it.sourceId to it.id }
                    val merged = if (reset) ArrayList(incoming.size) else ArrayList(st.items)
                    var added = 0
                    for (item in incoming) {
                        if (existingKeys.add(item.sourceId to item.id)) {
                            merged.add(item)
                            added += 1
                        }
                    }
                    val more = incoming.isNotEmpty() && added > 0
                    st.copy(
                        items = merged,
                        nextPage = targetPage + 1,
                        hasMore = more,
                        phase = LoadPhase.IDLE,
                        initialError = null,
                        appendError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (gen != browseGeneration) return@launch
                val message = t.message ?: "Failed to load titles."
                _browse.update { st ->
                    if (reset) {
                        st.copy(phase = LoadPhase.IDLE, initialError = message)
                    } else {
                        st.copy(phase = LoadPhase.IDLE, appendError = message)
                    }
                }
            } finally {
                // Cancellation skips the branches above; never leave the pull indicator waiting.
                if (gen == browseGeneration) {
                    _browse.update { st ->
                        if (st.phase != LoadPhase.IDLE) st.copy(phase = LoadPhase.IDLE) else st
                    }
                }
            }
        }
    }

    fun openDetails(manga: Manga) {
        val key = MangaKey(manga.sourceId, manga.id)
        pushDetails(key, seedTitle = manga.title, seedCover = manga.cover, unavailableNotice = null)
    }

    private fun pushDetails(
        key: MangaKey,
        seedTitle: String,
        seedCover: String,
        unavailableNotice: String?,
    ) {
        detailsHistoryDirty = false
        _details.value = DetailsUiState(
            mangaKey = key,
            seedTitle = seedTitle,
            seedCover = seedCover,
            unavailableNotice = unavailableNotice,
            phase = LoadPhase.INITIAL,
        )
        _backStack.update { stack ->
            stack.filterNot { it is AppRoute.Reader } + AppRoute.Details(key)
        }
        loadDetails(key, forceRefresh = false)
    }

    fun refreshDetails() {
        val key = _details.value.mangaKey ?: return
        loadDetails(key, forceRefresh = true)
    }

    private fun loadDetails(key: MangaKey, forceRefresh: Boolean) {
        detailsJob?.cancel()
        val gen = ++detailsGeneration
        detailsJob = viewModelScope.launch {
            val startedAtMs = currentTimeMillis()
            _details.update { st ->
                val hasDetails = st.mangaKey == key && st.details != null
                st.copy(
                    phase = if (forceRefresh && hasDetails) LoadPhase.REFRESHING else LoadPhase.INITIAL,
                    error = null,
                )
            }
            try {
                val res = services.repository.details(key.sourceId, key.mangaId, forceRefresh)
                if (gen != detailsGeneration) return@launch
                if (forceRefresh) {
                    val remaining = MIN_REFRESH_SPINNER_MS - (currentTimeMillis() - startedAtMs)
                    if (remaining > 0L) delay(remaining)
                    if (gen != detailsGeneration) return@launch
                }
                val deduped = deduplicateChapters(res.value.chapters)
                val historyMap = runCatching {
                    services.history.entriesForManga(key.sourceId, key.mangaId)
                }.getOrDefault(emptyMap())
                val latest = historyMap.values.latestCheckpoint()
                val (action, unavailable) = resolveDetailsPrimaryAction(deduped, historyMap, latest)
                _details.update { st ->
                    if (st.mangaKey != key) return@update st
                    st.copy(
                        details = res.value,
                        chapters = deduped,
                        historyByChapterId = historyMap,
                        latestForManga = latest,
                        primaryAction = action,
                        unavailableNotice = unavailable ?: st.unavailableNotice,
                        phase = LoadPhase.IDLE,
                        isStaleSavedData = res.isStaleSavedData,
                        error = null,
                    )
                }
                recordDetailsMetadataForHistory(key, res.value, deduped, isFresh = !res.isStaleSavedData)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val currentHasDetails = _details.value.let { it.mangaKey == key && it.details != null }
                val localDetails = if (!forceRefresh || !currentHasDetails) {
                    runCatching {
                        services.cacheManager.readOfflineSeriesDetails(key.sourceId, key.mangaId)
                    }.getOrNull()
                } else {
                    null
                }
                if (localDetails != null) {
                    val deduped = deduplicateChapters(localDetails.chapters)
                    val historyMap = runCatching {
                        services.history.entriesForManga(key.sourceId, key.mangaId)
                    }.getOrDefault(emptyMap())
                    val latest = historyMap.values.latestCheckpoint()
                    val (action, unavailable) = resolveDetailsPrimaryAction(deduped, historyMap, latest)
                    _details.update { st ->
                        if (st.mangaKey != key) return@update st
                        st.copy(
                            details = localDetails,
                            chapters = deduped,
                            historyByChapterId = historyMap,
                            latestForManga = latest,
                            primaryAction = action,
                            unavailableNotice = unavailable ?: st.unavailableNotice,
                            phase = LoadPhase.IDLE,
                            isStaleSavedData = true,
                            error = null,
                        )
                    }
                } else {
                    _details.update { st ->
                        if (st.mangaKey != key) return@update st
                        st.copy(phase = LoadPhase.IDLE, error = t.message ?: "Could not load manga details.")
                    }
                }
            } finally {
                if (gen == detailsGeneration) {
                    _details.update { st ->
                        if (st.mangaKey == key && st.phase != LoadPhase.IDLE) st.copy(phase = LoadPhase.IDLE) else st
                    }
                }
            }
        }
    }

    fun openHistoryScreen() {
        _history.update { it.copy(searchExpanded = false, searchQuery = "") }
        _backStack.update { it + AppRoute.History }
        loadHistory(refresh = true, userInitiated = false)
    }

    fun setHistorySearchExpanded(expanded: Boolean) {
        if (expanded) {
            _history.update { it.copy(searchExpanded = true) }
        } else {
            _history.update { it.copy(searchExpanded = false, searchQuery = "") }
        }
    }

    fun onHistorySearchQueryChanged(query: String) {
        _history.update { it.copy(searchQuery = query) }
    }

    fun loadHistory(refresh: Boolean, userInitiated: Boolean = false) {
        val gen = if (refresh) ++historyGeneration else historyGeneration
        viewModelScope.launch {
            val startedAtMs = currentTimeMillis()
            if (refresh) {
                _history.update { cur ->
                    val hasItems = cur.items.isNotEmpty()
                    cur.copy(
                        phase = if (hasItems) LoadPhase.REFRESHING else LoadPhase.INITIAL,
                        error = null,
                    )
                }
            } else {
                val cur = _history.value
                if (cur.phase != LoadPhase.IDLE || !cur.hasMore) return@launch
                _history.update { it.copy(phase = LoadPhase.LOADING_MORE, error = null) }
            }
            try {
                val offset = if (refresh) 0 else _history.value.items.size
                val page = services.history.listRecent(limit = 50, offset = offset)
                if (gen != historyGeneration) {
                    _history.update { it.copy(phase = LoadPhase.IDLE) }
                    return@launch
                }
                if (refresh) {
                    val remaining = MIN_REFRESH_SPINNER_MS - (currentTimeMillis() - startedAtMs)
                    if (remaining > 0L) delay(remaining)
                    if (gen != historyGeneration) return@launch
                }
                _history.update { st ->
                    val merged = if (refresh) page else st.items + page
                    st.copy(
                        items = merged,
                        phase = LoadPhase.IDLE,
                        hasMore = page.size >= 50,
                        error = null,
                    )
                }
                if (_backStack.value.lastOrNull() == AppRoute.History) {
                    val syncPool = if (refresh && userInitiated) _history.value.items else page
                    syncHistoryChapters(syncPool, explicitPull = refresh && userInitiated)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _history.update {
                    it.copy(
                        phase = LoadPhase.IDLE,
                        error = "Could not load reading history",
                    )
                }
            } finally {
                if (gen == historyGeneration) {
                    _history.update { st ->
                        if (st.phase != LoadPhase.IDLE) st.copy(phase = LoadPhase.IDLE) else st
                    }
                }
            }
        }
    }

    fun clearHistory() {
        historyChapterSyncJob?.cancel()
        latestHistoryDirty = true
        viewModelScope.launch {
            historyWriteMutex.withLock {
                historyClearGeneration += 1L
                clearPendingCheckpointState()
                runCatching { services.history.clearAll() }
            }
            _history.update {
                it.copy(items = emptyList(), hasMore = false, isSyncingChapters = false, error = null)
            }
            _browse.update { it.copy(latestHistory = null) }
            _details.update { st ->
                val (action, _) = resolveDetailsPrimaryAction(st.chapters, emptyMap(), null)
                st.copy(
                    historyByChapterId = emptyMap(),
                    latestForManga = null,
                    primaryAction = action,
                    unavailableNotice = null,
                )
            }
            _reader.update { it.copy(historyByChapterId = emptyMap()) }
            runCatching { services.pruneDanglingData() }
        }
    }

    fun deleteHistoryEntry(entry: HistoryCheckpoint) {
        latestHistoryDirty = true
        viewModelScope.launch {
            historyWriteMutex.withLock {
                val pending = pendingCheckpoint
                if (pending != null &&
                    pending.sourceId == entry.sourceId &&
                    pending.mangaId == entry.mangaId
                ) {
                    clearPendingCheckpointState()
                }
                runCatching {
                    services.history.deleteManga(entry.sourceId, entry.mangaId)
                }
            }
            _history.update { st ->
                st.copy(
                    items = st.items.filterNot {
                        it.sourceId == entry.sourceId && it.mangaId == entry.mangaId
                    },
                )
            }
            val entryKey = MangaKey(entry.sourceId, entry.mangaId)
            _details.update { st ->
                if (st.mangaKey != entryKey) {
                    st
                } else {
                    val (action, unavailable) = resolveDetailsPrimaryAction(
                        st.chapters,
                        emptyMap(),
                        null,
                    )
                    st.copy(
                        historyByChapterId = emptyMap(),
                        latestForManga = null,
                        primaryAction = action,
                        unavailableNotice = unavailable,
                    )
                }
            }
            _reader.update { st ->
                if (st.mangaKey != entryKey) {
                    st
                } else {
                    st.copy(historyByChapterId = emptyMap())
                }
            }
            val curLatest = _browse.value.latestHistory
            if (curLatest != null &&
                curLatest.sourceId == entry.sourceId &&
                curLatest.mangaId == entry.mangaId
            ) {
                val nextLatest = runCatching { services.history.latestGlobal() }.getOrNull()
                _browse.update { it.copy(latestHistory = nextLatest) }
            }
            runCatching { services.pruneDanglingData() }
        }
    }

    fun enterChapterSelection(initialChapterId: String? = null) {
        _details.update { st ->
            val nextSelected = if (initialChapterId != null) {
                st.selectedChapterIds + initialChapterId
            } else {
                st.selectedChapterIds
            }
            st.copy(selection = ChapterSelection.Active(nextSelected))
        }
    }

    fun toggleChapterSelection(chapterId: String) {
        _details.update { st ->
            val nextSelected = if (chapterId in st.selectedChapterIds) {
                st.selectedChapterIds - chapterId
            } else {
                st.selectedChapterIds + chapterId
            }
            st.copy(selection = ChapterSelection.Active(nextSelected))
        }
    }

    fun selectChapters(chapterIds: Set<String>) {
        _details.update { st ->
            st.copy(selection = ChapterSelection.Active(chapterIds))
        }
    }

    fun clearChapterSelection(exitMode: Boolean = true) {
        _details.update { st ->
            st.copy(
                selection = when {
                    exitMode -> ChapterSelection.None
                    st.selection is ChapterSelection.Active -> ChapterSelection.Active(emptySet())
                    else -> ChapterSelection.None
                },
            )
        }
    }

    fun setChaptersRead(chapterIds: Set<String>, read: Boolean) {
        if (chapterIds.isEmpty()) return
        val st = _details.value
        val key = st.mangaKey ?: return
        val chapters = st.chapters.filter { it.id in chapterIds }
        clearChapterSelection(exitMode = true)
        if (chapters.isEmpty()) return
        val title = st.details?.title ?: st.seedTitle
        val cover = st.details?.cover ?: st.seedCover
        val total = st.chapters.size.takeIf { st.details != null && it > 0 }
        val syncedAt = if (st.details != null && !st.isStaleSavedData) clockMs() else 0L
        latestHistoryDirty = true
        viewModelScope.launch {
            flushPendingCheckpoint()
            historyWriteMutex.withLock {
                if (!read) {
                    val pending = pendingCheckpoint
                    if (pending != null &&
                        pending.sourceId == key.sourceId &&
                        pending.mangaId == key.mangaId &&
                        pending.chapterId in chapterIds
                    ) {
                        clearPendingCheckpointState()
                    }
                }
                runCatching {
                    if (read) {
                        services.history.markChaptersRead(
                            sourceId = key.sourceId,
                            mangaId = key.mangaId,
                            mangaTitle = title,
                            coverUrl = cover,
                            chapters = chapters.filter { st.historyByChapterId[it.id]?.completed != true },
                            chapterTotal = total,
                            chaptersSyncedAtMs = syncedAt,
                        )
                    } else {
                        services.history.markChaptersUnread(
                            sourceId = key.sourceId,
                            mangaId = key.mangaId,
                            chapterIds = chapters.map { it.id },
                        )
                    }
                }
            }
        }
    }

    fun cacheChaptersLocal(chapterIds: Set<String>) {
        if (chapterIds.isEmpty()) return
        val d = _details.value
        val key = d.mangaKey ?: return
        val selected = d.chapters.filter { it.id in chapterIds }.asReversed()
        clearChapterSelection(exitMode = true)
        if (selected.isEmpty()) return
        val title = d.details?.title?.takeIf { it.isNotBlank() } ?: d.seedTitle
        val cover = d.details?.cover?.takeIf { it.isNotBlank() } ?: d.seedCover
        val details = d.details
        viewModelScope.launch {
            if (details != null) {
                runCatching { services.cacheManager.syncSeriesManifest(key.sourceId, details) }
            }
            services.cacheManager.enqueueLocalSeries(key, title, cover, selected)
        }
    }

    fun openContinueDetails() {
        val cp = _browse.value.latestHistory ?: return
        pushDetails(
            key = MangaKey(cp.sourceId, cp.mangaId),
            seedTitle = cp.mangaTitle,
            seedCover = cp.coverUrl,
            unavailableNotice = null,
        )
    }

    fun continueFromBrowse() {
        val cp = _browse.value.latestHistory ?: return
        if (!cp.completed) {
            openHistoryCheckpointInReader(cp)
            return
        }
        val key = MangaKey(cp.sourceId, cp.mangaId)
        detailsHistoryDirty = false
        _details.value = DetailsUiState(
            mangaKey = key,
            seedTitle = cp.mangaTitle,
            seedCover = cp.coverUrl,
            phase = LoadPhase.INITIAL,
        )
        _backStack.update { stack ->
            stack.filterNot { it is AppRoute.Reader || it is AppRoute.Details } + AppRoute.Details(key)
        }
        detailsJob?.cancel()
        val gen = ++detailsGeneration
        detailsJob = viewModelScope.launch {
            try {
                val res = services.repository.details(key.sourceId, key.mangaId, forceRefresh = false)
                val deduped = deduplicateChapters(res.value.chapters)
                val historyMap = runCatching {
                    services.history.entriesForManga(key.sourceId, key.mangaId)
                }.getOrDefault(emptyMap())
                val latest = historyMap.values.latestCheckpoint()
                val (action, unavailable) = resolveDetailsPrimaryAction(deduped, historyMap, latest)
                _details.update { st ->
                    st.copy(
                        details = res.value,
                        chapters = deduped,
                        historyByChapterId = historyMap,
                        latestForManga = latest,
                        primaryAction = action,
                        unavailableNotice = unavailable,
                        phase = LoadPhase.IDLE,
                        isStaleSavedData = res.isStaleSavedData,
                        error = null,
                    )
                }
                recordDetailsMetadataForHistory(key, res.value, deduped, isFresh = !res.isStaleSavedData)
                if (unavailable == null && action != null) {
                    openChapterInReader(
                        mangaKey = key,
                        mangaTitle = res.value.title,
                        coverUrl = res.value.cover.ifBlank { cp.coverUrl },
                        chapters = deduped,
                        chapter = action.chapter,
                        isReread = action.isReread,
                        heroOriginKey = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (gen != detailsGeneration) return@launch
                _details.update {
                    it.copy(
                        phase = LoadPhase.IDLE,
                        error = t.message ?: "Could not load manga details.",
                    )
                }
            } finally {
                if (gen == detailsGeneration) {
                    _details.update { if (it.mangaKey == key && it.phase != LoadPhase.IDLE) it.copy(phase = LoadPhase.IDLE) else it }
                }
            }
        }
    }

    fun openDetailsFromHistory(checkpoint: HistoryCheckpoint) {
        pushDetails(
            key = MangaKey(checkpoint.sourceId, checkpoint.mangaId),
            seedTitle = checkpoint.mangaTitle,
            seedCover = checkpoint.coverUrl,
            unavailableNotice = null,
        )
    }

    fun openFromHistory(checkpoint: HistoryCheckpoint) {
        openHistoryCheckpointInReader(checkpoint)
    }

    private fun openHistoryCheckpointInReader(checkpoint: HistoryCheckpoint) {
        val key = MangaKey(checkpoint.sourceId, checkpoint.mangaId)
        detailsHistoryDirty = false
        detailsJob?.cancel()
        val gen = ++detailsGeneration
        detailsJob = viewModelScope.launch {
            val offlineDetails = runCatching {
                services.cacheManager.readOfflineSeriesDetails(key.sourceId, key.mangaId)
            }.getOrNull()
            if (gen != detailsGeneration) return@launch
            val placeholderChapter = Chapter(
                id = checkpoint.chapterId,
                title = checkpoint.chapterTitle,
                number = checkpoint.chapterNumber ?: 0.0,
                date = "",
                ago = "",
            )
            val offlineChapters = offlineDetails?.chapters?.let { deduplicateChapters(it) }.orEmpty()
            val seedChapters = if (offlineChapters.any { it.id == checkpoint.chapterId }) {
                offlineChapters
            } else if (offlineChapters.isNotEmpty()) {
                deduplicateChapters(listOf(placeholderChapter) + offlineChapters)
            } else {
                listOf(placeholderChapter)
            }
            val seedTargetIndex = seedChapters.indexOfFirst { it.id == checkpoint.chapterId }.coerceAtLeast(0)
            val seedTitle = offlineDetails?.title?.ifBlank { checkpoint.mangaTitle } ?: checkpoint.mangaTitle
            val seedCover = offlineDetails?.cover?.ifBlank { checkpoint.coverUrl } ?: checkpoint.coverUrl
            _details.value = DetailsUiState(
                mangaKey = key,
                seedTitle = seedTitle,
                seedCover = seedCover,
                details = offlineDetails,
                chapters = if (offlineDetails != null) seedChapters else emptyList(),
                phase = LoadPhase.INITIAL,
            )
            _backStack.update { stack ->
                val base = stack.filterNot { it is AppRoute.Reader || it is AppRoute.Details }
                base + AppRoute.Details(key) + AppRoute.Reader(key)
            }
            startReaderSession(
                mangaKey = key,
                mangaTitle = seedTitle,
                coverUrl = seedCover,
                chapters = seedChapters,
                targetIndex = seedTargetIndex,
                isReread = false,
                heroOriginKey = null,
                seedCheckpoint = checkpoint,
                hasAuthoritativeChapterList = false,
            )
            try {
                val res = services.repository.details(key.sourceId, key.mangaId, forceRefresh = false)
                val deduped = deduplicateChapters(res.value.chapters)
                val historyMap = runCatching {
                    services.history.entriesForManga(key.sourceId, key.mangaId)
                }.getOrDefault(emptyMap())
                val latest = historyMap.values.latestCheckpoint()
                val (action, unavailable) = resolveDetailsPrimaryAction(deduped, historyMap, latest)
                _details.update { st ->
                    st.copy(
                        details = res.value,
                        chapters = deduped,
                        historyByChapterId = historyMap,
                        latestForManga = latest,
                        primaryAction = action,
                        unavailableNotice = unavailable,
                        phase = LoadPhase.IDLE,
                        isStaleSavedData = res.isStaleSavedData,
                        error = null,
                    )
                }
                recordDetailsMetadataForHistory(key, res.value, deduped, isFresh = !res.isStaleSavedData)
                val matchIdx = deduped.indexOfFirst { it.id == checkpoint.chapterId }
                if (matchIdx < 0) {
                    // Saved chapter is missing from fresh list: drop back to Details with notice
                    exitReaderToDetails(unavailableNotice = "Saved chapter is no longer available")
                } else {
                    _reader.update { st ->
                        if (st.mangaKey == key && (st.currentChapter?.id == checkpoint.chapterId || !st.hasAuthoritativeChapterList)) {
                            val updatedSegments = reconcileWebtoonSegments(st.webtoonSegments, deduped)
                            val activeIdx = st.currentChapter?.id?.let { curId ->
                                deduped.indexOfFirst { it.id == curId }.takeIf { it >= 0 }
                            } ?: matchIdx
                            st.copy(
                                mangaTitle = res.value.title,
                                coverUrl = res.value.cover.ifBlank { st.coverUrl },
                                chapters = deduped,
                                currentChapterIndex = activeIdx,
                                hasAuthoritativeChapterList = true,
                                historyByChapterId = historyMap,
                                webtoonSegments = updatedSegments,
                            )
                        } else st
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (gen != detailsGeneration) return@launch
                _details.update {
                    it.copy(
                        phase = LoadPhase.IDLE,
                        error = t.message ?: "Could not load manga details.",
                    )
                }
            } finally {
                if (gen == detailsGeneration) {
                    _details.update { if (it.mangaKey == key && it.phase != LoadPhase.IDLE) it.copy(phase = LoadPhase.IDLE) else it }
                }
            }
        }
    }

    fun openChapterFromDetails(chapter: Chapter, isReread: Boolean) {
        val d = _details.value
        val key = d.mangaKey ?: return
        val title = d.details?.title ?: d.seedTitle
        val cover = d.details?.cover?.takeIf { it.isNotBlank() } ?: d.seedCover
        openChapterInReader(
            mangaKey = key,
            mangaTitle = title,
            coverUrl = cover,
            chapters = d.chapters,
            chapter = chapter,
            isReread = isReread,
            heroOriginKey = chapterHeroKey(key.sourceId, key.mangaId, chapter.id),
        )
    }

    private fun openChapterInReader(
        mangaKey: MangaKey,
        mangaTitle: String,
        coverUrl: String,
        chapters: List<Chapter>,
        chapter: Chapter,
        isReread: Boolean,
        heroOriginKey: String?,
    ) {
        val idx = chapters.indexOfFirst { it.id == chapter.id }.coerceAtLeast(0)
        _backStack.update { stack ->
            val withoutReader = stack.filterNot { it is AppRoute.Reader }
            val withDetails = if (withoutReader.lastOrNull() is AppRoute.Details) {
                withoutReader
            } else {
                withoutReader + AppRoute.Details(mangaKey)
            }
            withDetails + AppRoute.Reader(mangaKey)
        }
        startReaderSession(
            mangaKey = mangaKey,
            mangaTitle = mangaTitle,
            coverUrl = coverUrl,
            chapters = chapters,
            targetIndex = idx,
            isReread = isReread,
            heroOriginKey = heroOriginKey,
            seedCheckpoint = null,
        )
    }

    private fun startReaderSession(
        mangaKey: MangaKey,
        mangaTitle: String,
        coverUrl: String,
        chapters: List<Chapter>,
        targetIndex: Int,
        isReread: Boolean,
        heroOriginKey: String?,
        seedCheckpoint: HistoryCheckpoint?,
        fallbackPages: List<String> = emptyList(),
        hasAuthoritativeChapterList: Boolean = true,
    ) {
        webtoonFlatSlotMeta = emptyList()
        webtoonChapterPageCounts = emptyMap()
        cachedWebtoonSegmentsRef = null
        cachedWebtoonSingleChapterId = null
        cachedWebtoonSinglePagesRef = null
        readerSessionJob?.cancel()
        autoNextJob?.cancel()
        webtoonSegmentJob?.cancel()
        manifestJob?.cancel()
        modeObserveJob?.cancel()
        val sessGen = ++readerSessionGeneration

        val initialHistory = buildMap {
            if (_details.value.mangaKey == mangaKey) {
                putAll(_details.value.historyByChapterId)
            }
            if (seedCheckpoint != null && seedCheckpoint.chapterId !in this) {
                put(seedCheckpoint.chapterId, seedCheckpoint)
            }
        }
        _reader.value = ReaderUiState(
            mangaKey = mangaKey,
            mangaTitle = mangaTitle,
            coverUrl = coverUrl,
            chapters = chapters,
            currentChapterIndex = targetIndex,
            hasAuthoritativeChapterList = hasAuthoritativeChapterList,
            // Placeholder until readerSessionJob/modeObserveJob resolve the per-manga preference;
            // reusing the last resolved mode avoids a wrong-layout flash on consecutive opens.
            mode = _reader.value.mode,
            content = ChapterContent.Loading(),
            chromeVisible = true,
            heroOriginKey = heroOriginKey,
            historyByChapterId = initialHistory,
        )

        modeObserveJob = viewModelScope.launch {
            services.preferences.readerModeFor(mangaKey).distinctUntilChanged().collect { mode ->
                _reader.update { st ->
                    if (st.mangaKey == mangaKey && st.mode != mode) {
                        val seededSegments = if (mode == ReaderMode.WEBTOON && st.webtoonSegments.isEmpty() && st.pages.isNotEmpty() && st.currentChapter != null) {
                            listOf(ReaderChapterSegment(st.currentChapterIndex, st.currentChapter!!, SegmentContent.Ready(st.pages)))
                        } else {
                            st.webtoonSegments
                        }
                        st.copy(
                            mode = mode,
                            zoomActive = false,
                            autoScrollPlaying = false,
                            restore = st.nextRestore(
                                pageIndex = st.currentPageIndex,
                                offsetFraction = 0f,
                                isRereadPending = st.restore?.isRereadPending == true,
                            ),
                            webtoonSegments = seededSegments,
                        )
                    } else if (st.mangaKey == mangaKey) {
                        val seededSegments = if (mode == ReaderMode.WEBTOON && st.webtoonSegments.isEmpty() && st.pages.isNotEmpty() && st.currentChapter != null) {
                            listOf(ReaderChapterSegment(st.currentChapterIndex, st.currentChapter!!, SegmentContent.Ready(st.pages)))
                        } else {
                            st.webtoonSegments
                        }
                        st.copy(mode = mode, webtoonSegments = seededSegments)
                    } else st
                }
            }
        }

        readerSessionJob = viewModelScope.launch {
            val initialMode = services.preferences.readerModeFor(mangaKey).first()
            val historyMap = runCatching {
                services.history.entriesForManga(mangaKey.sourceId, mangaKey.mangaId)
            }.getOrDefault(emptyMap())
            if (sessGen != readerSessionGeneration) return@launch
            val effectiveMap = if (seedCheckpoint != null && seedCheckpoint.chapterId !in historyMap) {
                historyMap + (seedCheckpoint.chapterId to seedCheckpoint)
            } else {
                historyMap
            }
            var resolvedChapterIndex = targetIndex
            _reader.update { st ->
                if (st.mangaKey != mangaKey) return@update st
                resolvedChapterIndex = st.currentChapterIndex
                st.copy(
                    mode = initialMode,
                    historyByChapterId = effectiveMap,
                )
            }
            if (_reader.value.mangaKey != mangaKey) return@launch
            loadChapterManifest(
                chapterIndex = resolvedChapterIndex,
                forceRefresh = false,
                isReread = isReread,
                preserveAutoScroll = false,
                preserveChromeHidden = false,
                seedCheckpoint = seedCheckpoint,
                fallbackPages = fallbackPages,
            )
        }
    }

    fun selectChapterInReader(chapter: Chapter) {
        val st = _reader.value
        if (st.currentChapter?.id == chapter.id) {
            _reader.update { it.copy(showChaptersOverlay = false) }
            return
        }
        val idx = st.chapters.indexOfFirst { it.id == chapter.id }
        if (idx < 0) return
        switchChapter(
            targetIndex = idx,
            isReread = st.historyByChapterId[chapter.id]?.completed == true,
            preserveAutoScroll = false,
            preserveChromeHidden = false,
        )
    }

    fun goPreviousChapter() {
        val st = _reader.value
        if (!st.canManualPrevious) return
        val target = st.previousChapter ?: return
        switchChapter(
            targetIndex = st.currentChapterIndex + 1,
            isReread = st.historyByChapterId[target.id]?.completed == true,
            preserveAutoScroll = false,
            preserveChromeHidden = false,
        )
    }

    fun goNextChapterManual() {
        val st = _reader.value
        if (!st.canManualNext) return
        val target = st.nextChapter ?: return
        switchChapter(
            targetIndex = st.currentChapterIndex - 1,
            isReread = st.historyByChapterId[target.id]?.completed == true,
            preserveAutoScroll = false,
            preserveChromeHidden = false,
        )
    }

    private fun switchChapter(
        targetIndex: Int,
        isReread: Boolean,
        preserveAutoScroll: Boolean,
        preserveChromeHidden: Boolean,
    ) {
        autoNextJob?.cancel()
        webtoonSegmentJob?.cancel()
        val oldSnapshot = pendingCheckpoint
        if (oldSnapshot != null) {
            viewModelScope.launch {
                flushSpecificCheckpoint(oldSnapshot)
            }
        }
        clearPendingCheckpointState(resetPosition = true)

        viewModelScope.launch {
            imageController.cancelSpeculation()
            loadChapterManifest(
                chapterIndex = targetIndex,
                forceRefresh = false,
                isReread = isReread,
                preserveAutoScroll = preserveAutoScroll,
                preserveChromeHidden = preserveChromeHidden,
                seedCheckpoint = null,
            )
        }
    }

    fun retryChapterManifest() {
        val st = _reader.value
        if (st.currentChapterIndex < 0) return
        loadChapterManifest(
            chapterIndex = st.currentChapterIndex,
            forceRefresh = true,
            isReread = false,
            preserveAutoScroll = false,
            preserveChromeHidden = false,
            seedCheckpoint = null,
        )
    }

    private fun loadChapterManifest(
        chapterIndex: Int,
        forceRefresh: Boolean,
        isReread: Boolean,
        preserveAutoScroll: Boolean,
        preserveChromeHidden: Boolean,
        seedCheckpoint: HistoryCheckpoint?,
        fallbackPages: List<String> = emptyList(),
    ) {
        manifestJob?.cancel()
        autoNextJob?.cancel()
        webtoonSegmentJob?.cancel()
        val st = _reader.value
        val key = st.mangaKey ?: return
        val chapter = st.chapters.getOrNull(chapterIndex) ?: return

        manifestJob = viewModelScope.launch {
            _reader.update { cur ->
                cur.copy(
                    currentChapterIndex = chapterIndex,
                    content = ChapterContent.Loading(),
                    currentPageIndex = 0,
                    zoomActive = false,
                    autoScrollPlaying = if (preserveAutoScroll) cur.autoScrollPlaying else false,
                    chromeVisible = if (preserveChromeHidden) cur.chromeVisible else true,
                    chapterEndReached = false,
                    autoNextStatus = AutoNextStatus.IDLE,
                    autoNextError = null,
                    showChaptersOverlay = false,
                    restore = null,
                    webtoonSegments = emptyList(),
                )
            }
            try {
                val res = try {
                    services.repository.pages(key.sourceId, chapter.id, forceRefresh)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    if (!forceRefresh && fallbackPages.isNotEmpty()) {
                        RepoResult(ChapterPages(id = chapter.id, pages = fallbackPages), isStaleSavedData = true)
                    } else {
                        throw t
                    }
                }
                val pages = res.value.pages
                syncChapterManifestIfFresh(key, chapter, res, forceRefresh)
                if (pages.isEmpty()) {
                    _reader.update { cur ->
                        if (cur.currentChapter?.id != chapter.id) return@update cur
                        cur.copy(
                            content = ChapterContent.Empty(isStale = res.isStaleSavedData),
                            chromeVisible = true,
                            autoScrollPlaying = false,
                        )
                    }
                    return@launch
                }

                val saved = seedCheckpoint ?: _reader.value.historyByChapterId[chapter.id]

                _reader.update { cur ->
                    if (cur.currentChapter?.id != chapter.id) return@update cur
                    val restore = cur.nextRestore(
                        pageIndex = when {
                            isReread -> 0
                            saved != null -> saved.pageIndex.coerceIn(0, pages.lastIndex)
                            else -> 0
                        },
                        offsetFraction = if (!isReread && saved != null && curModeIsWebtoon()) saved.offsetFraction else 0f,
                        isRereadPending = isReread,
                    )
                    cur.copy(
                        content = ChapterContent.Ready(pages, isStale = res.isStaleSavedData),
                        currentPageIndex = restore.pageIndex,
                        restore = restore,
                        chromeVisible = if (preserveChromeHidden) cur.chromeVisible else true,
                        webtoonSegments = listOf(ReaderChapterSegment(chapterIndex = chapterIndex, chapter = chapter, content = SegmentContent.Ready(pages))),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _reader.update { cur ->
                    if (cur.currentChapter?.id != chapter.id) return@update cur
                    cur.copy(
                        content = ChapterContent.Failed(t.message ?: "Could not load chapter"),
                        chromeVisible = true,
                        autoScrollPlaying = false,
                    )
                }
            }
        }
    }

    private suspend fun syncChapterManifestIfFresh(
        key: MangaKey,
        chapter: Chapter,
        res: RepoResult<ChapterPages>,
        forceRefresh: Boolean,
    ) {
        if (!res.isStaleSavedData || forceRefresh) {
            try {
                services.cacheManager.syncChapterManifest(
                    sourceId = key.sourceId,
                    mangaId = key.mangaId,
                    chapterId = chapter.id,
                    chapterTitle = chapter.title,
                    chapterNumber = chapter.number,
                    pageUrls = res.value.pages,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }
    }

    private fun curModeIsWebtoon(): Boolean = _reader.value.mode == ReaderMode.WEBTOON

    fun onRestoreCompleted() {
        _reader.update { it.copy(restore = null) }
    }

    fun onPageSlotRetry(slot: ReaderPageSlot) {
        val st = _reader.value
        val key = st.mangaKey ?: return
        val targetSize = readerTargetSize ?: return
        viewModelScope.launch {
            val currentPages = _reader.value.webtoonSegments.firstOrNull { it.chapter.id == slot.chapterId }?.pages ?: st.pages
            imageController.retryPage(
                slot = slot,
                currentPages = currentPages,
                targetSize = targetSize,
                onRefreshManifestOnce = {
                    runCatching {
                        val res = services.repository.pages(key.sourceId, slot.chapterId, forceRefresh = true)
                        val refreshed = res.value.pages
                        val slotChapter = _reader.value.chapters.firstOrNull { it.id == slot.chapterId }
                            ?: _reader.value.webtoonSegments.firstOrNull { it.chapter.id == slot.chapterId }?.chapter
                        if (slotChapter != null) {
                            syncChapterManifestIfFresh(key, slotChapter, res, forceRefresh = true)
                        }
                        _reader.update { cur ->
                            val updatedSegments = cur.webtoonSegments.map { seg ->
                                if (seg.chapter.id == slot.chapterId) {
                                    if (refreshed.isEmpty()) {
                                        seg.copy(content = SegmentContent.Unavailable)
                                    } else {
                                        seg.copy(content = SegmentContent.Ready(refreshed))
                                    }
                                } else {
                                    seg
                                }
                            }
                            if (cur.currentChapter?.id == slot.chapterId) {
                                if (refreshed.isEmpty()) {
                                    cur.copy(
                                        content = ChapterContent.Empty(isStale = cur.isStaleManifest),
                                        currentPageIndex = 0,
                                        chromeVisible = true,
                                        autoScrollPlaying = false,
                                        webtoonSegments = updatedSegments,
                                    )
                                } else {
                                    cur.copy(
                                        content = ChapterContent.Ready(refreshed, isStale = cur.isStaleManifest),
                                        currentPageIndex = cur.currentPageIndex.coerceIn(0, refreshed.lastIndex),
                                        webtoonSegments = updatedSegments,
                                    )
                                }
                            } else if (updatedSegments != cur.webtoonSegments) {
                                cur.copy(webtoonSegments = updatedSegments)
                            } else {
                                cur
                            }
                        }
                        refreshed
                    }.getOrNull()
                },
            )
        }
    }

    fun updateImagePlan(
        visibleIndices: List<Int>,
        viewportCenterIndex: Float,
        targetSize: ImageTargetSize,
    ) {
        readerTargetSize = targetSize
        val st = _reader.value
        val key = st.mangaKey ?: return
        val chapter = st.currentChapter ?: return
        val pages = st.pages
        if (pages.isEmpty()) return

        val prefetchAllowed = _settings.value.prefetch && isUnmeteredNetwork.value
        val nearEnd = visibleIndices.isNotEmpty() && visibleIndices.max() >= (pages.lastIndex - 2)
        val curStates = imageController.pageStates.value
        val allVisibleReady = visibleIndices.isNotEmpty() && visibleIndices.all { idx ->
            val url = pages.getOrNull(idx) ?: return@all false
            curStates[ReaderImageKey(url, targetSize.width, targetSize.height)] is PageImageState.Ready
        }
        val strictNext = st.strictNewerIncompleteNext
        val isWebtoonMode = st.mode == ReaderMode.WEBTOON

        val planSequence = ++imagePlanSequence
        viewModelScope.launch {
            var nextChapterId: String? = null
            var nextPage1Url: String? = null
            if (prefetchAllowed && nearEnd && allVisibleReady && strictNext != null) {
                nextChapterId = strictNext.id
                val nextRes = runCatching {
                    services.repository.pages(key.sourceId, strictNext.id, forceRefresh = false)
                }.getOrNull()
                if (nextRes != null) {
                    syncChapterManifestIfFresh(key, strictNext, nextRes, forceRefresh = false)
                }
                nextPage1Url = nextRes?.value?.pages?.firstOrNull()
            }

            imageController.setHdTilesEnabled(isWebtoonMode)
            imageController.updatePlan(
                chapterId = chapter.id,
                sequence = planSequence,
                pages = pages,
                visibleIndices = visibleIndices,
                viewportCenterIndex = viewportCenterIndex,
                targetSize = targetSize,
                prefetchEnabled = prefetchAllowed,
                nextChapterId = nextChapterId,
                nextChapterFirstPageUrl = nextPage1Url,
                cacheEnabled = services.isAutoDiskCachingAllowed(),
            )
        }
    }

    fun ensureNextWebtoonSegmentLoaded() {
        val st = _reader.value
        if (st.mode != ReaderMode.WEBTOON || !st.hasAuthoritativeChapterList) return
        val key = st.mangaKey ?: return
        val lastSeg = st.webtoonSegments.lastOrNull() ?: return
        if (lastSeg.isLoading || lastSeg.error != null || lastSeg.isUnavailable) return
        val nextChapterIndex = lastSeg.chapterIndex - 1
        val nextChapter = st.chapters.getOrNull(nextChapterIndex) ?: return
        if (st.webtoonSegments.any { it.chapter.id == nextChapter.id }) return

        val placeholder = ReaderChapterSegment(
            chapterIndex = nextChapterIndex,
            chapter = nextChapter,
            content = SegmentContent.Loading(),
        )
        _reader.update { it.copy(webtoonSegments = it.webtoonSegments + placeholder) }

        webtoonSegmentJob = viewModelScope.launch {
            try {
                val res = services.repository.pages(key.sourceId, nextChapter.id, forceRefresh = false)
                val pages = res.value.pages
                syncChapterManifestIfFresh(key, nextChapter, res, forceRefresh = false)
                _reader.update { cur ->
                    if (cur.mangaKey != key) return@update cur
                    if (cur.webtoonSegments.none { it.chapter.id == nextChapter.id }) return@update cur
                    cur.copy(
                        webtoonSegments = cur.webtoonSegments.map { seg ->
                            if (seg.chapter.id == nextChapter.id) {
                                if (pages.isNotEmpty()) {
                                    seg.copy(content = SegmentContent.Ready(pages))
                                } else {
                                    seg.copy(content = SegmentContent.Unavailable)
                                }
                            } else seg
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _reader.update { cur ->
                    if (cur.mangaKey != key) return@update cur
                    if (cur.webtoonSegments.none { it.chapter.id == nextChapter.id }) return@update cur
                    cur.copy(
                        webtoonSegments = cur.webtoonSegments.map { seg ->
                            if (seg.chapter.id == nextChapter.id) {
                                seg.copy(content = SegmentContent.Failed(t.message ?: "Could not load chapter"))
                            } else seg
                        },
                    )
                }
            }
        }
    }

    fun retryWebtoonSegment(chapterId: String) {
        val st = _reader.value
        val key = st.mangaKey ?: return
        if (st.webtoonSegments.none { it.chapter.id == chapterId }) return
        _reader.update { cur ->
            cur.copy(
                webtoonSegments = cur.webtoonSegments.map { seg ->
                    if (seg.chapter.id == chapterId) {
                        seg.copy(content = SegmentContent.Loading(previousPages = seg.pages))
                    } else seg
                },
            )
        }
        webtoonSegmentJob?.cancel()
        webtoonSegmentJob = viewModelScope.launch {
            try {
                val res = services.repository.pages(key.sourceId, chapterId, forceRefresh = true)
                val pages = res.value.pages
                val segChapter = st.chapters.firstOrNull { it.id == chapterId }
                    ?: st.webtoonSegments.firstOrNull { it.chapter.id == chapterId }?.chapter
                if (segChapter != null) {
                    syncChapterManifestIfFresh(key, segChapter, res, forceRefresh = true)
                }
                _reader.update { cur ->
                    if (cur.mangaKey != key) return@update cur
                    if (cur.webtoonSegments.none { it.chapter.id == chapterId }) return@update cur
                    cur.copy(
                        webtoonSegments = cur.webtoonSegments.map { seg ->
                            if (seg.chapter.id == chapterId) {
                                if (pages.isNotEmpty()) {
                                    seg.copy(content = SegmentContent.Ready(pages))
                                } else {
                                    seg.copy(content = SegmentContent.Unavailable)
                                }
                            } else seg
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _reader.update { cur ->
                    if (cur.mangaKey != key) return@update cur
                    if (cur.webtoonSegments.none { it.chapter.id == chapterId }) return@update cur
                    cur.copy(
                        webtoonSegments = cur.webtoonSegments.map { seg ->
                            if (seg.chapter.id == chapterId) {
                                seg.copy(content = SegmentContent.Failed(t.message ?: "Could not load chapter"))
                            } else seg
                        },
                    )
                }
            }
        }
    }

    fun updateWebtoonImagePlan(
        flatPages: List<String>,
        visibleFlatPageIndices: List<Int>,
        viewportCenterFlatPageIndex: Float,
        targetSize: ImageTargetSize,
    ) {
        readerTargetSize = targetSize
        if (flatPages.isEmpty()) return
        val st = _reader.value
        val key = st.mangaKey ?: return
        val hasWebtoonSegments = st.webtoonSegments.isNotEmpty()
        val cacheHit = if (hasWebtoonSegments) {
            st.webtoonSegments === cachedWebtoonSegmentsRef && webtoonFlatSlotMeta.size == flatPages.size
        } else {
            val ch = st.currentChapter
            ch != null &&
                cachedWebtoonSegmentsRef == null &&
                cachedWebtoonSingleChapterId == ch.id &&
                cachedWebtoonSinglePagesRef === st.pages &&
                webtoonFlatSlotMeta.size == flatPages.size
        }
        if (!cacheHit) {
            val segments = if (hasWebtoonSegments) {
                st.webtoonSegments
            } else if (st.currentChapter != null && st.pages.isNotEmpty()) {
                listOf(ReaderChapterSegment(st.currentChapterIndex, st.currentChapter!!, SegmentContent.Ready(st.pages)))
            } else {
                emptyList()
            }
            val meta = ArrayList<Pair<Chapter, Int>>(flatPages.size)
            val counts = HashMap<String, Int>(segments.size)
            for (seg in segments) {
                counts[seg.chapter.id] = seg.pages.size
                for (i in seg.pages.indices) {
                    meta.add(seg.chapter to i)
                }
            }
            webtoonFlatSlotMeta = meta
            webtoonChapterPageCounts = counts
            if (hasWebtoonSegments) {
                cachedWebtoonSegmentsRef = st.webtoonSegments
                cachedWebtoonSingleChapterId = null
                cachedWebtoonSinglePagesRef = null
            } else {
                cachedWebtoonSegmentsRef = null
                cachedWebtoonSingleChapterId = st.currentChapter?.id
                cachedWebtoonSinglePagesRef = st.pages
            }
        }
        val prefetchAllowed = _settings.value.prefetch && isUnmeteredNetwork.value
        val isWebtoonMode = st.mode == ReaderMode.WEBTOON
        val planSequence = ++imagePlanSequence
        viewModelScope.launch {
            imageController.setHdTilesEnabled(isWebtoonMode)
            imageController.updatePlan(
                chapterId = "webtoon:${key.sourceId}:${key.mangaId}",
                sequence = planSequence,
                pages = flatPages,
                visibleIndices = visibleFlatPageIndices,
                viewportCenterIndex = viewportCenterFlatPageIndex,
                targetSize = targetSize,
                prefetchEnabled = prefetchAllowed,
                nextChapterId = null,
                nextChapterFirstPageUrl = null,
                cacheEnabled = services.isAutoDiskCachingAllowed(),
            )
        }
        if (visibleFlatPageIndices.isNotEmpty() && visibleFlatPageIndices.max() >= (flatPages.lastIndex - 2)) {
            ensureNextWebtoonSegmentLoaded()
        }
    }

    fun onWebtoonActivePositionChanged(
        chapterIndex: Int,
        pageIndex: Int,
        offsetFraction: Float,
        scrollPx: Float,
        threshold24DpPx: Float,
        isLeadingReady: Boolean,
    ) {
        val st = _reader.value
        val seg = st.webtoonSegments.firstOrNull { it.chapterIndex == chapterIndex }
        if (seg == null) {
            onVisiblePositionChanged(pageIndex, offsetFraction, scrollPx, threshold24DpPx, isLeadingReady)
            return
        }
        if (chapterIndex != st.currentChapterIndex) {
            if (chapterIndex < st.currentChapterIndex && st.currentChapter != null && st.pages.isNotEmpty()) {
                val key = st.mangaKey
                if (key != null) {
                    val curChapter = st.currentChapter!!
                    val completedOld = PendingCheckpoint(
                        sourceId = key.sourceId,
                        mangaId = key.mangaId,
                        chapterId = curChapter.id,
                        mangaTitle = st.mangaTitle,
                        coverUrl = st.coverUrl,
                        chapterTitle = curChapter.title,
                        chapterNumber = curChapter.number,
                        chapterTotal = st.chapters.size.takeIf { st.hasAuthoritativeChapterList && it > 0 },
                        chaptersSyncedAtMs = if (st.hasAuthoritativeChapterList) clockMs() else 0L,
                        pageIndex = st.pages.lastIndex,
                        pageCount = st.pages.size,
                        offsetFraction = 0.9999f,
                        completed = true,
                        scrollPx = pendingCheckpoint?.scrollPx ?: lastPersistedScrollPx,
                        clearGeneration = historyClearGeneration,
                    )
                    viewModelScope.launch { flushSpecificCheckpoint(completedOld) }
                }
            } else {
                val snap = pendingCheckpoint
                if (snap != null) {
                    viewModelScope.launch { flushSpecificCheckpoint(snap) }
                }
            }
            clearPendingCheckpointState(resetPosition = true)
            _reader.update { cur ->
                cur.copy(
                    currentChapterIndex = chapterIndex,
                    content = ChapterContent.Ready(seg.pages, isStale = cur.isStaleManifest),
                    currentPageIndex = pageIndex.coerceIn(0, (seg.pages.size - 1).coerceAtLeast(0)),
                    chapterEndReached = false,
                    restore = null,
                )
            }
        }
        onVisiblePositionChanged(pageIndex, offsetFraction, scrollPx, threshold24DpPx, isLeadingReady)
    }

    private fun patchHistoryAndBrowseMetadata(updates: List<MangaChapterMetaUpdate>) {
        if (updates.isEmpty()) return
        val byManga = HashMap<MangaKey, MangaChapterMetaUpdate>(updates.size)
        for (u in updates) {
            byManga[MangaKey(u.sourceId, u.mangaId)] = u
        }
        _history.update { st ->
            var changed = false
            val nextItems = st.items.map { item ->
                val u = byManga[MangaKey(item.sourceId, item.mangaId)] ?: return@map item
                val nextTotal = if (u.chapterTotal != null && u.syncedAtMs >= item.chaptersSyncedAtMs) {
                    u.chapterTotal
                } else {
                    item.chapterTotal
                }
                val nextSynced = maxOf(item.chaptersSyncedAtMs, u.syncedAtMs)
                val nextCover = if (!u.coverUrl.isNullOrBlank() && item.coverUrl.isBlank()) u.coverUrl else item.coverUrl
                val sameChapter = u.chapterId == null || u.chapterId == item.chapterId
                val nextTitle = if (sameChapter && !u.chapterTitle.isNullOrBlank()) u.chapterTitle else item.chapterTitle
                val nextNumber = if (sameChapter && u.chapterNumber != null) u.chapterNumber else item.chapterNumber
                if (nextTotal != item.chapterTotal ||
                    nextSynced != item.chaptersSyncedAtMs ||
                    nextCover != item.coverUrl ||
                    nextTitle != item.chapterTitle ||
                    nextNumber != item.chapterNumber
                ) {
                    changed = true
                    item.copy(
                        chapterTotal = nextTotal,
                        chaptersSyncedAtMs = nextSynced,
                        coverUrl = nextCover,
                        chapterTitle = nextTitle,
                        chapterNumber = nextNumber,
                    )
                } else {
                    item
                }
            }
            if (changed) st.copy(items = nextItems) else st
        }
        _browse.update { st ->
            val latest = st.latestHistory ?: return@update st
            val u = byManga[MangaKey(latest.sourceId, latest.mangaId)] ?: return@update st
            val nextTotal = if (u.chapterTotal != null && u.syncedAtMs >= latest.chaptersSyncedAtMs) {
                u.chapterTotal
            } else {
                latest.chapterTotal
            }
            val nextSynced = maxOf(latest.chaptersSyncedAtMs, u.syncedAtMs)
            val nextCover = if (!u.coverUrl.isNullOrBlank() && latest.coverUrl.isBlank()) u.coverUrl else latest.coverUrl
            val sameChapter = u.chapterId == null || u.chapterId == latest.chapterId
            val nextTitle = if (sameChapter && !u.chapterTitle.isNullOrBlank()) u.chapterTitle else latest.chapterTitle
            val nextNumber = if (sameChapter && u.chapterNumber != null) u.chapterNumber else latest.chapterNumber
            if (nextTotal != latest.chapterTotal ||
                nextSynced != latest.chaptersSyncedAtMs ||
                nextCover != latest.coverUrl ||
                nextTitle != latest.chapterTitle ||
                nextNumber != latest.chapterNumber
            ) {
                st.copy(
                    latestHistory = latest.copy(
                        chapterTotal = nextTotal,
                        chaptersSyncedAtMs = nextSynced,
                        coverUrl = nextCover,
                        chapterTitle = nextTitle,
                        chapterNumber = nextNumber,
                    ),
                )
            } else {
                st
            }
        }
    }

    private suspend fun recordDetailsMetadataForHistory(
        key: MangaKey,
        details: MangaDetails,
        chapters: List<Chapter>,
        isFresh: Boolean,
    ) {
        val existing = _history.value.items.firstOrNull { it.sourceId == key.sourceId && it.mangaId == key.mangaId }
            ?: _browse.value.latestHistory?.takeIf { it.sourceId == key.sourceId && it.mangaId == key.mangaId }
        val matched = existing?.let { e -> chapters.firstOrNull { it.id == e.chapterId } }
        val validCover = details.cover.takeIf { isValidHttpsImageUrl(it) }
        val update = MangaChapterMetaUpdate(
            sourceId = key.sourceId,
            mangaId = key.mangaId,
            chapterId = matched?.id,
            chapterTitle = matched?.title,
            chapterNumber = matched?.number,
            chapterTotal = chapters.size,
            syncedAtMs = if (isFresh) clockMs() else 0L,
            coverUrl = validCover,
        )
        runCatching { services.history.updateMangaMetadataBatch(listOf(update), notify = false) }
        patchHistoryAndBrowseMetadata(listOf(update))
    }

    private fun syncHistoryChapters(
        entries: List<HistoryCheckpoint>,
        explicitPull: Boolean,
    ) {
        if (entries.isEmpty()) return
        val now = clockMs()
        val cooldownMs = if (explicitPull) HISTORY_PULL_COOLDOWN_MS else HISTORY_PASSIVE_SYNC_TTL_MS
        val maxItems = if (explicitPull) 15 else 12
        val candidates = entries
            .asSequence()
            .distinctBy { MangaKey(it.sourceId, it.mangaId) }
            .filter { entry ->
                val key = MangaKey(entry.sourceId, entry.mangaId)
                val blockedUntil = sourceRateLimitUntilMs[entry.sourceId] ?: 0L
                if (now < blockedUntil) return@filter false
                val needsCover = entry.coverUrl.isBlank() && key !in attemptedCoverBackfillKeys
                val needsMeta = entry.chapterTotal == null ||
                    entry.chapterNumber == null ||
                    entry.chaptersSyncedAtMs == 0L ||
                    (now - entry.chaptersSyncedAtMs) >= cooldownMs
                needsCover || needsMeta
            }
            .take(maxItems)
            .toList()
        if (candidates.isEmpty()) return
        historyChapterSyncJob?.cancel()
        val syncGen = ++historySyncGeneration
        historyChapterSyncJob = viewModelScope.launch {
            _history.update { it.copy(isSyncingChapters = true) }
            try {
                if (!explicitPull) delay(MIN_REFRESH_SPINNER_MS)
                for (batch in candidates.chunked(3)) {
                    val batchUpdates = coroutineScope {
                        batch.map { entry ->
                            async {
                                val key = MangaKey(entry.sourceId, entry.mangaId)
                                val blockedUntil = sourceRateLimitUntilMs[entry.sourceId] ?: 0L
                                if (clockMs() < blockedUntil) return@async null
                                val details = try {
                                    if (explicitPull) {
                                        // Only a pull-to-refresh or the refresh button spends requests.
                                        if (entry.coverUrl.isBlank()) attemptedCoverBackfillKeys.add(key)
                                        services.repository.details(
                                            source = key.sourceId,
                                            mangaId = key.mangaId,
                                            forceRefresh = true,
                                        ).value
                                    } else {
                                        // Passive sync never touches the network: it fills metadata from
                                        // data the user already loaded and leaves the rest to an explicit
                                        // refresh, so browsing History is not background traffic.
                                        services.repository.cachedDetails(key.sourceId, key.mangaId)
                                            ?: return@async null
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: ApiException.RateLimited) {
                                    sourceRateLimitUntilMs[entry.sourceId] = clockMs() + RATE_LIMIT_COOLDOWN_MS
                                    return@async null
                                } catch (_: Throwable) {
                                    return@async null
                                }
                                val deduped = deduplicateChapters(details.chapters)
                                val matched = deduped.firstOrNull { it.id == entry.chapterId }
                                val validCover = details.cover.takeIf { isValidHttpsImageUrl(it) }
                                MangaChapterMetaUpdate(
                                    sourceId = key.sourceId,
                                    mangaId = key.mangaId,
                                    chapterId = matched?.id,
                                    chapterTitle = matched?.title,
                                    chapterNumber = matched?.number,
                                    chapterTotal = deduped.size,
                                    // Force-refresh results are authoritative; cache hits are at most
                                    // TTL-old, so both may stamp the sync time.
                                    syncedAtMs = clockMs(),
                                    coverUrl = validCover,
                                )
                            }
                        }.awaitAll().filterNotNull()
                    }
                    if (batchUpdates.isNotEmpty()) {
                        runCatching { services.history.updateMangaMetadataBatch(batchUpdates, notify = false) }
                        patchHistoryAndBrowseMetadata(batchUpdates)
                    }
                }
            } finally {
                // A newer sync may already have taken over the spinner.
                if (syncGen == historySyncGeneration) {
                    _history.update { it.copy(isSyncingChapters = false) }
                }
            }
        }
    }

    fun onVisiblePositionChanged(
        pageIndex: Int,
        offsetFraction: Float,
        scrollPx: Float,
        threshold24DpPx: Float,
        isLeadingSlotReady: Boolean,
    ) {
        val st = _reader.value
        val key = st.mangaKey ?: return
        val chapter = st.currentChapter ?: return
        if (st.pages.isEmpty() || pageIndex !in st.pages.indices) return

        _reader.update { cur ->
            if (cur.currentPageIndex != pageIndex) cur.copy(currentPageIndex = pageIndex) else cur
        }

        // Wait until restore completes and only save ready pages
        val pendingRestore = st.restore
        if (pendingRestore != null && !pendingRestore.isRereadPending) return
        if (!isLeadingSlotReady) return

        val existing = st.historyByChapterId[chapter.id]
        val wasRereadPending = pendingRestore?.isRereadPending == true
        val completed = when {
            wasRereadPending && pageIndex == 0 -> false
            wasRereadPending -> false
            else -> existing?.completed ?: false
        }
        if (wasRereadPending && pageIndex == 0) {
            _reader.update { it.copy(restore = null) }
        }

        val now = clockMs()
        val candidate = PendingCheckpoint(
            sourceId = key.sourceId,
            mangaId = key.mangaId,
            chapterId = chapter.id,
            mangaTitle = st.mangaTitle,
            coverUrl = st.coverUrl,
            chapterTitle = chapter.title,
            chapterNumber = chapter.number,
            chapterTotal = st.chapters.size.takeIf { st.hasAuthoritativeChapterList && it > 0 },
            chaptersSyncedAtMs = if (st.hasAuthoritativeChapterList) now else 0L,
            pageIndex = pageIndex,
            pageCount = st.pages.size,
            offsetFraction = if (st.mode == ReaderMode.WEBTOON) offsetFraction else 0f,
            completed = completed,
            scrollPx = scrollPx,
            clearGeneration = historyClearGeneration,
        )
        pendingCheckpoint = candidate
        val isFirstForVisit = lastPersistedSignature == null
        val movedEnoughForPeriodic = (now - lastPersistedAtMs >= 2000L) &&
            (pageIndex != lastPersistedPageIndex || abs(scrollPx - lastPersistedScrollPx) >= threshold24DpPx)

        if (isFirstForVisit || movedEnoughForPeriodic) {
            viewModelScope.launch {
                flushSpecificCheckpoint(candidate)
            }
        }

        settleFlushEvents.tryEmit(candidate)
    }

    fun onReaderForwardEndReached(lastPageReady: Boolean) {
        val st = _reader.value
        val key = st.mangaKey ?: return
        val chapter = st.currentChapter ?: return
        if (st.pages.isEmpty() || !lastPageReady) return
        if (st.chapterEndReached) return

        val now = clockMs()
        val completedCheckpoint = PendingCheckpoint(
            sourceId = key.sourceId,
            mangaId = key.mangaId,
            chapterId = chapter.id,
            mangaTitle = st.mangaTitle,
            coverUrl = st.coverUrl,
            chapterTitle = chapter.title,
            chapterNumber = chapter.number,
            chapterTotal = st.chapters.size.takeIf { st.hasAuthoritativeChapterList && it > 0 },
            chaptersSyncedAtMs = if (st.hasAuthoritativeChapterList) now else 0L,
            pageIndex = st.pages.lastIndex,
            pageCount = st.pages.size,
            offsetFraction = if (st.mode == ReaderMode.WEBTOON) 0.9999f else 0f,
            completed = true,
            scrollPx = pendingCheckpoint?.scrollPx ?: lastPersistedScrollPx,
            clearGeneration = historyClearGeneration,
        )
        pendingCheckpoint = completedCheckpoint
        viewModelScope.launch {
            flushSpecificCheckpoint(completedCheckpoint)
        }

        val nextTarget = st.strictNewerIncompleteNext
        val shouldAutoNext = _settings.value.autoNext && nextTarget != null
        _reader.update { cur ->
            cur.copy(
                chapterEndReached = true,
                chromeVisible = true,
                autoNextStatus = if (shouldAutoNext) AutoNextStatus.LOADING else AutoNextStatus.IDLE,
                autoNextError = null,
                autoScrollPlaying = if (shouldAutoNext) cur.autoScrollPlaying else false,
            )
        }
        if (_settings.value.autoNext && nextTarget != null) {
            attemptAutoNext(nextTarget, keepPlaying = st.autoScrollPlaying)
        }
    }

    fun onUserBacktrackedFromEnd() {
        if (_reader.value.chapterEndReached) {
            autoNextJob?.cancel()
            _reader.update {
                it.copy(
                    chapterEndReached = false,
                    autoNextStatus = AutoNextStatus.IDLE,
                    autoNextError = null,
                )
            }
        }
    }

    fun retryAutoNext() {
        val st = _reader.value
        val nextTarget = st.strictNewerIncompleteNext ?: return
        _reader.update {
            it.copy(autoNextStatus = AutoNextStatus.LOADING, autoNextError = null)
        }
        attemptAutoNext(nextTarget, keepPlaying = false)
    }

    private fun attemptAutoNext(nextChapter: Chapter, keepPlaying: Boolean) {
        autoNextJob?.cancel()
        val st = _reader.value
        val key = st.mangaKey ?: return
        val targetSize = readerTargetSize
        val targetIdx = st.chapters.indexOfFirst { it.id == nextChapter.id }
        if (targetIdx < 0) return

        autoNextJob = viewModelScope.launch {
            try {
                val pagesRes = services.repository.pages(key.sourceId, nextChapter.id, forceRefresh = false)
                val pages = pagesRes.value.pages
                syncChapterManifestIfFresh(key, nextChapter, pagesRes, forceRefresh = false)
                if (pages.isEmpty()) {
                    _reader.update {
                        it.copy(
                            autoScrollPlaying = false,
                            autoNextStatus = AutoNextStatus.FAILED,
                            autoNextError = "Next chapter has no readable pages",
                        )
                    }
                    return@launch
                }
                if (targetSize != null) {
                    imageController.updatePlan(
                        chapterId = nextChapter.id,
                        sequence = ++imagePlanSequence,
                        pages = listOf(pages.first()),
                        visibleIndices = listOf(0),
                        viewportCenterIndex = 0f,
                        targetSize = targetSize,
                        prefetchEnabled = false,
                        nextChapterId = null,
                        nextChapterFirstPageUrl = null,
                        cacheEnabled = services.isAutoDiskCachingAllowed(),
                    )
                    val firstKey = ReaderImageKey(pages.first(), targetSize.width, targetSize.height)
                    val readyOrError = withTimeoutOrNull(35_000L) {
                        imageController.pageStates.first { map ->
                            val s = map[firstKey]
                            s is PageImageState.Ready || s is PageImageState.Error
                        }[firstKey]
                    }
                    if (readyOrError == null) {
                        _reader.update {
                            it.copy(
                                autoScrollPlaying = false,
                                autoNextStatus = AutoNextStatus.FAILED,
                                autoNextError = "Next chapter preview timed out",
                            )
                        }
                        return@launch
                    }
                    if (readyOrError is PageImageState.Error) {
                        _reader.update {
                            it.copy(
                                autoScrollPlaying = false,
                                autoNextStatus = AutoNextStatus.FAILED,
                                autoNextError = readyOrError.message,
                            )
                        }
                        return@launch
                    }
                }
                switchChapter(
                    targetIndex = targetIdx,
                    isReread = false,
                    preserveAutoScroll = keepPlaying,
                    preserveChromeHidden = keepPlaying && _settings.value.autoHideControls,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _reader.update {
                    it.copy(
                        autoScrollPlaying = false,
                        autoNextStatus = AutoNextStatus.FAILED,
                        autoNextError = t.message ?: "Could not load next chapter",
                    )
                }
            }
        }
    }

    fun setReaderChromeVisible(visible: Boolean) {
        _reader.update { it.copy(chromeVisible = visible) }
    }

    fun toggleReaderChrome() {
        _reader.update { it.copy(chromeVisible = !it.chromeVisible) }
    }

    fun setZoomActive(active: Boolean) {
        _reader.update { it.copy(zoomActive = active) }
    }

    fun setAutoScrollPlaying(playing: Boolean) {
        val st = _reader.value
        if (playing) {
            val autoHide = _settings.value.autoHideControls
            _reader.update {
                it.copy(
                    autoScrollPlaying = true,
                    chromeVisible = if (autoHide) false else it.chromeVisible,
                )
            }
        } else {
            _reader.update { it.copy(autoScrollPlaying = false) }
        }
    }

    fun cycleReaderMode() {
        val modes = ReaderMode.entries
        val next = modes[(modes.indexOf(_reader.value.mode) + 1) % modes.size]
        setReaderMode(next)
    }

    fun setChaptersOverlayVisible(visible: Boolean) {
        _reader.update {
            it.copy(
                showChaptersOverlay = visible,
                autoScrollPlaying = if (visible) false else it.autoScrollPlaying,
            )
        }
    }

    fun jumpToPage(pageIndex: Int) {
        val st = _reader.value
        if (st.pages.isEmpty()) return
        val clamped = pageIndex.coerceIn(0, st.pages.lastIndex)
        _reader.update {
            it.copy(
                currentPageIndex = clamped,
                zoomActive = false,
                autoScrollPlaying = false,
                chapterEndReached = false,
                restore = it.nextRestore(clamped, 0f, isRereadPending = false),
            )
        }
    }

    fun onReaderAppBackgrounded() {
        val st = _reader.value
        if (st.mangaKey != null) {
            _reader.update { it.copy(autoScrollPlaying = false) }
            viewModelScope.launch {
                imageController.cancelSpeculation()
                flushPendingCheckpoint()
            }
        }
    }

    fun navigateBack() {
        val st = _reader.value
        if (_settingsSheet.value.open) {
            closeSettingsSheet()
            return
        }
        val stack = _backStack.value
        if (stack.lastOrNull() is AppRoute.Reader) {
            if (st.showChaptersOverlay) {
                _reader.update { it.copy(showChaptersOverlay = false) }
                return
            }
            exitReaderToDetails(unavailableNotice = null)
            return
        }
        val top = stack.lastOrNull()
        if (top is AppRoute.Browse && _browse.value.searchExpanded) {
            setBrowseSearchExpanded(false)
            return
        }
        if (top == AppRoute.History && _history.value.searchExpanded) {
            setHistorySearchExpanded(false)
            return
        }
        if (top is AppRoute.Details && _details.value.selectingChapters) {
            clearChapterSelection(exitMode = true)
            return
        }
        if (stack.size > 1) {
            if (top == AppRoute.History) {
                historyChapterSyncJob?.cancel()
            }
            _backStack.update { it.dropLast(1) }
            val newTop = _backStack.value.lastOrNull()
            if (newTop is AppRoute.Details && detailsHistoryDirty) {
                detailsHistoryDirty = false
                _details.value.mangaKey?.let { k ->
                    viewModelScope.launch {
                        pendingFlushJob?.join()
                        refreshDetailsHistory(k)
                    }
                }
            } else if (newTop == AppRoute.Sources || newTop == AppRoute.History) {
                // Only a pending write can make the continue card / history list stale, so a plain
                // visit back leaves loaded pages and scroll position alone.
                val hadWrites = latestHistoryDirty
                latestHistoryDirty = false
                val reloadHistoryList = hadWrites && newTop == AppRoute.History
                if (hadWrites) {
                    viewModelScope.launch {
                        pendingFlushJob?.join()
                        val latest = runCatching { services.history.latestGlobal() }.getOrNull()
                        _browse.update { it.copy(latestHistory = latest) }
                        if (reloadHistoryList) {
                            loadHistory(refresh = true)
                        }
                    }
                }
            }
        }
    }

    private fun exitReaderToDetails(unavailableNotice: String?) {
        readerSessionJob?.cancel()
        autoNextJob?.cancel()
        manifestJob?.cancel()
        modeObserveJob?.cancel()
        webtoonSegmentJob?.cancel()
        settleFlushEvents.tryEmit(null)
        val snapshot = pendingCheckpoint
        pendingCheckpoint = null
        lastPersistedSignature = null
        webtoonFlatSlotMeta = emptyList()
        webtoonChapterPageCounts = emptyMap()
        cachedWebtoonSegmentsRef = null
        cachedWebtoonSingleChapterId = null
        cachedWebtoonSinglePagesRef = null
        _reader.value = ReaderUiState()
        if (unavailableNotice != null) {
            _details.update { it.copy(unavailableNotice = unavailableNotice) }
        }
        _backStack.update { stack ->
            val dropped = stack.dropLastWhile { it is AppRoute.Reader }
            if (dropped.isEmpty()) listOf(AppRoute.Sources) else dropped
        }
        val shouldRefreshDetails = detailsHistoryDirty && _backStack.value.lastOrNull() is AppRoute.Details
        if (shouldRefreshDetails) {
            detailsHistoryDirty = false
        }
        pendingFlushJob = viewModelScope.launch {
            if (snapshot != null) {
                flushSpecificCheckpoint(snapshot)
            }
            if (shouldRefreshDetails) {
                _details.value.mangaKey?.let { refreshDetailsHistory(it) }
            }
            imageController.cancelAllAndClearState()
        }
    }

    suspend fun flushPendingCheckpoint(): Boolean {
        val snap = pendingCheckpoint ?: return true
        return flushSpecificCheckpoint(snap)
    }

    private fun PendingCheckpoint.toHistoryCheckpoint(
        updatedAtMs: Long,
        coverFallback: String = "",
    ): HistoryCheckpoint = HistoryCheckpoint(
        sourceId = sourceId,
        mangaId = mangaId,
        chapterId = chapterId,
        mangaTitle = mangaTitle,
        chapterTitle = chapterTitle,
        pageIndex = pageIndex,
        pageCount = pageCount,
        offsetFraction = offsetFraction,
        completed = completed,
        updatedAtMs = updatedAtMs,
        coverUrl = coverUrl.ifEmpty { coverFallback },
        chapterNumber = chapterNumber,
        chapterTotal = chapterTotal,
        chaptersSyncedAtMs = chaptersSyncedAtMs,
    )

    private suspend fun flushSpecificCheckpoint(cp: PendingCheckpoint): Boolean {
        latestHistoryDirty = true
        return historyWriteMutex.withLock {
            if (cp.clearGeneration != historyClearGeneration) {
                return@withLock true
            }
            val sig = "${cp.sourceId}|${cp.mangaId}|${cp.chapterId}|${cp.pageIndex}|${cp.pageCount}|${(cp.offsetFraction * 1000).toInt()}|${cp.completed}|${cp.chapterTotal}|${cp.chaptersSyncedAtMs}"
            if (sig == lastPersistedSignature) {
                return@withLock true
            }
            val now = clockMs()
            val entry = cp.toHistoryCheckpoint(now)
            try {
                services.history.upsertCheckpoint(entry)
                lastPersistedSignature = sig
                lastPersistedAtMs = now
                lastPersistedPageIndex = cp.pageIndex
                lastPersistedScrollPx = cp.scrollPx
                _reader.update { it.copy(saveWarning = null) }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                _reader.update { it.copy(saveWarning = "Progress couldn't be saved") }
                false
            }
        }
    }

    fun openSettingsSheet(fromReader: Boolean) {
        if (fromReader) {
            _reader.update { it.copy(autoScrollPlaying = false) }
        }
        val lastKnownBytes = _settingsSheet.value.cacheSizeBytes
            ?: _cacheManagerState.value.snapshot?.totalBytes
        _settingsSheet.value = SettingsSheetUiState(
            open = true,
            showPerMangaMode = fromReader,
            cacheSizeBytes = lastKnownBytes,
            cacheFeedback = null,
        )
        viewModelScope.launch {
            val size = services.combinedCacheSizeBytes()
            _settingsSheet.update { it.copy(cacheSizeBytes = size) }
        }
    }

    fun closeSettingsSheet() {
        _settingsSheet.update { it.copy(open = false) }
    }

    fun setAutoNext(enabled: Boolean) {
        if (!enabled) {
            autoNextJob?.cancel()
            _reader.update {
                it.copy(autoNextStatus = AutoNextStatus.IDLE, autoNextError = null)
            }
        }
        viewModelScope.launch { services.preferences.setAutoNext(enabled) }
    }

    fun setPrefetch(enabled: Boolean) {
        viewModelScope.launch {
            services.preferences.setPrefetch(enabled)
            if (!enabled) {
                imageController.cancelSpeculation()
            }
        }
    }

    fun setAutoScrollSeconds(seconds: Int) {
        viewModelScope.launch { services.preferences.setAutoScrollSeconds(seconds) }
    }

    fun setImageScaleType(type: ImageScaleType) {
        viewModelScope.launch { services.preferences.setImageScaleType(type) }
    }

    // The resolver reads DnsConfig per new connection, so these apply without rebuilding clients.
    fun setDnsEnabled(enabled: Boolean) {
        viewModelScope.launch { services.preferences.setDnsEnabled(enabled) }
    }

    fun setDnsProvider(provider: DnsProvider) {
        viewModelScope.launch { services.preferences.setDnsProvider(provider) }
    }

    fun setDnsCustomEndpoints(endpoints: List<String>) {
        viewModelScope.launch { services.preferences.setDnsCustomEndpoints(endpoints) }
    }

    fun setAutoHideControls(enabled: Boolean) {
        viewModelScope.launch {
            services.preferences.setAutoHideControls(enabled)
            if (!enabled && _reader.value.mangaKey != null) {
                _reader.update { it.copy(chromeVisible = true) }
            }
        }
    }

    fun setReduceMotion(enabled: Boolean) {
        viewModelScope.launch { services.preferences.setReduceMotion(enabled) }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        viewModelScope.launch { services.preferences.setKeepScreenOn(enabled) }
    }

    fun setFullscreen(enabled: Boolean) {
        viewModelScope.launch { services.preferences.setFullscreen(enabled) }
    }

    fun setCacheEnabled(enabled: Boolean) {
        viewModelScope.launch {
            services.preferences.setCacheEnabled(enabled)
            services.setCachePolicyState(
                cacheEnabled = enabled,
                cacheOnUnmeteredOnly = _settings.value.cacheOnUnmeteredOnly,
                maxCacheSizeMb = _settings.value.maxCacheSizeMb,
                clearCacheOnClose = _settings.value.clearCacheOnClose,
            )
        }
    }

    fun setClearCacheOnClose(enabled: Boolean) {
        viewModelScope.launch {
            services.preferences.setClearCacheOnClose(enabled)
            services.setCachePolicyState(
                cacheEnabled = _settings.value.cacheEnabled,
                cacheOnUnmeteredOnly = _settings.value.cacheOnUnmeteredOnly,
                maxCacheSizeMb = _settings.value.maxCacheSizeMb,
                clearCacheOnClose = enabled,
            )
        }
    }

    fun setCacheOnUnmeteredOnly(enabled: Boolean) {
        viewModelScope.launch {
            services.preferences.setCacheOnUnmeteredOnly(enabled)
            services.setCachePolicyState(
                cacheEnabled = _settings.value.cacheEnabled,
                cacheOnUnmeteredOnly = enabled,
                maxCacheSizeMb = _settings.value.maxCacheSizeMb,
                clearCacheOnClose = _settings.value.clearCacheOnClose,
            )
        }
    }

    fun setMaxCacheSizeMb(sizeMb: Int) {
        viewModelScope.launch {
            services.preferences.setMaxCacheSizeMb(sizeMb)
            services.setCachePolicyState(
                cacheEnabled = _settings.value.cacheEnabled,
                cacheOnUnmeteredOnly = _settings.value.cacheOnUnmeteredOnly,
                maxCacheSizeMb = sizeMb,
                clearCacheOnClose = _settings.value.clearCacheOnClose,
            )
            services.enforceCacheBudget()
            if (_settingsSheet.value.open) {
                val size = services.combinedCacheSizeBytes()
                _settingsSheet.update { it.copy(cacheSizeBytes = size) }
            }
            if (_backStack.value.lastOrNull() == AppRoute.CacheManager || _cacheManagerState.value.snapshot != null) {
                val snap = services.inspectCacheSnapshot()
                _cacheManagerState.update { it.copy(snapshot = snap) }
            }
        }
    }

    fun toggleFullscreenFromShortcut() {
        if (_backStack.value.lastOrNull() !is AppRoute.Reader) return
        setFullscreen(!_settings.value.fullscreen)
    }

    fun setReaderMode(mode: ReaderMode) {
        val key = _reader.value.mangaKey ?: return
        viewModelScope.launch { services.preferences.setReaderMode(key, mode) }
    }

    fun clearAutoCaches() = clearCaches()

    fun clearCaches() {
        viewModelScope.launch {
            _settingsSheet.update { it.copy(clearingCache = true, cacheFeedback = null) }
            var feedback = "Could not clear cache."
            try {
                if (services.clearAutoCaches().isSuccess) {
                    feedback = "Auto-cache cleared. Saved offline chapters kept."
                }
                val newSize = runCatching { services.combinedCacheSizeBytes() }
                    .getOrElse { _settingsSheet.value.cacheSizeBytes ?: 0L }
                _settingsSheet.update { it.copy(cacheSizeBytes = newSize) }
                if (_cacheManagerState.value.snapshot != null) {
                    val snap = runCatching { services.inspectCacheSnapshot() }.getOrNull()
                    if (snap != null) {
                        _cacheManagerState.update { it.copy(snapshot = snap) }
                    }
                }
            } finally {
                _settingsSheet.update { it.copy(clearingCache = false, cacheFeedback = feedback) }
            }
        }
    }

    fun cacheChapterLocal(chapter: Chapter, forceRefresh: Boolean = false) {
        val d = _details.value
        val key = d.mangaKey ?: return
        val title = d.details?.title?.takeIf { it.isNotBlank() } ?: d.seedTitle
        val cover = d.details?.cover?.takeIf { it.isNotBlank() } ?: d.seedCover
        val details = d.details
        viewModelScope.launch {
            if (details != null) {
                runCatching { services.cacheManager.syncSeriesManifest(key.sourceId, details) }
            }
            services.cacheManager.enqueueLocalChapter(
                mangaKey = key,
                mangaTitle = title,
                coverUrl = cover,
                chapter = chapter,
                forceRefresh = forceRefresh,
            )
        }
    }

    fun cancelChapterLocal(chapterId: String) {
        val key = _details.value.mangaKey ?: return
        services.cacheManager.cancelLocalChapter(key, chapterId)
    }

    fun deleteChapterLocal(chapterId: String) {
        val key = _details.value.mangaKey ?: return
        viewModelScope.launch {
            services.cacheManager.deleteLocalChapter(key, chapterId)
        }
    }

    fun cacheSeriesLocal() {
        val d = _details.value
        val key = d.mangaKey ?: return
        if (d.chapters.isEmpty()) return
        val title = d.details?.title?.takeIf { it.isNotBlank() } ?: d.seedTitle
        val cover = d.details?.cover?.takeIf { it.isNotBlank() } ?: d.seedCover
        val details = d.details
        viewModelScope.launch {
            if (details != null) {
                runCatching { services.cacheManager.syncSeriesManifest(key.sourceId, details) }
            }
            services.cacheManager.enqueueLocalSeries(key, title, cover, d.chapters)
        }
    }

    fun cancelSeriesLocal() {
        val key = _details.value.mangaKey ?: return
        services.cacheManager.cancelLocalSeries(key)
    }

    fun deleteSeriesLocal() {
        val key = _details.value.mangaKey ?: return
        viewModelScope.launch {
            services.cacheManager.deleteLocalSeries(key)
        }
    }

    fun openCacheManager() {
        closeSettingsSheet()
        _backStack.update { stack ->
            if (stack.lastOrNull() == AppRoute.CacheManager) stack else stack + AppRoute.CacheManager
        }
        refreshCacheManager()
    }

    fun refreshCacheManager() {
        cacheRefreshJob?.cancel()
        val gen = ++cacheRefreshGeneration
        cacheRefreshJob = viewModelScope.launch {
            val startedAtMs = currentTimeMillis()
            _cacheManagerState.update { it.copy(isLoading = true) }
            try {
                val snap = runCatching { services.inspectCacheSnapshot() }.getOrNull()
                if (gen != cacheRefreshGeneration) return@launch
                val remaining = MIN_REFRESH_SPINNER_MS - (currentTimeMillis() - startedAtMs)
                if (remaining > 0L) delay(remaining)
                if (gen != cacheRefreshGeneration) return@launch
                _cacheManagerState.update {
                    it.copy(
                        isLoading = false,
                        snapshot = snap ?: it.snapshot,
                    )
                }
            } finally {
                if (gen == cacheRefreshGeneration) {
                    _cacheManagerState.update { if (it.isLoading) it.copy(isLoading = false) else it }
                }
            }
        }
    }

    fun deleteCachedImage(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        image: CachedImageEntry,
    ) {
        runCacheManagerAction(
            workingKey = "img|$sourceId|$mangaId|$chapterId|${image.pageIndex}",
            feedbackOnSuccess = "Removed cached page ${image.pageIndex + 1}.",
            feedbackOnError = "Could not remove cached page.",
            patchSnapshot = { snap -> patchSnapshotRemoveImage(snap, sourceId, mangaId, chapterId, image) },
        ) {
            services.cacheManager.deleteCachedImage(sourceId, mangaId, chapterId, image)
        }
    }

    fun deleteCachedChapter(
        sourceId: String,
        mangaId: String,
        chapterId: String,
    ) {
        runCacheManagerAction(
            workingKey = "ch|$sourceId|$mangaId|$chapterId",
            feedbackOnSuccess = "Removed cached chapter.",
            feedbackOnError = "Could not remove cached chapter.",
            patchSnapshot = { snap -> patchSnapshotRemoveChapter(snap, sourceId, mangaId, chapterId) },
        ) {
            services.cacheManager.deleteCachedChapter(sourceId, mangaId, chapterId)
        }
    }

    fun deleteCachedSeries(
        sourceId: String,
        mangaId: String,
    ) {
        runCacheManagerAction(
            workingKey = "series|$sourceId|$mangaId",
            feedbackOnSuccess = "Removed cached series.",
            feedbackOnError = "Could not remove cached series.",
            patchSnapshot = { snap -> patchSnapshotRemoveSeries(snap, sourceId, mangaId) },
        ) {
            services.cacheManager.deleteCachedSeries(sourceId, mangaId)
        }
    }

    fun deleteOtherCacheCategory(category: OtherCacheCategory) {
        val label = when (category) {
            OtherCacheCategory.COVER -> "covers & thumbnails"
            OtherCacheCategory.METADATA -> "API response cache"
            OtherCacheCategory.SYSTEM -> "auto-cache"
        }
        runCacheManagerAction(
            workingKey = "other_cat|${category.name}",
            feedbackOnSuccess = "Cleared $label.",
            feedbackOnError = "Could not clear $label.",
            patchSnapshot = { snap -> patchSnapshotRemoveOtherCategory(snap, category) },
        ) {
            services.cacheManager.deleteOtherCategory(category)
        }
    }

    fun deleteOtherCacheEntry(entry: CachedOtherEntry) {
        runCacheManagerAction(
            workingKey = "other|${entry.key}",
            feedbackOnSuccess = "Removed ${entry.label}.",
            feedbackOnError = "Could not remove ${entry.label}.",
            patchSnapshot = { snap -> patchSnapshotRemoveOtherEntry(snap, entry) },
        ) {
            services.cacheManager.deleteOtherEntry(entry)
        }
    }

    fun clearAutoCachesFromManager() {
        runCacheManagerAction(
            workingKey = "clear_auto",
            feedbackOnSuccess = "Auto-cache cleared. Saved offline chapters kept.",
            feedbackOnError = "Could not clear auto-cache.",
        ) {
            services.clearAutoCaches().getOrThrow()
        }
    }

    fun clearAllLocalChaptersFromManager() {
        runCacheManagerAction(
            workingKey = "clear_local",
            feedbackOnSuccess = "All saved offline chapters deleted.",
            feedbackOnError = "Could not delete saved chapters.",
        ) {
            services.clearLocalChapters().getOrThrow()
        }
    }

    fun clearAllCachesFromManager() {
        runCacheManagerAction(
            workingKey = "clear_all",
            feedbackOnSuccess = "All caches and saved chapters cleared.",
            feedbackOnError = "Could not clear caches.",
        ) {
            services.clearAllCaches().getOrThrow()
        }
    }

    fun cleanDanglingCache() {
        viewModelScope.launch {
            _cacheManagerState.update { it.copy(workingKey = "prune_dangling", feedback = null) }
            try {
                val prune = runCatching { services.pruneDanglingData() }.getOrNull()
                val snap = runCatching { services.inspectCacheSnapshot() }.getOrNull()
                val totalBytes = snap?.totalBytes
                    ?: runCatching { services.combinedCacheSizeBytes() }
                        .getOrElse { _settingsSheet.value.cacheSizeBytes ?: 0L }
                val msg = if (prune == null) {
                    "Could not clean unused data."
                } else {
                    val total = prune.prunedImageRows + prune.prunedChapterRows + prune.prunedMangaRows
                    if (total == 0) "No unused or dangling entries found."
                    else "Cleaned ${prune.prunedImageRows} images, ${prune.prunedChapterRows} chapters, ${prune.prunedMangaRows} series."
                }
                _cacheManagerState.update {
                    it.copy(
                        isLoading = false,
                        snapshot = snap ?: it.snapshot,
                        feedback = msg,
                    )
                }
                _settingsSheet.update { it.copy(cacheSizeBytes = totalBytes) }
            } finally {
                _cacheManagerState.update {
                    if (it.workingKey == "prune_dangling") it.copy(workingKey = null) else it
                }
            }
        }
    }

    fun syncSeriesInCacheManager(sourceId: String, mangaId: String) {
        runCacheManagerAction(
            workingKey = "sync_series|$sourceId|$mangaId",
            feedbackOnSuccess = "Synced series metadata & chapters.",
            feedbackOnError = "Could not sync series metadata.",
        ) {
            services.repository.details(sourceId, mangaId, forceRefresh = true)
        }
    }

    private fun runCacheManagerAction(
        workingKey: String,
        feedbackOnSuccess: String,
        feedbackOnError: String,
        patchSnapshot: ((CacheSnapshot) -> CacheSnapshot)? = null,
        block: suspend () -> Unit,
    ) {
        viewModelScope.launch {
            _cacheManagerState.update { it.copy(workingKey = workingKey, feedback = null) }
            try {
                val result = runCatching { block() }
                val currentSnap = _cacheManagerState.value.snapshot
                val snap = if (result.isSuccess && patchSnapshot != null && currentSnap != null) {
                    patchSnapshot(currentSnap)
                } else {
                    runCatching { services.inspectCacheSnapshot() }.getOrNull()
                }
                val totalBytes = snap?.totalBytes
                    ?: runCatching { services.combinedCacheSizeBytes() }
                        .getOrElse { _settingsSheet.value.cacheSizeBytes ?: 0L }
                _cacheManagerState.update {
                    it.copy(
                        isLoading = false,
                        snapshot = snap ?: it.snapshot,
                        feedback = if (result.isSuccess) feedbackOnSuccess else feedbackOnError,
                    )
                }
                _settingsSheet.update { it.copy(cacheSizeBytes = totalBytes) }
            } finally {
                _cacheManagerState.update {
                    if (it.workingKey == workingKey) it.copy(workingKey = null) else it
                }
            }
        }
    }

    private fun patchSnapshotRemoveImage(
        snap: CacheSnapshot,
        sourceId: String,
        mangaId: String,
        chapterId: String,
        image: CachedImageEntry,
    ): CacheSnapshot {
        var removedBytes = 0L
        var removedLocal = false
        val newSeries = snap.seriesGroups.mapNotNull { series ->
            if (series.sourceId != sourceId || series.mangaId != mangaId) return@mapNotNull series
            val newChapters = series.chapters.mapNotNull { ch ->
                if (ch.chapterId != chapterId) return@mapNotNull ch
                val target = ch.images.firstOrNull { it.pageIndex == image.pageIndex } ?: return@mapNotNull ch
                removedBytes = target.bytes
                removedLocal = target.isLocal
                val newImages = ch.images.filterNot { it.pageIndex == image.pageIndex }
                if (newImages.isEmpty()) null else ch.copy(
                    cachedPages = newImages.size,
                    totalBytes = (ch.totalBytes - removedBytes).coerceAtLeast(0L),
                    isLocalComplete = ch.isLocalComplete && !removedLocal,
                    images = newImages,
                )
            }
            if (newChapters.isEmpty() && series.coverBytes == 0L && series.detailsMetadataBytes == 0L) {
                null
            } else {
                series.copy(
                    totalBytes = (series.totalBytes - removedBytes).coerceAtLeast(0L),
                    localChapterCount = newChapters.count { it.isLocalComplete },
                    autoChapterCount = newChapters.count { !it.isLocalComplete },
                    chapters = newChapters,
                )
            }
        }
        if (removedBytes == 0L && newSeries == snap.seriesGroups) return snap
        return snap.copy(
            seriesGroups = newSeries,
            localBytes = if (removedLocal) (snap.localBytes - removedBytes).coerceAtLeast(0L) else snap.localBytes,
            autoImageBytes = if (!removedLocal) (snap.autoImageBytes - removedBytes).coerceAtLeast(0L) else snap.autoImageBytes,
            totalBytes = (snap.totalBytes - removedBytes).coerceAtLeast(0L),
        )
    }

    private fun patchSnapshotRemoveChapter(
        snap: CacheSnapshot,
        sourceId: String,
        mangaId: String,
        chapterId: String,
    ): CacheSnapshot {
        var removedLocalBytes = 0L
        var removedAutoBytes = 0L
        var removedTotal = 0L
        val newSeries = snap.seriesGroups.mapNotNull { series ->
            if (series.sourceId != sourceId || series.mangaId != mangaId) return@mapNotNull series
            val target = series.chapters.firstOrNull { it.chapterId == chapterId } ?: return@mapNotNull series
            removedTotal = target.totalBytes
            removedLocalBytes = target.images.filter { it.isLocal }.sumOf { it.bytes }
            removedAutoBytes = (removedTotal - removedLocalBytes).coerceAtLeast(0L)
            val newChapters = series.chapters.filterNot { it.chapterId == chapterId }
            if (newChapters.isEmpty() && series.coverBytes == 0L && series.detailsMetadataBytes == 0L) {
                null
            } else {
                series.copy(
                    totalBytes = (series.totalBytes - removedTotal).coerceAtLeast(0L),
                    localChapterCount = newChapters.count { it.isLocalComplete },
                    autoChapterCount = newChapters.count { !it.isLocalComplete },
                    chapters = newChapters,
                )
            }
        }
        if (removedTotal == 0L && newSeries == snap.seriesGroups) return snap
        return snap.copy(
            seriesGroups = newSeries,
            localBytes = (snap.localBytes - removedLocalBytes).coerceAtLeast(0L),
            autoImageBytes = (snap.autoImageBytes - removedAutoBytes).coerceAtLeast(0L),
            totalBytes = (snap.totalBytes - removedTotal).coerceAtLeast(0L),
        )
    }

    private fun patchSnapshotRemoveSeries(
        snap: CacheSnapshot,
        sourceId: String,
        mangaId: String,
    ): CacheSnapshot {
        val target = snap.seriesGroups.firstOrNull { it.sourceId == sourceId && it.mangaId == mangaId } ?: return snap
        val removedLocalBytes = target.chapters.sumOf { ch -> ch.images.filter { it.isLocal }.sumOf { it.bytes } }
        val removedAutoBytes = (target.chapters.sumOf { it.totalBytes } - removedLocalBytes).coerceAtLeast(0L)
        val removedMetadataBytes = target.detailsMetadataBytes
        val removedCoverBytes = target.coverBytes
        return snap.copy(
            seriesGroups = snap.seriesGroups.filterNot { it.sourceId == sourceId && it.mangaId == mangaId },
            localBytes = (snap.localBytes - removedLocalBytes).coerceAtLeast(0L),
            autoImageBytes = (snap.autoImageBytes - removedAutoBytes).coerceAtLeast(0L),
            metadataBytes = (snap.metadataBytes - removedMetadataBytes).coerceAtLeast(0L),
            otherSystemBytes = (snap.otherSystemBytes - removedCoverBytes).coerceAtLeast(0L),
            totalBytes = (snap.totalBytes - target.totalBytes).coerceAtLeast(0L),
        )
    }

    private fun patchSnapshotRemoveOtherCategory(
        snap: CacheSnapshot,
        category: OtherCacheCategory,
    ): CacheSnapshot {
        val removedBytes = snap.otherEntries.filter { it.category == category }.sumOf { it.bytes }
        val newOther = snap.otherEntries.filterNot { it.category == category }
        if (newOther.size == snap.otherEntries.size) return snap
        return snap.copy(
            otherEntries = newOther,
            metadataBytes = if (category == OtherCacheCategory.METADATA) (snap.metadataBytes - removedBytes).coerceAtLeast(0L) else snap.metadataBytes,
            otherSystemBytes = if (category != OtherCacheCategory.METADATA) (snap.otherSystemBytes - removedBytes).coerceAtLeast(0L) else snap.otherSystemBytes,
            totalBytes = (snap.totalBytes - removedBytes).coerceAtLeast(0L),
        )
    }

    private fun patchSnapshotRemoveOtherEntry(
        snap: CacheSnapshot,
        entry: CachedOtherEntry,
    ): CacheSnapshot {
        val target = snap.otherEntries.firstOrNull { it.key == entry.key } ?: return snap
        val newOther = snap.otherEntries.filterNot { it.key == entry.key }
        return snap.copy(
            otherEntries = newOther,
            metadataBytes = if (target.category == OtherCacheCategory.METADATA) (snap.metadataBytes - target.bytes).coerceAtLeast(0L) else snap.metadataBytes,
            otherSystemBytes = if (target.category != OtherCacheCategory.METADATA) (snap.otherSystemBytes - target.bytes).coerceAtLeast(0L) else snap.otherSystemBytes,
            totalBytes = (snap.totalBytes - target.bytes).coerceAtLeast(0L),
        )
    }

    fun openCachedChapterOffline(
        series: CachedSeriesGroup,
        chapter: CachedChapterGroup,
        startPageIndex: Int = 0,
    ) {
        val key = MangaKey(series.sourceId, series.mangaId)
        detailsJob?.cancel()
        viewModelScope.launch {
            val localDetails = runCatching {
                services.cacheManager.readOfflineSeriesDetails(series.sourceId, series.mangaId)
            }.getOrNull()
            val baseDetails = localDetails ?: MangaDetails(
                id = series.mangaId,
                title = series.title.ifBlank { series.mangaId },
                cover = series.coverUrl,
                sourceId = series.sourceId,
                description = "",
                authors = emptyList(),
                status = "",
                genres = emptyList(),
                chapters = series.chapters.map {
                    Chapter(
                        id = it.chapterId,
                        title = it.chapterTitle.ifBlank { "Chapter" },
                        number = it.chapterNumber,
                        date = "",
                        ago = "",
                    )
                },
            )
            val targetFallback = Chapter(
                id = chapter.chapterId,
                title = chapter.chapterTitle.ifBlank { "Chapter" },
                number = chapter.chapterNumber,
                date = "",
                ago = "",
            )
            val rawChapters = if (baseDetails.chapters.any { it.id == chapter.chapterId }) {
                baseDetails.chapters
            } else {
                listOf(targetFallback) + baseDetails.chapters
            }
            val deduped = deduplicateChapters(rawChapters)
            val targetIndex = deduped.indexOfFirst { it.id == chapter.chapterId }.coerceAtLeast(0)
            val historyMap = runCatching {
                services.history.entriesForManga(key.sourceId, key.mangaId)
            }.getOrDefault(emptyMap())
            val latest = historyMap.values.latestCheckpoint()
            val (action, unavailable) = resolveDetailsPrimaryAction(deduped, historyMap, latest)
            val resolvedTitle = baseDetails.title.ifBlank { series.title.ifBlank { series.mangaId } }
            val resolvedCover = baseDetails.cover.ifBlank { series.coverUrl }
            detailsHistoryDirty = false
            _details.value = DetailsUiState(
                mangaKey = key,
                seedTitle = resolvedTitle,
                seedCover = resolvedCover,
                details = baseDetails,
                chapters = deduped,
                historyByChapterId = historyMap,
                latestForManga = latest,
                primaryAction = action,
                unavailableNotice = unavailable,
                phase = LoadPhase.IDLE,
                isStaleSavedData = true,
                error = null,
            )
            _backStack.update { stack ->
                val base = stack.filterNot { it is AppRoute.Reader || it is AppRoute.Details }
                base + AppRoute.Details(key) + AppRoute.Reader(key)
            }
            val seedCheckpoint = if (startPageIndex > 0) {
                val existing = historyMap[chapter.chapterId]
                HistoryCheckpoint(
                    sourceId = key.sourceId,
                    mangaId = key.mangaId,
                    chapterId = chapter.chapterId,
                    mangaTitle = resolvedTitle,
                    chapterTitle = deduped[targetIndex].title,
                    pageIndex = startPageIndex,
                    pageCount = chapter.totalPages.coerceAtLeast(startPageIndex + 1),
                    offsetFraction = 0f,
                    completed = existing?.completed ?: false,
                    updatedAtMs = existing?.updatedAtMs ?: clockMs(),
                    coverUrl = resolvedCover,
                    chapterNumber = deduped[targetIndex].number,
                    chapterTotal = existing?.chapterTotal,
                    chaptersSyncedAtMs = existing?.chaptersSyncedAtMs ?: 0L,
                )
            } else {
                null
            }
            val fallbackUrls = chapter.images
                .sortedBy { it.pageIndex }
                .mapNotNull { it.url.takeIf(String::isNotBlank) }
            startReaderSession(
                mangaKey = key,
                mangaTitle = resolvedTitle,
                coverUrl = resolvedCover,
                chapters = deduped,
                targetIndex = targetIndex,
                isReread = false,
                heroOriginKey = null,
                seedCheckpoint = seedCheckpoint,
                fallbackPages = fallbackUrls,
                hasAuthoritativeChapterList = false,
            )
        }
    }
}
