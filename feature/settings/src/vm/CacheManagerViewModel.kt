package com.masfana.fanacumik.vm

import com.masfana.fanacumik.app.UiNotifications
import com.masfana.fanacumik.cache.CacheSnapshot
import com.masfana.fanacumik.cache.CachedImageEntry
import com.masfana.fanacumik.cache.CachedOtherEntry
import com.masfana.fanacumik.cache.ChapterDownloadKey
import com.masfana.fanacumik.cache.ChapterDownloadProgress
import com.masfana.fanacumik.cache.OtherCacheCategory
import com.masfana.fanacumik.data.DanglingPruneResult
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.domain.AppEnvironment
import com.masfana.fanacumik.platform.currentTimeMillis
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CacheManagerUiState(
    val isLoading: Boolean = false,
    val snapshot: CacheSnapshot? = null,
    val workingKey: String? = null,
)

class CacheManagerViewModel(
    private val env: AppEnvironment,
    private val inspectCacheSnapshot: suspend () -> CacheSnapshot,
    private val combinedCacheSizeBytes: suspend () -> Long,
    private val clearAutoCaches: suspend () -> Result<Unit>,
    private val clearLocalChapters: suspend () -> Result<Unit>,
    private val clearAllCaches: suspend () -> Result<Unit>,
    private val pruneDanglingData: suspend () -> DanglingPruneResult,
    private val settingsSheetCacheBytes: () -> Long?,
    private val setSettingsSheetCacheBytes: (Long) -> Unit,
) {

    private val _cacheManagerState = MutableStateFlow(CacheManagerUiState())

    val cacheManagerState: StateFlow<CacheManagerUiState> = _cacheManagerState.asStateFlow()

    val cacheNotices = UiNotifications()

    val localDownloads: StateFlow<Map<ChapterDownloadKey, ChapterDownloadProgress>> =
        env.downloads.downloadProgress

    val localCompletedDownloads: StateFlow<Map<MangaKey, Map<String, ChapterDownloadProgress>>> =
        env.downloads.localCompletedChapters

    val supportsLocalDisk: Boolean
        get() = env.downloads.supportsLocalDisk

    private var cacheRefreshJob: Job? = null

    private var cacheRefreshGeneration: Long = 0L

    fun refreshCacheManager() {
        cacheRefreshJob?.cancel()
        val gen = ++cacheRefreshGeneration
        cacheRefreshJob = env.scope.launch {
            val startedAtMs = currentTimeMillis()
            _cacheManagerState.update { it.copy(isLoading = true) }
            try {
                val snap = runCatching { inspectCacheSnapshot() }.getOrNull()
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
            env.downloads.deleteCachedImage(sourceId, mangaId, chapterId, image)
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
            env.downloads.deleteCachedChapter(sourceId, mangaId, chapterId)
            dropUnreadHistory(env.history, sourceId, mangaId, setOf(chapterId))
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
            env.downloads.deleteCachedSeries(sourceId, mangaId)
            dropUnreadHistory(env.history, sourceId, mangaId, null)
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
            env.downloads.deleteOtherCategory(category)
        }
    }

    fun deleteOtherCacheEntry(entry: CachedOtherEntry) {
        runCacheManagerAction(
            workingKey = "other|${entry.key}",
            feedbackOnSuccess = "Removed ${entry.label}.",
            feedbackOnError = "Could not remove ${entry.label}.",
            patchSnapshot = { snap -> patchSnapshotRemoveOtherEntry(snap, entry) },
        ) {
            env.downloads.deleteOtherEntry(entry)
        }
    }

    fun clearAutoCachesFromManager() {
        runCacheManagerAction(
            workingKey = "clear_auto",
            feedbackOnSuccess = "Auto-cache cleared. Saved offline chapters kept.",
            feedbackOnError = "Could not clear auto-cache.",
        ) {
            clearAutoCaches().getOrThrow()
        }
    }

    fun clearAllLocalChaptersFromManager() {
        runCacheManagerAction(
            workingKey = "clear_local",
            feedbackOnSuccess = "All saved offline chapters deleted.",
            feedbackOnError = "Could not delete saved chapters.",
        ) {
            clearLocalChapters().getOrThrow()
            dropAllUnreadHistory(env.history)
        }
    }

    fun clearAllCachesFromManager() {
        runCacheManagerAction(
            workingKey = "clear_all",
            feedbackOnSuccess = "All caches and saved chapters cleared.",
            feedbackOnError = "Could not clear caches.",
        ) {
            clearAllCaches().getOrThrow()
            dropAllUnreadHistory(env.history)
        }
    }

    fun cleanDanglingCache() {
        env.scope.launch {
            _cacheManagerState.update { it.copy(workingKey = "prune_dangling") }
            try {
                val prune = runCatching { pruneDanglingData() }.getOrNull()
                val snap = runCatching { inspectCacheSnapshot() }.getOrNull()
                val totalBytes = snap?.totalBytes
                    ?: runCatching { combinedCacheSizeBytes() }
                        .getOrElse { settingsSheetCacheBytes() ?: 0L }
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
                    )
                }
                cacheNotices.show(msg)
                setSettingsSheetCacheBytes(totalBytes)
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
            env.catalog.details(sourceId, mangaId, forceRefresh = true)
        }
    }

    private fun runCacheManagerAction(
        workingKey: String,
        feedbackOnSuccess: String,
        feedbackOnError: String,
        patchSnapshot: ((CacheSnapshot) -> CacheSnapshot)? = null,
        block: suspend () -> Unit,
    ) {
        env.scope.launch {
            _cacheManagerState.update { it.copy(workingKey = workingKey) }
            try {
                val result = runCatching { block() }
                val currentSnap = _cacheManagerState.value.snapshot
                val snap = if (result.isSuccess && patchSnapshot != null && currentSnap != null) {
                    patchSnapshot(currentSnap)
                } else {
                    runCatching { inspectCacheSnapshot() }.getOrNull()
                }
                val totalBytes = snap?.totalBytes
                    ?: runCatching { combinedCacheSizeBytes() }
                        .getOrElse { settingsSheetCacheBytes() ?: 0L }
                _cacheManagerState.update {
                    it.copy(
                        isLoading = false,
                        snapshot = snap ?: it.snapshot,
                    )
                }
                cacheNotices.show(if (result.isSuccess) feedbackOnSuccess else feedbackOnError)
                setSettingsSheetCacheBytes(totalBytes)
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

    fun setSnapshot(snapshot: CacheSnapshot) {
        _cacheManagerState.update { it.copy(snapshot = snapshot) }
    }

}
