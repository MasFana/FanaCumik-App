package com.masfana.fanacumik

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.PlatformContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

internal sealed interface AppRoute {
    data object Sources : AppRoute
    data class Browse(val sourceId: String) : AppRoute
    data object History : AppRoute
    data class Details(val mangaKey: MangaKey) : AppRoute
    data class Reader(val mangaKey: MangaKey) : AppRoute
}

internal fun chapterHeroKey(sourceId: String, mangaId: String, chapterId: String): String =
    "chapter_title|$sourceId|$mangaId|$chapterId"

internal fun deduplicateChapters(chapters: List<Chapter>): List<Chapter> {
    if (chapters.size <= 1) return chapters
    val seenIds = HashSet<String>(chapters.size)
    return chapters.filter { seenIds.add(it.id) }
}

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
    val isInitialLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isAppending: Boolean = false,
    val initialError: String? = null,
    val appendError: String? = null,
    val latestHistory: HistoryCheckpoint? = null,
)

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
    val isLoading: Boolean = false,
    val isStaleSavedData: Boolean = false,
    val error: String? = null,
)

internal data class HistoryUiState(
    val items: List<HistoryCheckpoint> = emptyList(),
    val searchQuery: String = "",
    val searchExpanded: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val error: String? = null,
    val clearSuccess: Boolean = false,
)

internal enum class AutoNextStatus {
    IDLE,
    LOADING,
    FAILED,
}

internal data class RestoreTarget(
    val pageIndex: Int,
    val offsetFraction: Float,
    val isRereadPending: Boolean,
)

internal data class ReaderUiState(
    val mangaKey: MangaKey? = null,
    val mangaTitle: String = "",
    val coverUrl: String = "",
    val chapters: List<Chapter> = emptyList(),
    val currentChapterIndex: Int = -1,
    val mode: ReaderMode = ReaderMode.WEBTOON,
    val isLoadingManifest: Boolean = false,
    val isStaleManifest: Boolean = false,
    val manifestError: String? = null,
    val pages: List<String> = emptyList(),
    val currentPageIndex: Int = 0,
    val zoomActive: Boolean = false,
    val chromeVisible: Boolean = true,
    val autoScrollPlaying: Boolean = false,
    val chapterEndReached: Boolean = false,
    val autoNextStatus: AutoNextStatus = AutoNextStatus.IDLE,
    val autoNextError: String? = null,
    val restoreTarget: RestoreTarget? = null,
    val restoreGeneration: Long = 0L,
    val saveWarning: String? = null,
    val heroOriginKey: String? = null,
    val showChaptersOverlay: Boolean = false,
    val historyByChapterId: Map<String, HistoryCheckpoint> = emptyMap(),
    val webtoonSegments: List<ReaderChapterSegment> = emptyList(),
) {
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

internal class MangaAppViewModel(
    private val services: AppServices,
    platformContext: PlatformContext,
    private val clockMs: () -> Long = { currentTimeMillis() },
) : ViewModel() {
    val imageController = ReaderImageController(
        imageLoader = services.imageLoader,
        platformContext = platformContext,
        scope = viewModelScope,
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

    val isUnmeteredNetwork: StateFlow<Boolean> = services.isUnmeteredNetwork

    private var browseJob: Job? = null
    private var searchDebounceJob: Job? = null
    private var browseGeneration: Long = 0L

    private var detailsJob: Job? = null
    private var manifestJob: Job? = null
    private var autoNextJob: Job? = null
    private var modeObserveJob: Job? = null
    private var webtoonSegmentJob: Job? = null
    private var coverBackfillJob: Job? = null
    private val attemptedCoverBackfillKeys = HashSet<MangaKey>()
    private var readerTargetSize: ImageTargetSize? = null

    private val historyWriteMutex = Mutex()
    private var historyClearGeneration: Long = 0L

    private data class PendingCheckpoint(
        val sourceId: String,
        val mangaId: String,
        val chapterId: String,
        val mangaTitle: String,
        val coverUrl: String,
        val chapterTitle: String,
        val pageIndex: Int,
        val pageCount: Int,
        val offsetFraction: Float,
        val completed: Boolean,
        val scrollPx: Float,
        val clearGeneration: Long,
    )

    private var pendingCheckpoint: PendingCheckpoint? = null
    private var lastPersistedSignature: String? = null
    private var lastPersistedAtMs: Long = 0L
    private var lastPersistedScrollPx: Float = 0f
    private var lastPersistedPageIndex: Int = -1
    private var settleFlushJob: Job? = null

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
            services.history.revision.collectLatest {
                refreshHistoryIndicators()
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
        val latest = runCatching { services.history.latestGlobal() }.getOrNull()
        _browse.update { it.copy(latestHistory = latest) }
        if (latest != null) backfillMissingHistoryCovers(listOf(latest))

        val detailsKey = _details.value.mangaKey
        if (detailsKey != null) {
            val map = runCatching {
                services.history.entriesForManga(detailsKey.sourceId, detailsKey.mangaId)
            }.getOrNull()
            if (map != null) {
                val latestManga = map.values.maxWithOrNull(
                    compareBy<HistoryCheckpoint> { it.updatedAtMs }.thenBy { it.chapterId },
                )
                _details.update { st ->
                    val (action, _) = resolveDetailsPrimaryAction(st.chapters, map, latestManga)
                    st.copy(
                        historyByChapterId = map,
                        latestForManga = latestManga,
                        primaryAction = action ?: st.primaryAction,
                    )
                }
            }
        }

        val readerKey = _reader.value.mangaKey
        if (readerKey != null) {
            val map = runCatching {
                services.history.entriesForManga(readerKey.sourceId, readerKey.mangaId)
            }.getOrNull()
            if (map != null) {
                _reader.update { it.copy(historyByChapterId = map) }
            }
        }

        if (_backStack.value.lastOrNull() == AppRoute.History) {
            loadHistory(refresh = true)
        }
    }

    fun loadSources(forceRefresh: Boolean = false) {
        viewModelScope.launch {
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
            _browse.update { st ->
                if (reset) {
                    st.copy(
                        isInitialLoading = st.items.isEmpty() || !forceRefresh,
                        isRefreshing = forceRefresh && st.items.isNotEmpty(),
                        isAppending = false,
                        initialError = null,
                        appendError = null,
                        items = if (forceRefresh) st.items else emptyList(),
                        nextPage = 1,
                        hasMore = true,
                    )
                } else {
                    st.copy(isAppending = true, appendError = null)
                }
            }
            try {
                val res = if (trimmed.isEmpty()) {
                    services.repository.latest(sourceId, targetPage, forceRefresh)
                } else {
                    services.repository.search(sourceId, trimmed, targetPage, forceRefresh)
                }
                if (gen != browseGeneration) return@launch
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
                        isInitialLoading = false,
                        isRefreshing = false,
                        isAppending = false,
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
                        st.copy(
                            isInitialLoading = false,
                            isRefreshing = false,
                            initialError = message,
                        )
                    } else {
                        st.copy(
                            isAppending = false,
                            appendError = message,
                        )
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
        _details.value = DetailsUiState(
            mangaKey = key,
            seedTitle = seedTitle,
            seedCover = seedCover,
            unavailableNotice = unavailableNotice,
            isLoading = true,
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
        detailsJob = viewModelScope.launch {
            _details.update { it.copy(isLoading = true, error = null) }
            try {
                val res = services.repository.details(key.sourceId, key.mangaId, forceRefresh)
                val deduped = deduplicateChapters(res.value.chapters)
                val historyMap = runCatching {
                    services.history.entriesForManga(key.sourceId, key.mangaId)
                }.getOrDefault(emptyMap())
                val latest = historyMap.values.maxWithOrNull(
                    compareBy<HistoryCheckpoint> { it.updatedAtMs }.thenBy { it.chapterId },
                )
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
                        isLoading = false,
                        isStaleSavedData = res.isStaleSavedData,
                        error = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _details.update { st ->
                    if (st.mangaKey != key) return@update st
                    st.copy(
                        isLoading = false,
                        error = t.message ?: "Could not load manga details.",
                    )
                }
            }
        }
    }

    fun openHistoryScreen() {
        _history.update { it.copy(searchExpanded = false, searchQuery = "") }
        _backStack.update { it + AppRoute.History }
        loadHistory(refresh = true)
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

    fun loadHistory(refresh: Boolean) {
        viewModelScope.launch {
            if (refresh) {
                _history.update { it.copy(isLoading = true, error = null) }
            } else {
                val cur = _history.value
                if (cur.isLoading || cur.isLoadingMore || !cur.hasMore) return@launch
                _history.update { it.copy(isLoadingMore = true, error = null) }
            }
            try {
                val offset = if (refresh) 0 else _history.value.items.size
                val page = services.history.listRecent(limit = 50, offset = offset)
                _history.update { st ->
                    val merged = if (refresh) page else st.items + page
                    st.copy(
                        items = merged,
                        isLoading = false,
                        isLoadingMore = false,
                        hasMore = page.size >= 50,
                        error = null,
                    )
                }
                backfillMissingHistoryCovers(page)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _history.update {
                    it.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        error = "Could not load reading history",
                    )
                }
            }
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            historyWriteMutex.withLock {
                historyClearGeneration += 1L
                pendingCheckpoint = null
                lastPersistedSignature = null
                settleFlushJob?.cancel()
                runCatching { services.history.clearAll() }
            }
            _history.update {
                it.copy(items = emptyList(), hasMore = false, error = null, clearSuccess = true)
            }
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
        }
    }

    fun deleteHistoryEntry(entry: HistoryCheckpoint) {
        viewModelScope.launch {
            historyWriteMutex.withLock {
                val pending = pendingCheckpoint
                if (pending != null &&
                    pending.sourceId == entry.sourceId &&
                    pending.mangaId == entry.mangaId
                ) {
                    pendingCheckpoint = null
                    lastPersistedSignature = null
                    settleFlushJob?.cancel()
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
        }
    }

    fun continueFromBrowse() {
        val cp = _browse.value.latestHistory ?: return
        val key = MangaKey(cp.sourceId, cp.mangaId)
        _details.value = DetailsUiState(
            mangaKey = key,
            seedTitle = cp.mangaTitle,
            seedCover = cp.coverUrl,
            isLoading = true,
        )
        _backStack.update { stack ->
            stack.filterNot { it is AppRoute.Reader || it is AppRoute.Details } + AppRoute.Details(key)
        }
        detailsJob?.cancel()
        detailsJob = viewModelScope.launch {
            try {
                val res = services.repository.details(key.sourceId, key.mangaId, forceRefresh = false)
                val deduped = deduplicateChapters(res.value.chapters)
                val historyMap = runCatching {
                    services.history.entriesForManga(key.sourceId, key.mangaId)
                }.getOrDefault(emptyMap())
                val latest = historyMap.values.maxWithOrNull(
                    compareBy<HistoryCheckpoint> { it.updatedAtMs }.thenBy { it.chapterId },
                ) ?: cp
                val (action, unavailable) = resolveDetailsPrimaryAction(deduped, historyMap, latest)
                _details.update { st ->
                    st.copy(
                        details = res.value,
                        chapters = deduped,
                        historyByChapterId = historyMap,
                        latestForManga = latest,
                        primaryAction = action,
                        unavailableNotice = unavailable,
                        isLoading = false,
                        isStaleSavedData = res.isStaleSavedData,
                        error = null,
                    )
                }
                if (cp.coverUrl.isBlank() && res.value.cover.isNotBlank()) {
                    runCatching { services.history.upsertCheckpoint(cp.copy(coverUrl = res.value.cover)) }
                }
                if (unavailable == null && action != null && action.label != "Read again") {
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
                _details.update {
                    it.copy(
                        isLoading = false,
                        error = t.message ?: "Could not load manga details.",
                    )
                }
            }
        }
    }

    fun openFromHistory(checkpoint: HistoryCheckpoint) {
        val key = MangaKey(checkpoint.sourceId, checkpoint.mangaId)
        _details.value = DetailsUiState(
            mangaKey = key,
            seedTitle = checkpoint.mangaTitle,
            seedCover = checkpoint.coverUrl,
            isLoading = true,
        )
        val placeholderChapter = Chapter(
            id = checkpoint.chapterId,
            title = checkpoint.chapterTitle,
            number = 0.0,
            date = "",
            ago = "",
        )
        _backStack.update { stack ->
            val base = stack.filterNot { it is AppRoute.Reader || it is AppRoute.Details }
            base + AppRoute.Details(key) + AppRoute.Reader(key)
        }
        startReaderSession(
            mangaKey = key,
            mangaTitle = checkpoint.mangaTitle,
            coverUrl = checkpoint.coverUrl,
            chapters = listOf(placeholderChapter),
            targetIndex = 0,
            isReread = false,
            heroOriginKey = null,
            seedCheckpoint = checkpoint,
        )
        detailsJob?.cancel()
        detailsJob = viewModelScope.launch {
            try {
                val res = services.repository.details(key.sourceId, key.mangaId, forceRefresh = false)
                val deduped = deduplicateChapters(res.value.chapters)
                val historyMap = runCatching {
                    services.history.entriesForManga(key.sourceId, key.mangaId)
                }.getOrDefault(emptyMap())
                val latest = historyMap.values.maxWithOrNull(
                    compareBy<HistoryCheckpoint> { it.updatedAtMs }.thenBy { it.chapterId },
                )
                val (action, unavailable) = resolveDetailsPrimaryAction(deduped, historyMap, latest)
                _details.update { st ->
                    st.copy(
                        details = res.value,
                        chapters = deduped,
                        historyByChapterId = historyMap,
                        latestForManga = latest,
                        primaryAction = action,
                        unavailableNotice = unavailable,
                        isLoading = false,
                        isStaleSavedData = res.isStaleSavedData,
                        error = null,
                    )
                }
                if (checkpoint.coverUrl.isBlank() && res.value.cover.isNotBlank()) {
                    runCatching { services.history.upsertCheckpoint(checkpoint.copy(coverUrl = res.value.cover)) }
                }
                val matchIdx = deduped.indexOfFirst { it.id == checkpoint.chapterId }
                if (matchIdx < 0) {
                    // Saved chapter is missing from fresh list: drop back to Details with notice
                    exitReaderToDetails(unavailableNotice = "Saved chapter is no longer available")
                } else {
                    _reader.update { st ->
                        if (st.mangaKey == key && st.currentChapter?.id == checkpoint.chapterId) {
                            val updatedSegments = if (st.webtoonSegments.any { it.chapter.id == checkpoint.chapterId }) {
                                st.webtoonSegments.map { seg ->
                                    if (seg.chapter.id == checkpoint.chapterId) seg.copy(chapterIndex = matchIdx) else seg
                                }
                            } else {
                                st.webtoonSegments
                            }
                            st.copy(
                                mangaTitle = res.value.title,
                                coverUrl = res.value.cover.ifBlank { st.coverUrl },
                                chapters = deduped,
                                currentChapterIndex = matchIdx,
                                historyByChapterId = historyMap,
                                webtoonSegments = updatedSegments,
                            )
                        } else st
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _details.update {
                    it.copy(
                        isLoading = false,
                        error = t.message ?: "Could not load manga details.",
                    )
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
    ) {
        modeObserveJob?.cancel()
        modeObserveJob = viewModelScope.launch {
            services.preferences.readerModeFor(mangaKey).distinctUntilChanged().collect { mode ->
                _reader.update { st ->
                    if (st.mangaKey == mangaKey && st.mode != mode) {
                        val seededSegments = if (mode == ReaderMode.WEBTOON && st.webtoonSegments.isEmpty() && st.pages.isNotEmpty() && st.currentChapter != null) {
                            listOf(ReaderChapterSegment(st.currentChapterIndex, st.currentChapter!!, st.pages))
                        } else {
                            st.webtoonSegments
                        }
                        st.copy(
                            mode = mode,
                            zoomActive = false,
                            autoScrollPlaying = false,
                            restoreTarget = RestoreTarget(
                                pageIndex = st.currentPageIndex,
                                offsetFraction = 0f,
                                isRereadPending = st.restoreTarget?.isRereadPending == true,
                            ),
                            restoreGeneration = st.restoreGeneration + 1L,
                            webtoonSegments = seededSegments,
                        )
                    } else if (st.mangaKey == mangaKey) {
                        val seededSegments = if (mode == ReaderMode.WEBTOON && st.webtoonSegments.isEmpty() && st.pages.isNotEmpty() && st.currentChapter != null) {
                            listOf(ReaderChapterSegment(st.currentChapterIndex, st.currentChapter!!, st.pages))
                        } else {
                            st.webtoonSegments
                        }
                        st.copy(mode = mode, webtoonSegments = seededSegments)
                    } else st
                }
            }
        }

        viewModelScope.launch {
            val initialMode = services.preferences.readerModeFor(mangaKey).first()
            val historyMap = runCatching {
                services.history.entriesForManga(mangaKey.sourceId, mangaKey.mangaId)
            }.getOrDefault(emptyMap())
            val effectiveMap = if (seedCheckpoint != null && seedCheckpoint.chapterId !in historyMap) {
                historyMap + (seedCheckpoint.chapterId to seedCheckpoint)
            } else {
                historyMap
            }
            _reader.value = ReaderUiState(
                mangaKey = mangaKey,
                mangaTitle = mangaTitle,
                coverUrl = coverUrl,
                chapters = chapters,
                currentChapterIndex = targetIndex,
                mode = initialMode,
                chromeVisible = true,
                heroOriginKey = heroOriginKey,
                historyByChapterId = effectiveMap,
            )
            loadChapterManifest(
                chapterIndex = targetIndex,
                forceRefresh = false,
                isReread = isReread,
                preserveAutoScroll = false,
                preserveChromeHidden = false,
                seedCheckpoint = seedCheckpoint,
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
        pendingCheckpoint = null
        lastPersistedSignature = null
        lastPersistedPageIndex = -1
        lastPersistedScrollPx = 0f
        settleFlushJob?.cancel()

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
                    isLoadingManifest = true,
                    manifestError = null,
                    pages = emptyList(),
                    currentPageIndex = 0,
                    zoomActive = false,
                    autoScrollPlaying = if (preserveAutoScroll) cur.autoScrollPlaying else false,
                    chromeVisible = if (preserveChromeHidden) cur.chromeVisible else true,
                    chapterEndReached = false,
                    autoNextStatus = AutoNextStatus.IDLE,
                    autoNextError = null,
                    showChaptersOverlay = false,
                    restoreTarget = null,
                    webtoonSegments = emptyList(),
                )
            }
            try {
                val res = services.repository.pages(key.sourceId, chapter.id, forceRefresh)
                val pages = res.value.pages
                if (pages.isEmpty()) {
                    _reader.update { cur ->
                        if (cur.currentChapter?.id != chapter.id) return@update cur
                        cur.copy(
                            isLoadingManifest = false,
                            isStaleManifest = res.isStaleSavedData,
                            manifestError = null,
                            pages = emptyList(),
                            chromeVisible = true,
                            autoScrollPlaying = false,
                        )
                    }
                    return@launch
                }

                val saved = seedCheckpoint ?: _reader.value.historyByChapterId[chapter.id]
                val restore = when {
                    isReread -> RestoreTarget(pageIndex = 0, offsetFraction = 0f, isRereadPending = true)
                    saved != null -> RestoreTarget(
                        pageIndex = saved.pageIndex.coerceIn(0, pages.lastIndex),
                        offsetFraction = if (curModeIsWebtoon()) saved.offsetFraction else 0f,
                        isRereadPending = false,
                    )
                    else -> RestoreTarget(pageIndex = 0, offsetFraction = 0f, isRereadPending = false)
                }

                _reader.update { cur ->
                    if (cur.currentChapter?.id != chapter.id) return@update cur
                    cur.copy(
                        isLoadingManifest = false,
                        isStaleManifest = res.isStaleSavedData,
                        manifestError = null,
                        pages = pages,
                        currentPageIndex = restore.pageIndex,
                        restoreTarget = restore,
                        restoreGeneration = cur.restoreGeneration + 1L,
                        chromeVisible = if (preserveChromeHidden) cur.chromeVisible else true,
                        webtoonSegments = listOf(ReaderChapterSegment(chapterIndex = chapterIndex, chapter = chapter, pages = pages)),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _reader.update { cur ->
                    if (cur.currentChapter?.id != chapter.id) return@update cur
                    cur.copy(
                        isLoadingManifest = false,
                        manifestError = t.message ?: "Could not load chapter",
                        chromeVisible = true,
                        autoScrollPlaying = false,
                    )
                }
            }
        }
    }

    private fun curModeIsWebtoon(): Boolean = _reader.value.mode == ReaderMode.WEBTOON

    fun onRestoreCompleted() {
        _reader.update { it.copy(restoreTarget = null) }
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
                        val refreshed = services.repository.pages(key.sourceId, slot.chapterId, forceRefresh = true).value.pages
                        _reader.update { cur ->
                            val updatedSegments = cur.webtoonSegments.map { seg ->
                                if (seg.chapter.id == slot.chapterId) {
                                    if (refreshed.isEmpty()) {
                                        seg.copy(pages = emptyList(), isUnavailable = true)
                                    } else {
                                        seg.copy(pages = refreshed, isUnavailable = false, error = null)
                                    }
                                } else {
                                    seg
                                }
                            }
                            if (cur.currentChapter?.id == slot.chapterId) {
                                if (refreshed.isEmpty()) {
                                    cur.copy(
                                        pages = emptyList(),
                                        currentPageIndex = 0,
                                        chromeVisible = true,
                                        autoScrollPlaying = false,
                                        webtoonSegments = updatedSegments,
                                    )
                                } else {
                                    cur.copy(
                                        pages = refreshed,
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

        viewModelScope.launch {
            var nextChapterId: String? = null
            var nextPage1Url: String? = null
            if (prefetchAllowed && nearEnd && allVisibleReady && strictNext != null) {
                nextChapterId = strictNext.id
                val nextPages = runCatching {
                    services.repository.pages(key.sourceId, strictNext.id, forceRefresh = false).value.pages
                }.getOrNull()
                nextPage1Url = nextPages?.firstOrNull()
            }

            imageController.updatePlan(
                chapterId = chapter.id,
                pages = pages,
                visibleIndices = visibleIndices,
                viewportCenterIndex = viewportCenterIndex,
                targetSize = targetSize,
                prefetchEnabled = prefetchAllowed,
                nextChapterId = nextChapterId,
                nextChapterFirstPageUrl = nextPage1Url,
            )
        }
    }

    fun ensureNextWebtoonSegmentLoaded() {
        val st = _reader.value
        if (st.mode != ReaderMode.WEBTOON) return
        val key = st.mangaKey ?: return
        val lastSeg = st.webtoonSegments.lastOrNull() ?: return
        if (lastSeg.isLoading || lastSeg.error != null || lastSeg.isUnavailable) return
        val nextChapterIndex = lastSeg.chapterIndex - 1
        val nextChapter = st.chapters.getOrNull(nextChapterIndex) ?: return
        if (st.webtoonSegments.any { it.chapter.id == nextChapter.id }) return

        val placeholder = ReaderChapterSegment(
            chapterIndex = nextChapterIndex,
            chapter = nextChapter,
            isLoading = true,
        )
        _reader.update { it.copy(webtoonSegments = it.webtoonSegments + placeholder) }

        webtoonSegmentJob = viewModelScope.launch {
            try {
                val res = services.repository.pages(key.sourceId, nextChapter.id, forceRefresh = false)
                val pages = res.value.pages
                _reader.update { cur ->
                    if (cur.mangaKey != key) return@update cur
                    if (cur.webtoonSegments.none { it.chapter.id == nextChapter.id }) return@update cur
                    cur.copy(
                        webtoonSegments = cur.webtoonSegments.map { seg ->
                            if (seg.chapter.id == nextChapter.id) {
                                if (pages.isNotEmpty()) {
                                    seg.copy(pages = pages, isLoading = false, error = null, isUnavailable = false)
                                } else {
                                    seg.copy(isLoading = false, isUnavailable = true)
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
                                seg.copy(isLoading = false, error = t.message ?: "Could not load chapter")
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
                        seg.copy(isLoading = true, error = null, isUnavailable = false)
                    } else seg
                },
            )
        }
        webtoonSegmentJob?.cancel()
        webtoonSegmentJob = viewModelScope.launch {
            try {
                val res = services.repository.pages(key.sourceId, chapterId, forceRefresh = true)
                val pages = res.value.pages
                _reader.update { cur ->
                    if (cur.mangaKey != key) return@update cur
                    if (cur.webtoonSegments.none { it.chapter.id == chapterId }) return@update cur
                    cur.copy(
                        webtoonSegments = cur.webtoonSegments.map { seg ->
                            if (seg.chapter.id == chapterId) {
                                if (pages.isNotEmpty()) {
                                    seg.copy(pages = pages, isLoading = false, error = null, isUnavailable = false)
                                } else {
                                    seg.copy(isLoading = false, isUnavailable = true)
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
                                seg.copy(isLoading = false, error = t.message ?: "Could not load chapter")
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
        val prefetchAllowed = _settings.value.prefetch && isUnmeteredNetwork.value
        viewModelScope.launch {
            imageController.updatePlan(
                chapterId = "webtoon:${key.sourceId}:${key.mangaId}",
                pages = flatPages,
                visibleIndices = visibleFlatPageIndices,
                viewportCenterIndex = viewportCenterFlatPageIndex,
                targetSize = targetSize,
                prefetchEnabled = prefetchAllowed,
                nextChapterId = null,
                nextChapterFirstPageUrl = null,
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
                    val completedOld = PendingCheckpoint(
                        sourceId = key.sourceId,
                        mangaId = key.mangaId,
                        chapterId = st.currentChapter!!.id,
                        mangaTitle = st.mangaTitle,
                        coverUrl = st.coverUrl,
                        chapterTitle = st.currentChapter!!.title,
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
            pendingCheckpoint = null
            lastPersistedSignature = null
            lastPersistedPageIndex = -1
            lastPersistedScrollPx = 0f
            settleFlushJob?.cancel()
            _reader.update { cur ->
                cur.copy(
                    currentChapterIndex = chapterIndex,
                    pages = seg.pages,
                    currentPageIndex = pageIndex.coerceIn(0, (seg.pages.size - 1).coerceAtLeast(0)),
                    chapterEndReached = false,
                    restoreTarget = null,
                )
            }
        }
        onVisiblePositionChanged(pageIndex, offsetFraction, scrollPx, threshold24DpPx, isLeadingReady)
    }

    private fun backfillMissingHistoryCovers(entries: List<HistoryCheckpoint>) {
        val pendingKeys = entries
            .asSequence()
            .filter { it.coverUrl.isBlank() }
            .map { MangaKey(it.sourceId, it.mangaId) }
            .distinct()
            .filter { it !in attemptedCoverBackfillKeys }
            .toList()
        if (pendingKeys.isEmpty()) return
        pendingKeys.forEach { attemptedCoverBackfillKeys.add(it) }
        coverBackfillJob = viewModelScope.launch {
            for (key in pendingKeys) {
                val cover = runCatching {
                    services.repository.details(key.sourceId, key.mangaId, forceRefresh = false).value.cover
                }.getOrNull()
                if (cover != null && isValidHttpsImageUrl(cover)) {
                    _history.update { st ->
                        st.copy(
                            items = st.items.map { item ->
                                if (item.sourceId == key.sourceId && item.mangaId == key.mangaId && item.coverUrl.isBlank()) {
                                    item.copy(coverUrl = cover)
                                } else item
                            },
                        )
                    }
                    _browse.update { st ->
                        val latest = st.latestHistory
                        if (latest != null && latest.sourceId == key.sourceId && latest.mangaId == key.mangaId && latest.coverUrl.isBlank()) {
                            st.copy(latestHistory = latest.copy(coverUrl = cover))
                        } else st
                    }
                    val toUpdate = (_history.value.items + entries)
                        .filter { it.sourceId == key.sourceId && it.mangaId == key.mangaId && it.coverUrl.isBlank() }
                        .distinctBy { it.chapterId }
                    for (entry in toUpdate) {
                        runCatching { services.history.upsertCheckpoint(entry.copy(coverUrl = cover)) }
                    }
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
        if (st.restoreTarget != null && !st.restoreTarget.isRereadPending) return
        if (!isLeadingSlotReady) return

        val existing = st.historyByChapterId[chapter.id]
        val wasRereadPending = st.restoreTarget?.isRereadPending == true
        val completed = when {
            wasRereadPending && pageIndex == 0 -> false
            wasRereadPending -> false
            else -> existing?.completed ?: false
        }
        if (wasRereadPending && pageIndex == 0) {
            _reader.update { it.copy(restoreTarget = null) }
        }

        val candidate = PendingCheckpoint(
            sourceId = key.sourceId,
            mangaId = key.mangaId,
            chapterId = chapter.id,
            mangaTitle = st.mangaTitle,
            coverUrl = st.coverUrl,
            chapterTitle = chapter.title,
            pageIndex = pageIndex,
            pageCount = st.pages.size,
            offsetFraction = if (st.mode == ReaderMode.WEBTOON) offsetFraction else 0f,
            completed = completed,
            scrollPx = scrollPx,
            clearGeneration = historyClearGeneration,
        )
        pendingCheckpoint = candidate

        val now = clockMs()
        val isFirstForVisit = lastPersistedSignature == null
        val movedEnoughForPeriodic = (now - lastPersistedAtMs >= 2000L) &&
            (pageIndex != lastPersistedPageIndex || abs(scrollPx - lastPersistedScrollPx) >= threshold24DpPx)

        if (isFirstForVisit || movedEnoughForPeriodic) {
            viewModelScope.launch {
                flushSpecificCheckpoint(candidate)
            }
        }

        settleFlushJob?.cancel()
        settleFlushJob = viewModelScope.launch {
            delay(750L)
            pendingCheckpoint?.let { flushSpecificCheckpoint(it) }
        }
    }

    fun onReaderForwardEndReached(lastPageReady: Boolean) {
        val st = _reader.value
        val key = st.mangaKey ?: return
        val chapter = st.currentChapter ?: return
        if (st.pages.isEmpty() || !lastPageReady) return
        if (st.chapterEndReached) return

        val completedCheckpoint = PendingCheckpoint(
            sourceId = key.sourceId,
            mangaId = key.mangaId,
            chapterId = chapter.id,
            mangaTitle = st.mangaTitle,
            coverUrl = st.coverUrl,
            chapterTitle = chapter.title,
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
                        pages = listOf(pages.first()),
                        visibleIndices = listOf(0),
                        viewportCenterIndex = 0f,
                        targetSize = targetSize,
                        prefetchEnabled = false,
                        nextChapterId = null,
                        nextChapterFirstPageUrl = null,
                    )
                    val firstKey = ReaderImageKey(pages.first(), targetSize.width, targetSize.height)
                    val readyOrError = imageController.pageStates.first { map ->
                        val s = map[firstKey]
                        s is PageImageState.Ready || s is PageImageState.Error
                    }[firstKey]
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
                restoreTarget = RestoreTarget(clamped, 0f, isRereadPending = false),
                restoreGeneration = it.restoreGeneration + 1L,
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
        if (stack.size > 1) {
            _backStack.update { it.dropLast(1) }
        }
    }

    private fun exitReaderToDetails(unavailableNotice: String?) {
        autoNextJob?.cancel()
        manifestJob?.cancel()
        modeObserveJob?.cancel()
        webtoonSegmentJob?.cancel()
        settleFlushJob?.cancel()
        val snapshot = pendingCheckpoint
        pendingCheckpoint = null
        lastPersistedSignature = null
        viewModelScope.launch {
            if (snapshot != null) {
                flushSpecificCheckpoint(snapshot)
            }
            imageController.cancelAllAndClearState()
        }
        _reader.value = ReaderUiState()
        if (unavailableNotice != null) {
            _details.update { it.copy(unavailableNotice = unavailableNotice) }
        }
        _backStack.update { stack ->
            val dropped = stack.dropLastWhile { it is AppRoute.Reader }
            if (dropped.isEmpty()) listOf(AppRoute.Sources) else dropped
        }
    }

    suspend fun flushPendingCheckpoint(): Boolean {
        val snap = pendingCheckpoint ?: return true
        return flushSpecificCheckpoint(snap)
    }

    private suspend fun flushSpecificCheckpoint(cp: PendingCheckpoint): Boolean {
        return historyWriteMutex.withLock {
            if (cp.clearGeneration != historyClearGeneration) {
                return@withLock true
            }
            val sig = "${cp.sourceId}|${cp.mangaId}|${cp.chapterId}|${cp.pageIndex}|${cp.pageCount}|${(cp.offsetFraction * 1000).toInt()}|${cp.completed}"
            if (sig == lastPersistedSignature) {
                return@withLock true
            }
            val now = clockMs()
            val entry = HistoryCheckpoint(
                sourceId = cp.sourceId,
                mangaId = cp.mangaId,
                chapterId = cp.chapterId,
                mangaTitle = cp.mangaTitle,
                chapterTitle = cp.chapterTitle,
                pageIndex = cp.pageIndex,
                pageCount = cp.pageCount,
                offsetFraction = cp.offsetFraction,
                completed = cp.completed,
                updatedAtMs = now,
                coverUrl = cp.coverUrl,
            )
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
        _settingsSheet.value = SettingsSheetUiState(
            open = true,
            showPerMangaMode = fromReader,
            cacheSizeBytes = null,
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
        if (!enabled) autoNextJob?.cancel()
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
        viewModelScope.launch { services.preferences.setCacheEnabled(enabled) }
    }

    fun setMaxCacheSizeMb(sizeMb: Int) {
        viewModelScope.launch { services.preferences.setMaxCacheSizeMb(sizeMb) }
    }

    fun toggleFullscreenFromShortcut() {
        if (_backStack.value.lastOrNull() !is AppRoute.Reader) return
        setFullscreen(!_settings.value.fullscreen)
    }

    fun setReaderMode(mode: ReaderMode) {
        val key = _reader.value.mangaKey ?: return
        viewModelScope.launch { services.preferences.setReaderMode(key, mode) }
    }

    fun clearCaches() {
        viewModelScope.launch {
            _settingsSheet.update { it.copy(clearingCache = true, cacheFeedback = null) }
            val result = services.clearCaches()
            val newSize = services.combinedCacheSizeBytes()
            _settingsSheet.update {
                it.copy(
                    clearingCache = false,
                    cacheSizeBytes = newSize,
                    cacheFeedback = if (result.isSuccess) "Cached images and metadata cleared." else "Could not clear cache.",
                )
            }
        }
    }
}
