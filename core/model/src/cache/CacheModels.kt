package com.masfana.fanacumik.cache

import androidx.compose.runtime.Immutable
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.MangaKey

enum class OtherCacheCategory {
    COVER,
    METADATA,
    SYSTEM,
}

data class CachedImageEntry(
    val pageIndex: Int,
    val url: String,
    val diskKey: String?,
    val localRelPath: String?,
    val localUri: String?,
    val bytes: Long,
    val widthPx: Int,
    val heightPx: Int,
    val cachedAtMs: Long,
    val isLocal: Boolean,
)

data class CachedChapterGroup(
    val sourceId: String,
    val mangaId: String,
    val chapterId: String,
    val chapterTitle: String,
    val chapterNumber: Double,
    val totalPages: Int,
    val cachedPages: Int,
    val totalBytes: Long,
    val isLocalComplete: Boolean,
    val updatedAtMs: Long,
    val images: List<CachedImageEntry>,
    val historyProgress: HistoryCheckpoint? = null,
)

data class CachedSeriesGroup(
    val sourceId: String,
    val mangaId: String,
    val title: String,
    val coverUrl: String,
    val coverBytes: Long,
    val detailsMetadataBytes: Long,
    val totalBytes: Long,
    val localChapterCount: Int,
    val autoChapterCount: Int,
    val updatedAtMs: Long,
    val chapters: List<CachedChapterGroup>,
)

data class CachedOtherEntry(
    val key: String,
    val category: OtherCacheCategory,
    val label: String,
    val subtitle: String,
    val bytes: Long,
    val cachedAtMs: Long,
    val diskKey: String?,
)

@Immutable
data class CacheSnapshot(
    val seriesGroups: List<CachedSeriesGroup>,
    val otherEntries: List<CachedOtherEntry>,
    val localBytes: Long,
    val autoImageBytes: Long,
    val metadataBytes: Long,
    val otherSystemBytes: Long,
    val totalBytes: Long,
    val maxCacheBytes: Long,
    val supportsLocalDisk: Boolean,
)

/** One offline chapter download. Counters live with the state that owns them. */
sealed interface ChapterDownloadState {
    data class Running(val downloadedPages: Int, val totalPages: Int) : ChapterDownloadState
    data class Completed(val downloadedPages: Int, val totalPages: Int) : ChapterDownloadState
    data class Failed(
        val message: String,
        val downloadedPages: Int = 0,
        val totalPages: Int = 0,
    ) : ChapterDownloadState
}

data class ChapterDownloadProgress(
    val chapterId: String,
    val state: ChapterDownloadState,
) {
    val downloadedPages: Int
        get() = when (val s = state) {
            is ChapterDownloadState.Running -> s.downloadedPages
            is ChapterDownloadState.Completed -> s.downloadedPages
            is ChapterDownloadState.Failed -> s.downloadedPages
        }
    val totalPages: Int
        get() = when (val s = state) {
            is ChapterDownloadState.Running -> s.totalPages
            is ChapterDownloadState.Completed -> s.totalPages
            is ChapterDownloadState.Failed -> s.totalPages
        }
    val isRunning: Boolean get() = state is ChapterDownloadState.Running
    val isCompleted: Boolean get() = state is ChapterDownloadState.Completed
    val error: String? get() = (state as? ChapterDownloadState.Failed)?.message
}

data class ChapterDownloadKey(
    val mangaKey: MangaKey,
    val chapterId: String,
)
