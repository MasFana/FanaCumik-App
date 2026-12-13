package com.masfana.fanacumik.vm

import androidx.compose.runtime.Immutable
import com.masfana.fanacumik.app.UiNotifications
import com.masfana.fanacumik.cache.CachedChapterGroup
import com.masfana.fanacumik.cache.CachedSeriesGroup
import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.Manga
import com.masfana.fanacumik.data.MangaChapterMetaUpdate
import com.masfana.fanacumik.data.MangaDetails
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.data.Source
import com.masfana.fanacumik.data.latestCheckpoint
import com.masfana.fanacumik.domain.AppEnvironment
import com.masfana.fanacumik.platform.currentTimeMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class BrowseUiState(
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
data class DetailsUiState(
    val mangaKey: MangaKey? = null,
    val seedTitle: String = "",
    val seedCover: String = "",
    val details: MangaDetails? = null,
    val chapters: List<Chapter> = emptyList(),
    val historyByChapterId: Map<String, HistoryCheckpoint> = emptyMap(),
    val latestForManga: HistoryCheckpoint? = null,
    val primaryAction: DetailsPrimaryAction? = null,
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
sealed interface ChapterSelection {
    data object None : ChapterSelection
    data class Active(val ids: Set<String>) : ChapterSelection
}

class CatalogViewModel(
    private val env: AppEnvironment,
    private val clockMs: () -> Long,
    private val routes: () -> List<AppRoute>,
    private val pushRoutes: ((List<AppRoute>) -> List<AppRoute>) -> Unit,
    private val startReaderSession: (ReaderSession) -> Unit,
    private val exitReader: () -> Unit,
    private val refreshReaderChapterList: (
        mangaKey: MangaKey,
        mangaTitle: String,
        coverUrl: String,
        chapters: List<Chapter>,
        historyByChapterId: Map<String, HistoryCheckpoint>,
        currentChapterId: String,
        matchIndex: Int,
    ) -> Unit,
    private val recordDetailsMetadata: suspend (
        mangaKey: MangaKey,
        details: MangaDetails,
        chapters: List<Chapter>,
        isFresh: Boolean,
    ) -> Unit,
    private val syncHistoryChapters: (entries: List<HistoryCheckpoint>, explicitPull: Boolean) -> Unit,
    private val flushPendingCheckpoint: suspend () -> Boolean,
    private val withHistoryWrite: suspend (
        bumpClearGeneration: Boolean,
        shouldClearPending: (PendingCheckpoint?) -> Boolean,
        block: suspend () -> Unit,
    ) -> Unit,
) {

    private val _browse = MutableStateFlow(BrowseUiState())

    val browse: StateFlow<BrowseUiState> = _browse.asStateFlow()

    private val _details = MutableStateFlow(DetailsUiState())

    val details: StateFlow<DetailsUiState> = _details.asStateFlow()

    val catalogNotices = UiNotifications()

    private var browseJob: Job? = null

    private var searchDebounceJob: Job? = null

    private var browseGeneration: Long = 0L

    private var detailsJob: Job? = null

    private var detailsGeneration: Long = 0L

    private var sourcesJob: Job? = null

    private var sourcesGeneration: Long = 0L

    private var detailsHistoryDirty: Boolean = false

    private var latestHistoryDirty: Boolean = false

    suspend fun refreshDetailsHistory(detailsKey: MangaKey) {
        val map = runCatching {
            env.history.entriesForManga(detailsKey.sourceId, detailsKey.mangaId)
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
        sourcesJob = env.scope.launch {
            val startedAtMs = currentTimeMillis()
            _browse.update { it.copy(sourcesLoading = true, sourcesError = null) }
            try {
                // Independent calls: fetch sources and settings together instead of back to back.
                val (res, savedSource) = coroutineScope {
                    val sourcesDeferred = async { env.catalog.sources(forceRefresh = forceRefresh) }
                    val settingsDeferred = async { env.settings.settings.first().lastSourceId }
                    sourcesDeferred.await() to settingsDeferred.await()
                }
                val list = res.value
                val current = _browse.value.selectedSourceId
                val chosen = when {
                    current != null && list.any { it.id == current } -> current
                    savedSource != null && list.any { it.id == savedSource } -> savedSource
                    else -> list.firstOrNull()?.id
                }
                if (forceRefresh) {
                    awaitMinSpinnerFloor(startedAtMs)
                }
                _browse.update {
                    it.copy(
                        sources = list,
                        sourcesLoading = false,
                        sourcesError = null,
                        selectedSourceId = chosen,
                    )
                }
                if (routes().lastOrNull() is AppRoute.Browse && chosen != null) {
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
        pushRoutes { stack ->
            stack.filterNot { it is AppRoute.Browse } + AppRoute.Browse(sourceId)
        }
        env.scope.launch {
            runCatching { env.settings.setLastSourceId(sourceId) }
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
        _browse.update {
            it.copy(
                searchQuery = query,
                phase = if (it.items.isEmpty()) LoadPhase.INITIAL else LoadPhase.REFRESHING,
            )
        }
        searchDebounceJob?.cancel()
        val trimmed = query.trim()
        searchDebounceJob = env.scope.launch {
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

        browseJob = env.scope.launch {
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
                    env.catalog.latest(sourceId, targetPage, forceRefresh)
                } else {
                    env.catalog.search(sourceId, trimmed, targetPage, forceRefresh)
                }
                if (gen != browseGeneration) return@launch
                if (reset && forceRefresh) {
                    awaitMinSpinnerFloor(startedAtMs)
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
        pushDetails(key, seedTitle = manga.title, seedCover = manga.cover)
    }

    fun pushDetails(
        key: MangaKey,
        seedTitle: String,
        seedCover: String,
    ) {
        detailsHistoryDirty = false
        _details.value = DetailsUiState(
            mangaKey = key,
            seedTitle = seedTitle,
            seedCover = seedCover,
            phase = LoadPhase.INITIAL,
        )
        pushRoutes { stack ->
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
        detailsJob = env.scope.launch {
            val startedAtMs = currentTimeMillis()
            _details.update { st ->
                val hasDetails = st.mangaKey == key && st.details != null
                st.copy(
                    phase = if (forceRefresh && hasDetails) LoadPhase.REFRESHING else LoadPhase.INITIAL,
                    error = null,
                )
            }
            try {
                // Independent calls: fetch details and history together instead of back to back.
                val (res, historyMap) = coroutineScope {
                    val detailsDeferred = async { env.catalog.details(key.sourceId, key.mangaId, forceRefresh) }
                    val historyDeferred = async {
                        runCatching { env.history.entriesForManga(key.sourceId, key.mangaId) }
                            .getOrDefault(emptyMap())
                    }
                    detailsDeferred.await() to historyDeferred.await()
                }
                if (gen != detailsGeneration) return@launch
                if (forceRefresh) {
                    awaitMinSpinnerFloor(startedAtMs)
                    if (gen != detailsGeneration) return@launch
                }
                val deduped = deduplicateChapters(res.value.chapters)
                val latest = historyMap.values.latestCheckpoint()
                val (action, unavailable) = resolveDetailsPrimaryAction(deduped, historyMap, latest)
                if (unavailable != null) catalogNotices.show(unavailable)
                _details.update { st ->
                    if (st.mangaKey != key) return@update st
                    st.copy(
                        details = res.value,
                        chapters = deduped,
                        historyByChapterId = historyMap,
                        latestForManga = latest,
                        primaryAction = action,
                        phase = LoadPhase.IDLE,
                        isStaleSavedData = res.isStaleSavedData,
                        error = null,
                    )
                }
                recordDetailsMetadata(key, res.value, deduped, !res.isStaleSavedData)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val currentHasDetails = _details.value.let { it.mangaKey == key && it.details != null }
                val localDetails = if (!forceRefresh || !currentHasDetails) {
                    runCatching {
                        env.downloads.readOfflineSeriesDetails(key.sourceId, key.mangaId)
                    }.getOrNull()
                } else {
                    null
                }
                if (localDetails != null) {
                    val deduped = deduplicateChapters(localDetails.chapters)
                    val historyMap = runCatching {
                        env.history.entriesForManga(key.sourceId, key.mangaId)
                    }.getOrDefault(emptyMap())
                    val latest = historyMap.values.latestCheckpoint()
                    val (action, unavailable) = resolveDetailsPrimaryAction(deduped, historyMap, latest)
                    if (unavailable != null) catalogNotices.show(unavailable)
                    _details.update { st ->
                        if (st.mangaKey != key) return@update st
                        st.copy(
                            details = localDetails,
                            chapters = deduped,
                            historyByChapterId = historyMap,
                            latestForManga = latest,
                            primaryAction = action,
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
        val total = chapterTotalFor(st.chapters).takeIf { st.details != null && it > 0 }
        val syncedAt = if (st.details != null && !st.isStaleSavedData) clockMs() else 0L
        latestHistoryDirty = true
        env.scope.launch {
            flushPendingCheckpoint()
            withHistoryWrite(
                false,
                { pending ->
                    !read &&
                        pending != null &&
                        pending.sourceId == key.sourceId &&
                        pending.mangaId == key.mangaId &&
                        pending.chapterId in chapterIds
                },
            ) {
                runCatching {
                    if (read) {
                        env.history.markChaptersRead(
                            sourceId = key.sourceId,
                            mangaId = key.mangaId,
                            mangaTitle = title,
                            coverUrl = cover,
                            chapters = chapters.filter { st.historyByChapterId[it.id]?.completed != true },
                            chapterTotal = total,
                            chaptersSyncedAtMs = syncedAt,
                        )
                    } else {
                        env.history.markChaptersUnread(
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
        env.scope.launch {
            if (details != null) {
                runCatching { env.downloads.syncSeriesManifest(key.sourceId, details) }
            }
            env.downloads.enqueueLocalSeries(key, title, cover, selected)
        }
    }

    fun openContinueDetails() {
        val cp = _browse.value.latestHistory ?: return
        pushDetails(
            key = MangaKey(cp.sourceId, cp.mangaId),
            seedTitle = cp.mangaTitle,
            seedCover = cp.coverUrl,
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
        pushRoutes { stack ->
            stack.filterNot { it is AppRoute.Reader || it is AppRoute.Details } + AppRoute.Details(key)
        }
        detailsJob?.cancel()
        val gen = ++detailsGeneration
        detailsJob = env.scope.launch {
            try {
                val res = env.catalog.details(key.sourceId, key.mangaId, forceRefresh = false)
                val deduped = deduplicateChapters(res.value.chapters)
                val historyMap = runCatching {
                    env.history.entriesForManga(key.sourceId, key.mangaId)
                }.getOrDefault(emptyMap())
                val latest = historyMap.values.latestCheckpoint()
                val (action, unavailable) = resolveDetailsPrimaryAction(deduped, historyMap, latest)
                if (unavailable != null) catalogNotices.show(unavailable)
                _details.update { st ->
                    st.copy(
                        details = res.value,
                        chapters = deduped,
                        historyByChapterId = historyMap,
                        latestForManga = latest,
                        primaryAction = action,
                        phase = LoadPhase.IDLE,
                        isStaleSavedData = res.isStaleSavedData,
                        error = null,
                    )
                }
                recordDetailsMetadata(key, res.value, deduped, !res.isStaleSavedData)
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

    fun openHistoryCheckpointInReader(checkpoint: HistoryCheckpoint) {
        val key = MangaKey(checkpoint.sourceId, checkpoint.mangaId)
        detailsHistoryDirty = false
        detailsJob?.cancel()
        val gen = ++detailsGeneration
        detailsJob = env.scope.launch {
            val offlineDetails = runCatching {
                env.downloads.readOfflineSeriesDetails(key.sourceId, key.mangaId)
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
            pushRoutes { stack ->
                val base = stack.filterNot { it is AppRoute.Reader || it is AppRoute.Details }
                base + AppRoute.Details(key) + AppRoute.Reader(key)
            }
            startReaderSession(
                ReaderSession(
                    mangaKey = key,
                    mangaTitle = seedTitle,
                    coverUrl = seedCover,
                    chapters = seedChapters,
                    targetIndex = seedTargetIndex,
                    isReread = false,
                    heroOriginKey = null,
                    seedCheckpoint = checkpoint,
                    hasAuthoritativeChapterList = false,
                ),
            )
            try {
                val res = env.catalog.details(key.sourceId, key.mangaId, forceRefresh = false)
                val deduped = deduplicateChapters(res.value.chapters)
                val historyMap = runCatching {
                    env.history.entriesForManga(key.sourceId, key.mangaId)
                }.getOrDefault(emptyMap())
                val latest = historyMap.values.latestCheckpoint()
                val (action, unavailable) = resolveDetailsPrimaryAction(deduped, historyMap, latest)
                if (unavailable != null) catalogNotices.show(unavailable)
                _details.update { st ->
                    st.copy(
                        details = res.value,
                        chapters = deduped,
                        historyByChapterId = historyMap,
                        latestForManga = latest,
                        primaryAction = action,
                        phase = LoadPhase.IDLE,
                        isStaleSavedData = res.isStaleSavedData,
                        error = null,
                    )
                }
                recordDetailsMetadata(key, res.value, deduped, !res.isStaleSavedData)
                val matchIdx = deduped.indexOfFirst { it.id == checkpoint.chapterId }
                if (matchIdx < 0) {
                    // Saved chapter is missing from fresh list: drop back to Details with notice
                    catalogNotices.show("Saved chapter is no longer available")
                    exitReader()
                } else {
                    refreshReaderChapterList(
                        key,
                        res.value.title,
                        res.value.cover,
                        deduped,
                        historyMap,
                        checkpoint.chapterId,
                        matchIdx,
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
        pushRoutes { stack ->
            val withoutReader = stack.filterNot { it is AppRoute.Reader }
            val withDetails = if (withoutReader.lastOrNull() is AppRoute.Details) {
                withoutReader
            } else {
                withoutReader + AppRoute.Details(mangaKey)
            }
            withDetails + AppRoute.Reader(mangaKey)
        }
        startReaderSession(
            ReaderSession(
                mangaKey = mangaKey,
                mangaTitle = mangaTitle,
                coverUrl = coverUrl,
                chapters = chapters,
                targetIndex = idx,
                isReread = isReread,
                heroOriginKey = heroOriginKey,
                seedCheckpoint = null,
            ),
        )
    }

    fun cacheChapterLocal(chapter: Chapter, forceRefresh: Boolean = false) {
        val d = _details.value
        val key = d.mangaKey ?: return
        val title = d.details?.title?.takeIf { it.isNotBlank() } ?: d.seedTitle
        val cover = d.details?.cover?.takeIf { it.isNotBlank() } ?: d.seedCover
        val details = d.details
        env.scope.launch {
            if (details != null) {
                runCatching { env.downloads.syncSeriesManifest(key.sourceId, details) }
            }
            env.downloads.enqueueLocalChapter(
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
        env.downloads.cancelLocalChapter(key, chapterId)
    }

    fun deleteChapterLocal(chapterId: String) {
        val key = _details.value.mangaKey ?: return
        env.scope.launch {
            env.downloads.deleteLocalChapter(key, chapterId)
            dropUnreadHistory(env.history, key.sourceId, key.mangaId, setOf(chapterId))
        }
    }

    fun cacheSeriesLocal() {
        val d = _details.value
        val key = d.mangaKey ?: return
        if (d.chapters.isEmpty()) return
        val title = d.details?.title?.takeIf { it.isNotBlank() } ?: d.seedTitle
        val cover = d.details?.cover?.takeIf { it.isNotBlank() } ?: d.seedCover
        val details = d.details
        env.scope.launch {
            if (details != null) {
                runCatching { env.downloads.syncSeriesManifest(key.sourceId, details) }
            }
            env.downloads.enqueueLocalSeries(key, title, cover, d.chapters)
        }
    }

    fun cancelSeriesLocal() {
        val key = _details.value.mangaKey ?: return
        env.downloads.cancelLocalSeries(key)
    }

    fun deleteSeriesLocal() {
        val key = _details.value.mangaKey ?: return
        env.scope.launch {
            env.downloads.deleteLocalSeries(key)
            dropUnreadHistory(env.history, key.sourceId, key.mangaId, null)
        }
    }

    fun openCachedChapterOffline(
        series: CachedSeriesGroup,
        chapter: CachedChapterGroup,
        startPageIndex: Int = 0,
    ) {
        val key = MangaKey(series.sourceId, series.mangaId)
        detailsJob?.cancel()
        env.scope.launch {
            val localDetails = runCatching {
                env.downloads.readOfflineSeriesDetails(series.sourceId, series.mangaId)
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
                env.history.entriesForManga(key.sourceId, key.mangaId)
            }.getOrDefault(emptyMap())
            val latest = historyMap.values.latestCheckpoint()
            val (action, unavailable) = resolveDetailsPrimaryAction(deduped, historyMap, latest)
            if (unavailable != null) catalogNotices.show(unavailable)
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
                phase = LoadPhase.IDLE,
                isStaleSavedData = true,
                error = null,
            )
            pushRoutes { stack ->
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
                ReaderSession(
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
                ),
            )
        }
    }

    /** The continue card mirrors what the store holds; forgetting it after a write forces a re-read. */
    fun markLatestHistoryDirty() {
        latestHistoryDirty = true
    }

    fun consumeLatestHistoryDirty(): Boolean {
        val hadWrites = latestHistoryDirty
        latestHistoryDirty = false
        return hadWrites
    }

    val latestHistory: HistoryCheckpoint? get() = _browse.value.latestHistory

    suspend fun refreshLatestHistory() {
        val latest = runCatching { env.history.latestGlobal() }.getOrNull()
        _browse.update { it.copy(latestHistory = latest) }
    }

    /** Clears the stale flag and reports which manga the details screen is showing, if any. */
    fun consumeDetailsHistoryRefresh(): MangaKey? {
        if (!detailsHistoryDirty) return null
        detailsHistoryDirty = false
        return _details.value.mangaKey
    }

    fun onHistoryCleared() {
        _browse.update { it.copy(latestHistory = null) }
        _details.update { st ->
            val (action, _) = resolveDetailsPrimaryAction(st.chapters, emptyMap(), null)
            st.copy(
                historyByChapterId = emptyMap(),
                latestForManga = null,
                primaryAction = action,
            )
        }
    }

    fun onHistoryDeletedForManga(key: MangaKey) {
        _details.update { st ->
            if (st.mangaKey != key) {
                st
            } else {
                val (action, unavailable) = resolveDetailsPrimaryAction(
                    st.chapters,
                    emptyMap(),
                    null,
                )
                if (unavailable != null) catalogNotices.show(unavailable)
                st.copy(
                    historyByChapterId = emptyMap(),
                    latestForManga = null,
                    primaryAction = action,
                )
            }
        }
    }

    /** The continue card only loses its entry when the deleted manga was the one it showed. */
    fun refreshLatestHistoryIfMatches(key: MangaKey) {
        val curLatest = _browse.value.latestHistory
        if (curLatest != null &&
            curLatest.sourceId == key.sourceId &&
            curLatest.mangaId == key.mangaId
        ) {
            env.scope.launch {
                val nextLatest = runCatching { env.history.latestGlobal() }.getOrNull()
                _browse.update { it.copy(latestHistory = nextLatest) }
            }
        }
    }

    fun patchLatestHistoryMetadata(byManga: Map<MangaKey, MangaChapterMetaUpdate>) {
        _browse.update { st ->
            val latest = st.latestHistory ?: return@update st
            val u = byManga[MangaKey(latest.sourceId, latest.mangaId)] ?: return@update st
            val nextTotal = if (u.chapterTotal != null && u.syncedAtMs >= latest.chaptersSyncedAtMs) {
                u.chapterTotal
            } else {
                latest.chapterTotal
            }
            val nextSynced = maxOf(latest.chaptersSyncedAtMs, u.syncedAtMs)
            val uCover = u.coverUrl
            val nextCover = if (!uCover.isNullOrBlank() && latest.coverUrl.isBlank()) uCover else latest.coverUrl
            val sameChapter = u.chapterId == null || u.chapterId == latest.chapterId
            val uTitle = u.chapterTitle
            val nextTitle = if (sameChapter && !uTitle.isNullOrBlank()) uTitle else latest.chapterTitle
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

    suspend fun refreshHistoryIndicators() {
        val stack = routes()
        val topRoute = stack.lastOrNull()

        if (topRoute == AppRoute.Sources || topRoute == AppRoute.History) {
            latestHistoryDirty = false
            // The History screen patches its own list on delete/clear/metadata writes; re-listing it
            // here would show a refresh spinner and drop the pages the user already scrolled to.
            if (topRoute == AppRoute.Sources) {
                val latest = runCatching { env.history.latestGlobal() }.getOrNull()
                _browse.update { it.copy(latestHistory = latest) }
                if (latest != null) {
                    syncHistoryChapters(listOf(latest), false)
                }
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
    }
}
