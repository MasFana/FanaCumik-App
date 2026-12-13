package com.masfana.fanacumik.vm

import androidx.compose.runtime.Immutable
import com.masfana.fanacumik.data.ApiException
import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.DanglingPruneResult
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.MangaChapterMetaUpdate
import com.masfana.fanacumik.data.MangaDetails
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.data.isValidHttpsImageUrl
import com.masfana.fanacumik.domain.AppEnvironment
import com.masfana.fanacumik.domain.HistoryRepository
import com.masfana.fanacumik.platform.currentTimeMillis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class HistoryUiState(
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

class HistoryViewModel(
    private val env: AppEnvironment,
    private val clockMs: () -> Long,
    private val routes: () -> List<AppRoute>,
    private val pushRoutes: ((List<AppRoute>) -> List<AppRoute>) -> Unit,
    private val openDetails: (mangaKey: MangaKey, seedTitle: String, seedCover: String) -> Unit,
    private val resumeFromHistory: (HistoryCheckpoint) -> Unit,
    private val withHistoryWrite: suspend (
        bumpClearGeneration: Boolean,
        shouldClearPending: (PendingCheckpoint?) -> Boolean,
        block: suspend () -> Unit,
    ) -> Unit,
    private val markHistoryWrite: () -> Unit,
    private val patchBrowseLatestHistoryMetadata: (Map<MangaKey, MangaChapterMetaUpdate>) -> Unit,
    private val browseLatestHistory: () -> HistoryCheckpoint?,
    private val onHistoryCleared: () -> Unit,
    private val onHistoryDeletedForManga: (MangaKey) -> Unit,
    private val pruneDanglingData: suspend () -> DanglingPruneResult,
) {

    private val _history = MutableStateFlow(HistoryUiState())

    val history: StateFlow<HistoryUiState> = _history.asStateFlow()

    private var historyGeneration: Long = 0L

    /** Whether this app run has a list on screen already; a visit reuses it and a pull re-reads it. */
    private var historyListLoaded = false

    private var historyChapterSyncJob: Job? = null

    private var historySyncGeneration = 0L

    private val attemptedCoverBackfillKeys = HashSet<MangaKey>()

    private val sourceRateLimitUntilMs = HashMap<String, Long>()

    fun openHistoryScreen() {
        _history.update { it.copy(searchExpanded = false, searchQuery = "") }
        pushRoutes { it + AppRoute.History }
        if (!historyListLoaded) loadHistory(refresh = true, userInitiated = false)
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
        // A background re-read of a list already on screen would flash the bar for no reason.
        val showSpinner = refresh && (userInitiated || _history.value.items.isEmpty())
        env.scope.launch {
            val startedAtMs = currentTimeMillis()
            if (refresh) {
                _history.update { cur ->
                    if (showSpinner) {
                        cur.copy(
                            phase = if (cur.items.isNotEmpty()) LoadPhase.REFRESHING else LoadPhase.INITIAL,
                            error = null,
                        )
                    } else {
                        cur.copy(error = null)
                    }
                }
            } else {
                val cur = _history.value
                if (cur.phase != LoadPhase.IDLE || !cur.hasMore) return@launch
                _history.update { it.copy(phase = LoadPhase.LOADING_MORE, error = null) }
            }
            try {
                val offset = if (refresh) 0 else _history.value.items.size
                val page = env.history.listRecent(limit = 50, offset = offset)
                if (gen != historyGeneration) {
                    _history.update { it.copy(phase = LoadPhase.IDLE) }
                    return@launch
                }
                if (refresh) {
                    if (showSpinner) awaitMinSpinnerFloor(startedAtMs)
                    if (gen != historyGeneration) return@launch
                    historyListLoaded = true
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
                if (routes().lastOrNull() == AppRoute.History) {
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
        markHistoryWrite()
        env.scope.launch {
            withHistoryWrite(true, { true }) {
                runCatching { env.history.clearAll() }
            }
            _history.update {
                it.copy(items = emptyList(), hasMore = false, isSyncingChapters = false, error = null)
            }
            onHistoryCleared()
            runCatching { pruneDanglingData() }
        }
    }

    fun deleteHistoryEntry(entry: HistoryCheckpoint) {
        markHistoryWrite()
        env.scope.launch {
            withHistoryWrite(
                false,
                { pending ->
                    pending != null &&
                        pending.sourceId == entry.sourceId &&
                        pending.mangaId == entry.mangaId
                },
            ) {
                runCatching {
                    env.history.deleteManga(entry.sourceId, entry.mangaId)
                }
            }
            _history.update { st ->
                st.copy(
                    items = st.items.filterNot {
                        it.sourceId == entry.sourceId && it.mangaId == entry.mangaId
                    },
                )
            }
            onHistoryDeletedForManga(MangaKey(entry.sourceId, entry.mangaId))
            runCatching { pruneDanglingData() }
        }
    }

    fun openDetailsFromHistory(checkpoint: HistoryCheckpoint) {
        openDetails(
            MangaKey(checkpoint.sourceId, checkpoint.mangaId),
            checkpoint.mangaTitle,
            checkpoint.coverUrl,
        )
    }

    fun openFromHistory(checkpoint: HistoryCheckpoint) {
        resumeFromHistory(checkpoint)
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
                val uCover = u.coverUrl
                val nextCover = if (!uCover.isNullOrBlank() && item.coverUrl.isBlank()) uCover else item.coverUrl
                val sameChapter = u.chapterId == null || u.chapterId == item.chapterId
                val uTitle = u.chapterTitle
                val nextTitle = if (sameChapter && !uTitle.isNullOrBlank()) uTitle else item.chapterTitle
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
        patchBrowseLatestHistoryMetadata(byManga)
    }

    suspend fun recordDetailsMetadata(
        key: MangaKey,
        details: MangaDetails,
        chapters: List<Chapter>,
        isFresh: Boolean,
    ) {
        val existing = _history.value.items.firstOrNull { it.sourceId == key.sourceId && it.mangaId == key.mangaId }
            ?: browseLatestHistory()?.takeIf { it.sourceId == key.sourceId && it.mangaId == key.mangaId }
        val matched = existing?.let { e -> chapters.firstOrNull { it.id == e.chapterId } }
        val validCover = details.cover.takeIf { isValidHttpsImageUrl(it) }
        val update = MangaChapterMetaUpdate(
            sourceId = key.sourceId,
            mangaId = key.mangaId,
            chapterId = matched?.id,
            chapterTitle = matched?.title,
            chapterNumber = matched?.number,
            chapterTotal = chapterTotalFor(chapters),
            syncedAtMs = if (isFresh) clockMs() else 0L,
            coverUrl = validCover,
        )
        runCatching { env.history.updateMangaMetadataBatch(listOf(update), notify = false) }
        patchHistoryAndBrowseMetadata(listOf(update))
    }

    fun syncHistoryChapters(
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
        historyChapterSyncJob = env.scope.launch {
            _history.update { it.copy(isSyncingChapters = true) }
            try {
                if (!explicitPull) delay(MIN_REFRESH_SPINNER_MS)
                // Batches only gate the concurrent fetches; metadata is written once per pass.
                val collected = ArrayList<MangaChapterMetaUpdate>(candidates.size)
                for (batch in candidates.chunked(3)) {
                    collected += coroutineScope {
                        batch.map { entry ->
                            async {
                                val key = MangaKey(entry.sourceId, entry.mangaId)
                                val blockedUntil = sourceRateLimitUntilMs[entry.sourceId] ?: 0L
                                if (clockMs() < blockedUntil) return@async null
                                val details = try {
                                    if (explicitPull) {
                                        // Only a pull-to-refresh or the refresh button spends requests.
                                        if (entry.coverUrl.isBlank()) attemptedCoverBackfillKeys.add(key)
                                        env.catalog.details(
                                            source = key.sourceId,
                                            mangaId = key.mangaId,
                                            forceRefresh = true,
                                        ).value
                                    } else {
                                        // Passive sync never touches the network: it fills metadata from
                                        // data the user already loaded and leaves the rest to an explicit
                                        // refresh, so browsing History is not background traffic.
                                        env.catalog.cachedDetails(key.sourceId, key.mangaId)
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
                                    chapterTotal = chapterTotalFor(deduped),
                                    // Force-refresh results are authoritative; cache hits are at most
                                    // TTL-old, so both may stamp the sync time.
                                    syncedAtMs = clockMs(),
                                    coverUrl = validCover,
                                )
                            }
                        }.awaitAll().filterNotNull()
                    }
                }
                if (collected.isNotEmpty()) {
                    runCatching { env.history.updateMangaMetadataBatch(collected, notify = false) }
                    patchHistoryAndBrowseMetadata(collected)
                }
            } finally {
                // A newer sync may already have taken over the spinner.
                if (syncGen == historySyncGeneration) {
                    _history.update { it.copy(isSyncingChapters = false) }
                }
            }
        }
    }

    fun cancelChapterSync() {
        historyChapterSyncJob?.cancel()
    }

}
