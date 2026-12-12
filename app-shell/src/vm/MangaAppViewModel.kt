package com.masfana.fanacumik.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.PlatformContext
import com.masfana.fanacumik.cache.CacheManager
import com.masfana.fanacumik.cache.CachedChapterGroup
import com.masfana.fanacumik.cache.CachedImageEntry
import com.masfana.fanacumik.cache.CachedOtherEntry
import com.masfana.fanacumik.cache.CachedSeriesGroup
import com.masfana.fanacumik.cache.ChapterDownloadKey
import com.masfana.fanacumik.cache.ChapterDownloadProgress
import com.masfana.fanacumik.cache.OtherCacheCategory
import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.DnsProvider
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.Manga
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.domain.AppEnvironment
import com.masfana.fanacumik.platform.AppServices
import com.masfana.fanacumik.platform.currentTimeMillis
import com.masfana.fanacumik.reader.ImageScaleType
import com.masfana.fanacumik.reader.ImageTargetSize
import com.masfana.fanacumik.reader.ReaderImageController
import com.masfana.fanacumik.reader.ReaderMode
import com.masfana.fanacumik.reader.ReaderPageSlot
import com.masfana.fanacumik.reader.ReaderSettings
import com.masfana.fanacumik.reader.WebtoonImageWindow
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class MangaAppViewModel(
    private val services: AppServices,
    platformContext: PlatformContext,
    clockMs: () -> Long = { currentTimeMillis() },
) : ViewModel() {
    private val env: AppEnvironment = AppServicesEnvironment(services, viewModelScope)

    private val _backStack = MutableStateFlow<List<AppRoute>>(listOf(AppRoute.Sources))
    val backStack: StateFlow<List<AppRoute>> = _backStack.asStateFlow()

    /** The screens' state owners; the shell only routes between them and mirrors their state. */
    private val settingsVm: SettingsViewModel = SettingsViewModel(
        env = env,
        defaultFullscreen = services.platform.defaultFullscreen,
        defaultKeepScreenOn = services.platform.defaultKeepScreenOn,
        routes = { backStack.value },
        readerMangaKey = { readerVm.reader.value.mangaKey },
        onAutoNextDisabled = { readerVm.onAutoNextDisabled() },
        cancelImageSpeculation = { readerVm.cancelImageSpeculation() },
        showReaderChrome = { readerVm.showReaderChrome() },
        combinedCacheSizeBytes = { services.combinedCacheSizeBytes() },
        inspectCacheSnapshot = { services.inspectCacheSnapshot() },
        clearAutoCacheFiles = { services.clearAutoCaches() },
        setCachePolicyState = { cacheEnabled, maxCacheSizeMb, clearCacheOnClose ->
            services.setCachePolicyState(cacheEnabled, maxCacheSizeMb, clearCacheOnClose)
        },
        enforceCacheBudget = { services.enforceCacheBudget() },
        cacheManagerHasSnapshot = { cacheVm.cacheManagerState.value.snapshot != null },
        setCacheManagerSnapshot = { snapshot -> cacheVm.setSnapshot(snapshot) },
    )

    private val cacheVm: CacheManagerViewModel = CacheManagerViewModel(
        env = env,
        inspectCacheSnapshot = { services.inspectCacheSnapshot() },
        combinedCacheSizeBytes = { services.combinedCacheSizeBytes() },
        clearAutoCaches = { services.clearAutoCaches() },
        clearLocalChapters = { services.clearLocalChapters() },
        clearAllCaches = { services.clearAllCaches() },
        pruneDanglingData = { services.pruneDanglingData() },
        settingsSheetCacheBytes = { settingsVm.settingsSheetCacheBytes() },
        setSettingsSheetCacheBytes = { bytes -> settingsVm.setSettingsSheetCacheBytes(bytes) },
    )

    private val readerVm: ReaderViewModel = ReaderViewModel(
        env = env,
        imageLoader = services.imageLoader,
        platformContext = platformContext,
        imageDiskCache = services.imageDiskCache,
        httpClient = services.httpClient,
        memoryTrimEvents = services.platform.observeMemoryTrim(),
        isAutoDiskCachingAllowed = { services.isAutoDiskCachingAllowed() },
        settings = settingsVm.settings,
        clockMs = clockMs,
        markHistoryWrite = { catalogVm.markLatestHistoryDirty() },
        detailsHistoryFor = { key ->
            if (catalogVm.details.value.mangaKey == key) catalogVm.details.value.historyByChapterId else null
        },
        setReaderMode = { mode -> settingsVm.setReaderMode(mode) },
    )

    private val catalogVm: CatalogViewModel = CatalogViewModel(
        env = env,
        clockMs = clockMs,
        routes = { backStack.value },
        pushRoutes = { transform -> _backStack.update(transform) },
        startReaderSession = { session -> readerVm.startSession(session) },
        exitReader = { exitReaderToDetails() },
        refreshReaderChapterList = { key, title, coverUrl, chapters, historyByChapterId, currentChapterId, matchIndex ->
            readerVm.refreshChapterList(key, title, coverUrl, chapters, historyByChapterId, currentChapterId, matchIndex)
        },
        recordDetailsMetadata = { key, details, chapters, isFresh ->
            historyVm.recordDetailsMetadata(key, details, chapters, isFresh)
        },
        syncHistoryChapters = { entries, explicitPull -> historyVm.syncHistoryChapters(entries, explicitPull) },
        flushPendingCheckpoint = { readerVm.flushPendingCheckpoint() },
        withHistoryWrite = { bumpClearGeneration, shouldClearPending, block ->
            readerVm.withHistoryWrite(bumpClearGeneration, shouldClearPending, block)
        },
    )

    private val historyVm: HistoryViewModel = HistoryViewModel(
        env = env,
        clockMs = clockMs,
        routes = { backStack.value },
        pushRoutes = { transform -> _backStack.update(transform) },
        openDetails = { mangaKey, seedTitle, seedCover -> catalogVm.pushDetails(mangaKey, seedTitle, seedCover) },
        resumeFromHistory = { checkpoint -> catalogVm.openHistoryCheckpointInReader(checkpoint) },
        withHistoryWrite = { bumpClearGeneration, shouldClearPending, block ->
            readerVm.withHistoryWrite(bumpClearGeneration, shouldClearPending, block)
        },
        markHistoryWrite = { catalogVm.markLatestHistoryDirty() },
        patchBrowseLatestHistoryMetadata = { byManga -> catalogVm.patchLatestHistoryMetadata(byManga) },
        browseLatestHistory = { catalogVm.latestHistory },
        onHistoryCleared = {
            catalogVm.onHistoryCleared()
            readerVm.onHistoryCleared()
        },
        onHistoryDeletedForManga = { key ->
            catalogVm.onHistoryDeletedForManga(key)
            readerVm.onHistoryDeletedForManga(key)
            catalogVm.refreshLatestHistoryIfMatches(key)
        },
        pruneDanglingData = { services.pruneDanglingData() },
    )

    init {
        services.registerBeforeCacheClear {
            readerVm.imageController.cancelInFlightKeepDisplayedReady()
        }
        services.activeFlushCheckpoint = {
            readerVm.flushPendingCheckpoint()
        }

        viewModelScope.launch {
            @OptIn(FlowPreview::class)
            services.history.revision
                .debounce(250L)
                .collectLatest {
                    val topRoute = _backStack.value.lastOrNull()
                    catalogVm.refreshHistoryIndicators()
                    readerVm.refreshHistoryIndicators(topRoute is AppRoute.Reader)
                }
        }

        catalogVm.loadSources(forceRefresh = false)
    }

    override fun onCleared() {
        services.registerBeforeCacheClear(null)
        services.activeFlushCheckpoint = null
        super.onCleared()
    }

    // --- catalogVm

    fun loadSources(forceRefresh: Boolean = false) = catalogVm.loadSources(forceRefresh)

    fun openSource(sourceId: String) = catalogVm.openSource(sourceId)

    fun setBrowseSearchExpanded(expanded: Boolean) = catalogVm.setBrowseSearchExpanded(expanded)

    fun onSearchQueryChanged(query: String) = catalogVm.onSearchQueryChanged(query)

    fun submitSearchImmediate() = catalogVm.submitSearchImmediate()

    fun refreshBrowse() = catalogVm.refreshBrowse()

    fun loadNextBrowsePage() = catalogVm.loadNextBrowsePage()

    fun retryBrowseAppend() = catalogVm.retryBrowseAppend()

    fun openDetails(manga: Manga) = catalogVm.openDetails(manga)

    fun refreshDetails() = catalogVm.refreshDetails()

    fun openContinueDetails() = catalogVm.openContinueDetails()

    fun continueFromBrowse() = catalogVm.continueFromBrowse()

    fun openChapterFromDetails(chapter: Chapter, isReread: Boolean) = catalogVm.openChapterFromDetails(chapter, isReread)

    fun enterChapterSelection(initialChapterId: String? = null) = catalogVm.enterChapterSelection(initialChapterId)

    fun toggleChapterSelection(chapterId: String) = catalogVm.toggleChapterSelection(chapterId)

    fun selectChapters(chapterIds: Set<String>) = catalogVm.selectChapters(chapterIds)

    fun clearChapterSelection(exitMode: Boolean = true) = catalogVm.clearChapterSelection(exitMode)

    fun setChaptersRead(chapterIds: Set<String>, read: Boolean) = catalogVm.setChaptersRead(chapterIds, read)

    fun cacheChapterLocal(chapter: Chapter, forceRefresh: Boolean = false) = catalogVm.cacheChapterLocal(chapter, forceRefresh)

    fun cacheChaptersLocal(chapterIds: Set<String>) = catalogVm.cacheChaptersLocal(chapterIds)

    fun cancelChapterLocal(chapterId: String) = catalogVm.cancelChapterLocal(chapterId)

    fun deleteChapterLocal(chapterId: String) = catalogVm.deleteChapterLocal(chapterId)

    fun cacheSeriesLocal() = catalogVm.cacheSeriesLocal()

    fun cancelSeriesLocal() = catalogVm.cancelSeriesLocal()

    fun deleteSeriesLocal() = catalogVm.deleteSeriesLocal()

    fun openCachedChapterOffline(
        series: CachedSeriesGroup,
        chapter: CachedChapterGroup,
        startPageIndex: Int = 0,
    ) = catalogVm.openCachedChapterOffline(series, chapter, startPageIndex)

    // --- historyVm

    fun openHistoryScreen() = historyVm.openHistoryScreen()

    fun setHistorySearchExpanded(expanded: Boolean) = historyVm.setHistorySearchExpanded(expanded)

    fun onHistorySearchQueryChanged(query: String) = historyVm.onHistorySearchQueryChanged(query)

    fun loadHistory(refresh: Boolean, userInitiated: Boolean = false) = historyVm.loadHistory(refresh, userInitiated)

    fun clearHistory() = historyVm.clearHistory()

    fun deleteHistoryEntry(entry: HistoryCheckpoint) = historyVm.deleteHistoryEntry(entry)

    fun openDetailsFromHistory(checkpoint: HistoryCheckpoint) = historyVm.openDetailsFromHistory(checkpoint)

    fun openFromHistory(checkpoint: HistoryCheckpoint) = historyVm.openFromHistory(checkpoint)

    // --- readerVm

    fun retryChapterManifest() = readerVm.retryChapterManifest()

    fun selectChapterInReader(chapter: Chapter) = readerVm.selectChapterInReader(chapter)
    fun toggleReaderChapterRead(chapterId: String) = readerVm.toggleChapterRead(chapterId)

    fun goPreviousChapter() = readerVm.goPreviousChapter()

    fun goNextChapterManual() = readerVm.goNextChapterManual()

    fun retryAutoNext() = readerVm.retryAutoNext()

    fun onRestoreCompleted() = readerVm.onRestoreCompleted()

    fun onPageSlotRetry(slot: ReaderPageSlot) = readerVm.onPageSlotRetry(slot)

    fun updateImagePlan(
        visibleIndices: List<Int>,
        viewportCenterIndex: Float,
        targetSize: ImageTargetSize,
    ) = readerVm.updateImagePlan(visibleIndices, viewportCenterIndex, targetSize)

    fun ensureNextWebtoonSegmentLoaded() = readerVm.ensureNextWebtoonSegmentLoaded()

    fun retryWebtoonSegment(chapterId: String) = readerVm.retryWebtoonSegment(chapterId)

    fun updateWebtoonImagePlan(
        flatPages: List<String>,
        visibleFlatPageIndices: List<Int>,
        viewportCenterFlatPageIndex: Float,
        targetSize: ImageTargetSize,
        webtoonWindow: WebtoonImageWindow,
    ) = readerVm.updateWebtoonImagePlan(flatPages, visibleFlatPageIndices, viewportCenterFlatPageIndex, targetSize, webtoonWindow)

    fun onWebtoonActivePositionChanged(
        chapterIndex: Int,
        pageIndex: Int,
        offsetFraction: Float,
        scrollPx: Float,
        threshold24DpPx: Float,
        isLeadingReady: Boolean,
    ) = readerVm.onWebtoonActivePositionChanged(chapterIndex, pageIndex, offsetFraction, scrollPx, threshold24DpPx, isLeadingReady)

    fun onVisiblePositionChanged(
        pageIndex: Int,
        offsetFraction: Float,
        scrollPx: Float,
        threshold24DpPx: Float,
        isLeadingSlotReady: Boolean,
    ) = readerVm.onVisiblePositionChanged(pageIndex, offsetFraction, scrollPx, threshold24DpPx, isLeadingSlotReady)

    fun onReaderForwardEndReached(lastPageReady: Boolean) = readerVm.onReaderForwardEndReached(lastPageReady)

    fun onUserBacktrackedFromEnd() = readerVm.onUserBacktrackedFromEnd()

    fun setReaderChromeVisible(visible: Boolean) = readerVm.setReaderChromeVisible(visible)

    fun toggleReaderChrome() = readerVm.toggleReaderChrome()

    fun setZoomActive(active: Boolean) = readerVm.setZoomActive(active)

    fun setAutoScrollPlaying(playing: Boolean) = readerVm.setAutoScrollPlaying(playing)

    fun cycleReaderMode() = readerVm.cycleReaderMode()

    fun setChaptersOverlayVisible(visible: Boolean) = readerVm.setChaptersOverlayVisible(visible)

    fun jumpToPage(pageIndex: Int) = readerVm.jumpToPage(pageIndex)

    fun onReaderAppBackgrounded(pauseAutoScroll: Boolean) = readerVm.onReaderAppBackgrounded(pauseAutoScroll)

    // --- settingsVm

    fun setAutoNext(enabled: Boolean) = settingsVm.setAutoNext(enabled)

    fun setPrefetch(enabled: Boolean) = settingsVm.setPrefetch(enabled)

    fun setDataSaver(enabled: Boolean) = settingsVm.setDataSaver(enabled)

    fun setAutoScrollSeconds(seconds: Int) = settingsVm.setAutoScrollSeconds(seconds)

    fun setAutoHideControls(enabled: Boolean) = settingsVm.setAutoHideControls(enabled)

    fun setReduceMotion(enabled: Boolean) = settingsVm.setReduceMotion(enabled)

    fun setKeepScreenOn(enabled: Boolean) = settingsVm.setKeepScreenOn(enabled)

    fun setFullscreen(enabled: Boolean) = settingsVm.setFullscreen(enabled)

    fun setReaderMode(mode: ReaderMode) = settingsVm.setReaderMode(mode)

    fun setImageScaleType(type: ImageScaleType) = settingsVm.setImageScaleType(type)

    fun setCacheEnabled(enabled: Boolean) = settingsVm.setCacheEnabled(enabled)

    fun setClearCacheOnClose(enabled: Boolean) = settingsVm.setClearCacheOnClose(enabled)

    fun setMaxCacheSizeMb(sizeMb: Int) = settingsVm.setMaxCacheSizeMb(sizeMb)

    fun setDnsEnabled(enabled: Boolean) = settingsVm.setDnsEnabled(enabled)

    fun setDnsProvider(provider: DnsProvider) = settingsVm.setDnsProvider(provider)

    fun setDnsCustomEndpoints(endpoints: List<String>) = settingsVm.setDnsCustomEndpoints(endpoints)

    fun clearCaches() = settingsVm.clearCaches()

    fun clearAutoCaches() = settingsVm.clearAutoCaches()

    // --- cacheVm

    fun refreshCacheManager() = cacheVm.refreshCacheManager()

    fun cleanDanglingCache() = cacheVm.cleanDanglingCache()

    fun syncSeriesInCacheManager(sourceId: String, mangaId: String) = cacheVm.syncSeriesInCacheManager(sourceId, mangaId)

    fun deleteCachedImage(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        image: CachedImageEntry,
    ) = cacheVm.deleteCachedImage(sourceId, mangaId, chapterId, image)

    fun deleteCachedChapter(
        sourceId: String,
        mangaId: String,
        chapterId: String,
    ) = cacheVm.deleteCachedChapter(sourceId, mangaId, chapterId)

    fun deleteCachedSeries(
        sourceId: String,
        mangaId: String,
    ) = cacheVm.deleteCachedSeries(sourceId, mangaId)

    fun deleteOtherCacheCategory(category: OtherCacheCategory) = cacheVm.deleteOtherCacheCategory(category)

    fun deleteOtherCacheEntry(entry: CachedOtherEntry) = cacheVm.deleteOtherCacheEntry(entry)

    fun clearAutoCachesFromManager() = cacheVm.clearAutoCachesFromManager()

    fun clearAllLocalChaptersFromManager() = cacheVm.clearAllLocalChaptersFromManager()

    fun clearAllCachesFromManager() = cacheVm.clearAllCachesFromManager()

    fun openSettingsSheet(fromReader: Boolean) {
        if (fromReader) {
            readerVm.setAutoScrollPlaying(false)
        }
        settingsVm.openSettingsSheet(fromReader, cacheVm.cacheManagerState.value.snapshot?.totalBytes)
    }

    fun closeSettingsSheet() = settingsVm.closeSettingsSheet()

    fun openCacheManager() {
        closeSettingsSheet()
        _backStack.update { stack ->
            if (stack.lastOrNull() == AppRoute.CacheManager) stack else stack + AppRoute.CacheManager
        }
        cacheVm.refreshCacheManager()
    }

    fun navigateBack() {
        if (settingsVm.settingsSheet.value.open) {
            closeSettingsSheet()
            return
        }
        val stack = _backStack.value
        if (stack.lastOrNull() is AppRoute.Reader) {
            if (readerVm.reader.value.showChaptersOverlay) {
                readerVm.setChaptersOverlayVisible(false)
                return
            }
            exitReaderToDetails()
            return
        }
        val top = stack.lastOrNull()
        if (top is AppRoute.Browse && catalogVm.browse.value.searchExpanded) {
            catalogVm.setBrowseSearchExpanded(false)
            return
        }
        if (top == AppRoute.History && historyVm.history.value.searchExpanded) {
            historyVm.setHistorySearchExpanded(false)
            return
        }
        if (top is AppRoute.Details && catalogVm.details.value.selectingChapters) {
            catalogVm.clearChapterSelection(exitMode = true)
            return
        }
        if (stack.size > 1) {
            if (top == AppRoute.History) {
                historyVm.cancelChapterSync()
            }
            _backStack.update { it.dropLast(1) }
            val newTop = _backStack.value.lastOrNull()
            if (newTop is AppRoute.Details) {
                val key = catalogVm.consumeDetailsHistoryRefresh()
                if (key != null) {
                    viewModelScope.launch {
                        readerVm.awaitPendingFlush()
                        catalogVm.refreshDetailsHistory(key)
                    }
                }
            } else if (newTop == AppRoute.Sources || newTop == AppRoute.History) {
                // Only a pending write can make the continue card / history list stale, so a plain
                // visit back leaves loaded pages and scroll position alone.
                val hadWrites = catalogVm.consumeLatestHistoryDirty()
                val reloadHistoryList = hadWrites && newTop == AppRoute.History
                if (hadWrites) {
                    viewModelScope.launch {
                        readerVm.awaitPendingFlush()
                        catalogVm.refreshLatestHistory()
                        if (reloadHistoryList) {
                            historyVm.loadHistory(refresh = true)
                        }
                    }
                }
            }
        }
    }

    /** Route pop first so the details screen is already on top when the flush confirms the write. */
    private fun exitReaderToDetails() {
        _backStack.update { stack ->
            val dropped = stack.dropLastWhile { it is AppRoute.Reader }
            if (dropped.isEmpty()) listOf(AppRoute.Sources) else dropped
        }
        val detailsKey = if (_backStack.value.lastOrNull() is AppRoute.Details) {
            catalogVm.consumeDetailsHistoryRefresh()
        } else {
            null
        }
        readerVm.exitReaderToDetails {
            if (detailsKey != null) {
                catalogVm.refreshDetailsHistory(detailsKey)
            }
        }
    }

    val browse: StateFlow<BrowseUiState> get() = catalogVm.browse
    val details: StateFlow<DetailsUiState> get() = catalogVm.details
    val history: StateFlow<HistoryUiState> get() = historyVm.history
    val reader: StateFlow<ReaderUiState> get() = readerVm.reader
    val settings: StateFlow<ReaderSettings> get() = settingsVm.settings
    val settingsSheet: StateFlow<SettingsSheetUiState> get() = settingsVm.settingsSheet
    val cacheManagerState: StateFlow<CacheManagerUiState> get() = cacheVm.cacheManagerState
    val readerNotices get() = readerVm.readerNotices
    val catalogNotices get() = catalogVm.catalogNotices
    val cacheNotices get() = cacheVm.cacheNotices
    val settingsNotices get() = settingsVm.settingsNotices
    val localDownloads: StateFlow<Map<ChapterDownloadKey, ChapterDownloadProgress>> get() = cacheVm.localDownloads
    val localCompletedDownloads: StateFlow<Map<MangaKey, Map<String, ChapterDownloadProgress>>> get() = cacheVm.localCompletedDownloads
    val isUnmeteredNetwork: StateFlow<Boolean> get() = env.isUnmeteredNetwork
    val supportsLocalDisk: Boolean get() = cacheVm.supportsLocalDisk
    val imageController: ReaderImageController get() = readerVm.imageController
}
