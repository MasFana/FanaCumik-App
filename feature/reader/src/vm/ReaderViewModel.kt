package com.masfana.fanacumik.vm

import androidx.compose.runtime.Immutable
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import com.masfana.fanacumik.app.UiNotifications
import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.ChapterPages
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.data.RepoResult
import com.masfana.fanacumik.domain.AppEnvironment
import com.masfana.fanacumik.reader.ImageTargetSize
import com.masfana.fanacumik.reader.ReaderChapterSegment
import com.masfana.fanacumik.reader.ReaderImageController
import com.masfana.fanacumik.reader.ReaderMode
import com.masfana.fanacumik.reader.ReaderPageSlot
import com.masfana.fanacumik.reader.ReaderSettings
import com.masfana.fanacumik.reader.SegmentContent
import com.masfana.fanacumik.reader.WebtoonImageWindow
import com.masfana.fanacumik.reader.shouldPrefetchNextChapter
import io.ktor.client.HttpClient
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class AutoNextStatus {
    IDLE,
    LOADING,
    FAILED,
}

/** Pending scroll restore for the reader. The generation makes each request a distinct key. */
data class RestoreRequest(
    val generation: Long,
    val pageIndex: Int,
    val offsetFraction: Float,
    val isRereadPending: Boolean,
)

/** Chapter body lifecycle. [Loading] may carry the pages still on screen during a reload. */
sealed interface ChapterContent {
    data object Idle : ChapterContent
    data class Loading(val previousPages: List<String> = emptyList()) : ChapterContent
    data class Ready(val pages: List<String>, val isStale: Boolean = false) : ChapterContent
    data class Empty(val isStale: Boolean = false) : ChapterContent
    data class Failed(val message: String) : ChapterContent
}

@Immutable
data class ReaderUiState(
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
    /** Playback intent carried into the chapter the auto next is waiting for, so a retry resumes it. */
    val autoNextResumePlaying: Boolean = false,
    val restore: RestoreRequest? = null,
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
    /**
     * Builds the next restore request with the caller-supplied [generation], which comes from the
     * view model's own counter so clearing [restore] does not restart the sequence.
     */
    fun nextRestore(generation: Long, pageIndex: Int, offsetFraction: Float, isRereadPending: Boolean) = RestoreRequest(
        generation = generation,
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

class ReaderViewModel(
    private val env: AppEnvironment,
    private val imageLoader: ImageLoader,
    private val platformContext: PlatformContext,
    private val imageDiskCache: DiskCache?,
    private val httpClient: HttpClient,
    private val memoryTrimEvents: Flow<Unit>,
    private val isAutoDiskCachingAllowed: () -> Boolean,
    private val settings: StateFlow<ReaderSettings>,
    private val clockMs: () -> Long,
    private val markHistoryWrite: () -> Unit,
    private val detailsHistoryFor: (MangaKey) -> Map<String, HistoryCheckpoint>?,
    private val setReaderMode: (ReaderMode) -> Unit,
) {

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
        imageLoader = imageLoader,
        platformContext = platformContext,
        scope = env.scope,
        diskBudgetBytes = { settings.value.maxCacheSizeMb.toLong() * 1024L * 1024L },
        localPagePathResolver = { chapterId, pageIndex ->
            val readerState = _reader.value
            val mangaKey = readerState.mangaKey ?: return@ReaderImageController null
            if (chapterId.startsWith("webtoon:")) {
                val (ch, realIdx) = webtoonFlatSlotMeta.getOrNull(pageIndex) ?: return@ReaderImageController null
                env.downloads.resolveLocalPagePath(mangaKey.sourceId, mangaKey.mangaId, ch.id, realIdx)
            } else {
                env.downloads.resolveLocalPagePath(mangaKey.sourceId, mangaKey.mangaId, chapterId, pageIndex)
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
                env.downloads.recordReaderPageCached(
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
                imageDiskCache?.openSnapshot(diskKey)?.use { snap ->
                    imageDiskCache?.fileSystem?.metadataOrNull(snap.data)?.size
                }
            }.getOrNull()
        },
        httpClient = httpClient,
    )

    private val _reader = MutableStateFlow(ReaderUiState())

    val reader: StateFlow<ReaderUiState> = _reader.asStateFlow()

    val readerNotices = UiNotifications()

    private var manifestJob: Job? = null

    private var readerSessionJob: Job? = null

    private var readerSessionGeneration: Long = 0L

    private var autoNextJob: Job? = null

    private var modeObserveJob: Job? = null

    private var webtoonSegmentJob: Job? = null

    /** Next chapter's page list keyed by chapter id; one entry, so plan ticks cost no request. */
    private var nextChapterPageCache: Pair<String, List<String>>? = null

    private var restoreSequence = 0L

    private var pendingFlushJob: Job? = null

    private var readerTargetSize: ImageTargetSize? = null

    private val historyWriteMutex = Mutex()

    private val checkpoints = CheckpointTracker()

    /** Drops the unflushed checkpoint. Callers flush it first when it still has to reach the store. */
    private fun clearPendingCheckpointState(resetPosition: Boolean = false) {
        checkpoints.clear(resetPosition)
        settleFlushEvents.tryEmit(null)
    }

    private val settleFlushEvents = MutableSharedFlow<PendingCheckpoint?>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    init {
        env.scope.launch {
            memoryTrimEvents.collect {
                imageLoader.memoryCache?.clear()
                imageController.trimDecodedCache()
            }
        }

        env.scope.launch {
            @OptIn(FlowPreview::class)
            settleFlushEvents
                .debounce(750L)
                .collect { emitted ->
                    val pending = checkpoints.pendingCheckpoint
                    if (emitted != null && pending != null) {
                        flushSpecificCheckpoint(pending)
                    }
                }
        }
    }

    fun startSession(session: ReaderSession) {
        val (mangaKey, mangaTitle, coverUrl, chapters, targetIndex, isReread, heroOriginKey, seedCheckpoint, fallbackPages, hasAuthoritativeChapterList) = session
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
            val shownHistory = detailsHistoryFor(mangaKey)
            if (shownHistory != null) {
                putAll(shownHistory)
            }
            if (seedCheckpoint != null && seedCheckpoint.chapterId !in this) {
                put(seedCheckpoint.chapterId, seedCheckpoint)
            }
        }
        val savedForTarget = seedCheckpoint ?: initialHistory[chapters.getOrNull(targetIndex)?.id]
        val baseState = ReaderUiState(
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
        // Marks the first frame as a restore, so the page-0 viewport before the pages land
        // cannot overwrite the saved position.
        _reader.value = if (savedForTarget != null) {
            baseState.copy(
                restore = baseState.nextRestore(++restoreSequence, savedForTarget.pageIndex, savedForTarget.offsetFraction, isReread),
            )
        } else {
            baseState
        }

        modeObserveJob = env.scope.launch {
            env.settings.readerModeFor(mangaKey).distinctUntilChanged().collect { mode ->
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
                                generation = ++restoreSequence,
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

        readerSessionJob = env.scope.launch {
            val initialMode = env.settings.readerModeFor(mangaKey).first()
            val historyMap = runCatching {
                env.history.entriesForManga(mangaKey.sourceId, mangaKey.mangaId)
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

    /** Flips a chapter between read and unread from the chapters list; the row shows the result. */
    fun toggleChapterRead(chapterId: String) {
        val st = _reader.value
        val key = st.mangaKey ?: return
        val chapter = st.chapters.firstOrNull { it.id == chapterId } ?: return
        val wasRead = st.historyByChapterId[chapterId]?.completed == true
        env.scope.launch {
            runCatching {
                withHistoryWrite(
                    bumpClearGeneration = false,
                    // A pending position for this chapter would undo the unread it just set.
                    shouldClearPending = { pending ->
                        !wasRead && pending != null &&
                            pending.sourceId == key.sourceId &&
                            pending.mangaId == key.mangaId &&
                            pending.chapterId == chapterId
                    },
                ) {
                    if (wasRead) {
                        env.history.markChaptersUnread(key.sourceId, key.mangaId, listOf(chapterId))
                    } else {
                        env.history.markChaptersRead(
                            sourceId = key.sourceId,
                            mangaId = key.mangaId,
                            mangaTitle = st.mangaTitle,
                            coverUrl = st.coverUrl,
                            chapters = listOf(chapter),
                            chapterTotal = st.chapters.size.takeIf { st.hasAuthoritativeChapterList },
                            chaptersSyncedAtMs = 0L,
                        )
                    }
                    val map = env.history.entriesForManga(key.sourceId, key.mangaId)
                    _reader.update { it.copy(historyByChapterId = map) }
                }
            }
        }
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
        val oldSnapshot = checkpoints.pendingCheckpoint
        if (oldSnapshot != null) {
            env.scope.launch {
                flushSpecificCheckpoint(oldSnapshot)
            }
        }
        clearPendingCheckpointState(resetPosition = true)

        env.scope.launch {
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

        manifestJob = env.scope.launch {
            _reader.update { cur ->
                // The seed list can be replaced by the authoritative one while pages load; resolve
                // the chapter's live index so a stale seed index cannot point at another chapter.
                val liveIndex = cur.chapters.indexOfFirst { it.id == chapter.id }.takeIf { it >= 0 } ?: chapterIndex
                cur.copy(
                    currentChapterIndex = liveIndex,
                    content = ChapterContent.Loading(),
                    currentPageIndex = 0,
                    zoomActive = false,
                    autoScrollPlaying = if (preserveAutoScroll) cur.autoScrollPlaying else false,
                    chromeVisible = if (preserveChromeHidden) cur.chromeVisible else true,
                    chapterEndReached = false,
                    autoNextStatus = AutoNextStatus.IDLE,
                    autoNextError = null,
                    autoNextResumePlaying = false,
                    showChaptersOverlay = false,
                    restore = null,
                    webtoonSegments = emptyList(),
                )
            }
            try {
                val res = try {
                    env.catalog.pages(key.sourceId, key.mangaId, chapter.id, forceRefresh)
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
                        generation = ++restoreSequence,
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
                        webtoonSegments = listOf(
                            ReaderChapterSegment(
                                chapterIndex = cur.currentChapterIndex,
                                chapter = cur.currentChapter ?: chapter,
                                content = SegmentContent.Ready(pages),
                            ),
                        ),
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
                env.downloads.syncChapterManifest(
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
        env.scope.launch {
            val currentPages = _reader.value.webtoonSegments.firstOrNull { it.chapter.id == slot.chapterId }?.pages ?: st.pages
            imageController.retryPage(
                slot = slot,
                currentPages = currentPages,
                targetSize = targetSize,
                onRefreshManifestOnce = {
                    runCatching {
                        val res = env.catalog.pages(key.sourceId, key.mangaId, slot.chapterId, forceRefresh = true)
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

        val settingsNow = settings.value
        val prefetchAllowed = settingsNow.prefetch
        val strictNext = st.strictNewerIncompleteNext
        val isWebtoonMode = st.mode == ReaderMode.WEBTOON
        val followNext = shouldPrefetchNextChapter(
            prefetch = prefetchAllowed,
            autoNext = settingsNow.autoNext,
            hasNext = strictNext != null,
        )

        val planSequence = ++imagePlanSequence
        env.scope.launch {
            var nextChapterId: String? = null
            var nextChapterPages: List<String>? = null
            // Known from the chapter's first page, not its last three, so the crawl and the boundary
            // decode start early. Cached, so repeated plan ticks issue no request.
            if (followNext) {
                nextChapterPlan(key, strictNext)?.let { (id, nextPages) ->
                    nextChapterId = id
                    nextChapterPages = nextPages
                }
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
                dataSaver = settingsNow.dataSaver,
                nextChapterId = nextChapterId,
                nextChapterPages = nextChapterPages,
                cacheEnabled = isAutoDiskCachingAllowed(),
                decodeNextChapter = settingsNow.autoNext,
            )
        }
    }

    /** Next chapter's id and page list, cached by chapter id; null when it cannot be resolved. */
    private suspend fun nextChapterPlan(key: MangaKey, strictNext: Chapter?): Pair<String, List<String>>? {
        val chapter = strictNext ?: return null
        nextChapterPageCache?.takeIf { it.first == chapter.id }?.let { return it }
        val nextRes = runCatching {
            env.catalog.pages(key.sourceId, key.mangaId, chapter.id, forceRefresh = false)
        }.getOrNull() ?: return null
        syncChapterManifestIfFresh(key, chapter, nextRes, forceRefresh = false)
        return (chapter.id to nextRes.value.pages).also { nextChapterPageCache = it }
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

        webtoonSegmentJob = env.scope.launch {
            try {
                val res = env.catalog.pages(key.sourceId, key.mangaId, nextChapter.id, forceRefresh = false)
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
        webtoonSegmentJob = env.scope.launch {
            try {
                val res = env.catalog.pages(key.sourceId, key.mangaId, chapterId, forceRefresh = true)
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
        webtoonWindow: WebtoonImageWindow,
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
        val settingsNow = settings.value
        val prefetchAllowed = settingsNow.prefetch
        val isWebtoonMode = st.mode == ReaderMode.WEBTOON
        val strictNext = st.strictNewerIncompleteNext
        val followNext = shouldPrefetchNextChapter(
            prefetch = prefetchAllowed,
            autoNext = settingsNow.autoNext,
            hasNext = strictNext != null,
        )
        val planSequence = ++imagePlanSequence
        env.scope.launch {
            val next = if (followNext) nextChapterPlan(key, strictNext) else null
            imageController.setHdTilesEnabled(isWebtoonMode)
            imageController.updatePlan(
                chapterId = "webtoon:${key.sourceId}:${key.mangaId}",
                sequence = planSequence,
                pages = flatPages,
                visibleIndices = visibleFlatPageIndices,
                viewportCenterIndex = viewportCenterFlatPageIndex,
                targetSize = targetSize,
                prefetchEnabled = prefetchAllowed,
                dataSaver = settingsNow.dataSaver,
                nextChapterId = next?.first,
                nextChapterPages = next?.second,
                cacheEnabled = isAutoDiskCachingAllowed(),
                decodeNextChapter = settingsNow.autoNext,
                webtoonWindow = webtoonWindow,
            )
        }
        // Auto-next alone appends the next chapter ahead; without it the segment arrives when the
        // scroll hits the bottom, so nothing of that chapter is fetched before you reach it.
        if (followNext) ensureNextWebtoonSegmentLoaded()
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
                        scrollPx = checkpoints.pendingCheckpoint?.scrollPx ?: checkpoints.lastPersistedScrollPx,
                        clearGeneration = checkpoints.clearGeneration,
                    )
                    env.scope.launch { flushSpecificCheckpoint(completedOld) }
                }
            } else {
                val snap = checkpoints.pendingCheckpoint
                if (snap != null) {
                    env.scope.launch { flushSpecificCheckpoint(snap) }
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
            clearGeneration = checkpoints.clearGeneration,
        )
        if (checkpoints.record(candidate, now, threshold24DpPx)) {
            env.scope.launch {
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
            scrollPx = checkpoints.pendingCheckpoint?.scrollPx ?: checkpoints.lastPersistedScrollPx,
            clearGeneration = checkpoints.clearGeneration,
        )
        checkpoints.setPending(completedCheckpoint)
        env.scope.launch {
            flushSpecificCheckpoint(completedCheckpoint)
        }

        val nextTarget = st.strictNewerIncompleteNext
        val shouldAutoNext = settings.value.autoNext && nextTarget != null
        _reader.update { cur ->
            cur.copy(
                chapterEndReached = true,
                chromeVisible = true,
                autoNextStatus = if (shouldAutoNext) AutoNextStatus.LOADING else AutoNextStatus.IDLE,
                autoNextError = null,
                autoNextResumePlaying = shouldAutoNext && cur.autoScrollPlaying,
                autoScrollPlaying = if (shouldAutoNext) cur.autoScrollPlaying else false,
            )
        }
        if (settings.value.autoNext && nextTarget != null) {
            attemptAutoNext(nextTarget, keepPlaying = st.autoScrollPlaying)
        }
    }

    fun onUserBacktrackedFromEnd() {
        if (_reader.value.chapterEndReached) {
            autoNextJob?.cancel()
            // The completion written at the end is final only while the reader sits there.
            clearPendingCheckpointState()
            _reader.update {
                it.copy(
                    chapterEndReached = false,
                    autoNextStatus = AutoNextStatus.IDLE,
                    autoNextError = null,
                    autoNextResumePlaying = false,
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
        attemptAutoNext(nextTarget, keepPlaying = st.autoNextResumePlaying)
    }

    private fun attemptAutoNext(nextChapter: Chapter, keepPlaying: Boolean) {
        autoNextJob?.cancel()
        val st = _reader.value
        val key = st.mangaKey ?: return
        val targetIdx = st.chapters.indexOfFirst { it.id == nextChapter.id }
        if (targetIdx < 0) return

        autoNextJob = env.scope.launch {
            try {
                val pagesRes = env.catalog.pages(key.sourceId, key.mangaId, nextChapter.id, forceRefresh = false)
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
                switchChapter(
                    targetIndex = targetIdx,
                    isReread = false,
                    preserveAutoScroll = keepPlaying,
                    preserveChromeHidden = keepPlaying && settings.value.autoHideControls,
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
            val autoHide = settings.value.autoHideControls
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
                autoNextResumePlaying = false,
                zoomActive = false,
                autoScrollPlaying = false,
                chapterEndReached = false,
                restore = it.nextRestore(++restoreSequence, clamped, 0f, isRereadPending = false),
            )
        }
    }

    fun onReaderAppBackgrounded(pauseAutoScroll: Boolean) {
        val st = _reader.value
        if (st.mangaKey != null) {
            if (pauseAutoScroll) _reader.update { it.copy(autoScrollPlaying = false) }
            env.scope.launch {
                imageController.cancelSpeculation()
                flushPendingCheckpoint()
            }
        }
    }

    fun exitReaderToDetails(onAfterFlush: suspend () -> Unit) {
        readerSessionJob?.cancel()
        autoNextJob?.cancel()
        manifestJob?.cancel()
        modeObserveJob?.cancel()
        webtoonSegmentJob?.cancel()
        settleFlushEvents.tryEmit(null)
        val snapshot = checkpoints.takePending()
        webtoonFlatSlotMeta = emptyList()
        webtoonChapterPageCounts = emptyMap()
        cachedWebtoonSegmentsRef = null
        cachedWebtoonSingleChapterId = null
        cachedWebtoonSinglePagesRef = null
        _reader.value = ReaderUiState()
        pendingFlushJob = env.scope.launch {
            if (snapshot != null) {
                flushSpecificCheckpoint(snapshot)
            }
            onAfterFlush()
            imageController.cancelAllAndClearState()
        }
    }

    suspend fun flushPendingCheckpoint(): Boolean {
        val snap = checkpoints.pendingCheckpoint ?: return true
        return flushSpecificCheckpoint(snap)
    }

    private suspend fun flushSpecificCheckpoint(cp: PendingCheckpoint): Boolean {
        markHistoryWrite()
        return historyWriteMutex.withLock {
            if (cp.clearGeneration != checkpoints.clearGeneration) {
                return@withLock true
            }
            // A position captured before the completion can still be in flight; never let it undo it.
            if (checkpoints.isSupersededByCompletion(cp)) {
                return@withLock true
            }
            if (checkpoints.isDuplicate(cp)) {
                return@withLock true
            }
            val now = clockMs()
            val entry = cp.toHistoryCheckpoint(now)
            try {
                env.history.upsertCheckpoint(entry)
                checkpoints.markPersisted(cp, now)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                readerNotices.show("Progress couldn't be saved")
                false
            }
        }
    }

    /**
     * The one write path that owns both the lock the reader flushes under and the pending position:
     * [bumpClearGeneration] invalidates in-flight flushes, [shouldClearPending] drops a position that a
     * clear or delete made stale, then [block] reaches the store.
     */
    suspend fun withHistoryWrite(
        bumpClearGeneration: Boolean,
        shouldClearPending: (PendingCheckpoint?) -> Boolean,
        block: suspend () -> Unit,
    ) {
        historyWriteMutex.withLock {
            if (bumpClearGeneration) {
                checkpoints.nextClearGeneration()
            }
            if (shouldClearPending(checkpoints.pendingCheckpoint)) {
                clearPendingCheckpointState()
            }
            block()
        }
    }

    suspend fun awaitPendingFlush() {
        pendingFlushJob?.join()
    }

    fun onHistoryCleared() {
        _reader.update { it.copy(historyByChapterId = emptyMap()) }
    }

    fun onHistoryDeletedForManga(key: MangaKey) {
        _reader.update { st ->
            if (st.mangaKey != key) {
                st
            } else {
                st.copy(historyByChapterId = emptyMap())
            }
        }
    }

    fun onAutoNextDisabled() {
        autoNextJob?.cancel()
        _reader.update {
            it.copy(autoNextStatus = AutoNextStatus.IDLE, autoNextError = null)
        }
    }

    fun cancelImageSpeculation() {
        env.scope.launch { imageController.cancelSpeculation() }
    }

    fun showReaderChrome() {
        if (_reader.value.mangaKey != null) {
            _reader.update { it.copy(chromeVisible = true) }
        }
    }

    fun refreshChapterList(
        key: MangaKey,
        title: String,
        coverUrl: String,
        chapters: List<Chapter>,
        historyByChapterId: Map<String, HistoryCheckpoint>,
        currentChapterId: String,
        matchIndex: Int,
    ) {
        _reader.update { st ->
            if (st.mangaKey == key && (st.currentChapter?.id == currentChapterId || !st.hasAuthoritativeChapterList)) {
                val updatedSegments = reconcileWebtoonSegments(st.webtoonSegments, chapters)
                val activeIdx = st.currentChapter?.id?.let { curId ->
                    chapters.indexOfFirst { it.id == curId }.takeIf { it >= 0 }
                } ?: matchIndex
                st.copy(
                    mangaTitle = title,
                    coverUrl = coverUrl.ifBlank { st.coverUrl },
                    chapters = chapters,
                    currentChapterIndex = activeIdx,
                    hasAuthoritativeChapterList = true,
                    historyByChapterId = historyByChapterId,
                    webtoonSegments = updatedSegments,
                )
            } else st
        }
    }

    suspend fun refreshHistoryIndicators(readerVisible: Boolean) {
        val readerKey = _reader.value.mangaKey
        if (readerKey != null && readerVisible) {
            val pending = checkpoints.pendingCheckpoint
            if (pending != null &&
                pending.sourceId == readerKey.sourceId &&
                pending.mangaId == readerKey.mangaId &&
                pending.clearGeneration == checkpoints.clearGeneration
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
                    env.history.entriesForManga(readerKey.sourceId, readerKey.mangaId)
                }.getOrNull()
                if (map != null) {
                    _reader.update { it.copy(historyByChapterId = map) }
                }
            }
        }
    }
}
