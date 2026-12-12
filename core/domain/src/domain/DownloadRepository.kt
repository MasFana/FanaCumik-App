package com.masfana.fanacumik.domain

import com.masfana.fanacumik.cache.CacheSnapshot
import com.masfana.fanacumik.cache.CachedImageEntry
import com.masfana.fanacumik.cache.CachedOtherEntry
import com.masfana.fanacumik.cache.ChapterDownloadKey
import com.masfana.fanacumik.cache.ChapterDownloadProgress
import com.masfana.fanacumik.cache.OtherCacheCategory
import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.ChapterPages
import com.masfana.fanacumik.data.DanglingPruneResult
import com.masfana.fanacumik.data.MangaDetails
import com.masfana.fanacumik.data.MangaKey
import kotlinx.coroutines.flow.StateFlow

/** Local chapters, offline series and cache-manifest work; implemented by `core/database`'s `CacheManager`. */
interface DownloadRepository {
    val supportsLocalDisk: Boolean

    val localCompletedChapters: StateFlow<Map<MangaKey, Map<String, ChapterDownloadProgress>>>

    val downloadProgress: StateFlow<Map<ChapterDownloadKey, ChapterDownloadProgress>>

    suspend fun warmLocalIndex()

    suspend fun totalCacheBytes(): Long

    fun resolveLocalPagePath(sourceId: String, mangaId: String, chapterId: String, pageIndex: Int): String?

    suspend fun readLocalChapterPages(sourceId: String, mangaId: String, chapterId: String): ChapterPages?

    suspend fun readOfflineSeriesDetails(sourceId: String, mangaId: String): MangaDetails?

    suspend fun syncSeriesManifest(sourceId: String, details: MangaDetails)

    suspend fun syncChapterManifest(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        chapterTitle: String,
        chapterNumber: Double,
        pageUrls: List<String>,
    )

    fun recordReaderPageCached(
        sourceId: String,
        mangaId: String,
        mangaTitle: String,
        coverUrl: String,
        chapterId: String,
        chapterTitle: String,
        chapterNumber: Double,
        totalPages: Int,
        pageIndex: Int,
        url: String,
        diskKey: String,
        bytes: Long,
        widthPx: Int,
        heightPx: Int,
    )

    fun recordOtherImageCached(
        url: String,
        diskKey: String,
        bytes: Long,
        category: OtherCacheCategory = OtherCacheCategory.COVER,
        label: String = "",
    )

    fun recordMetadataCached(
        key: String,
        bytes: Long,
        label: String,
        sourceId: String? = null,
        mangaId: String? = null,
    )

    fun removeMetadataRecord(key: String)

    fun enqueueLocalChapter(
        mangaKey: MangaKey,
        mangaTitle: String,
        coverUrl: String,
        chapter: Chapter,
        forceRefresh: Boolean = false,
    )

    fun enqueueLocalSeries(
        mangaKey: MangaKey,
        mangaTitle: String,
        coverUrl: String,
        chapters: List<Chapter>,
    )

    fun cancelLocalChapter(mangaKey: MangaKey, chapterId: String)

    fun cancelLocalSeries(mangaKey: MangaKey)

    suspend fun deleteLocalChapter(mangaKey: MangaKey, chapterId: String)

    suspend fun deleteLocalSeries(mangaKey: MangaKey)

    suspend fun pruneDanglingData(): DanglingPruneResult

    suspend fun inspectSnapshot(maxCacheBytes: Long): CacheSnapshot

    suspend fun deleteCachedImage(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        image: CachedImageEntry,
    )

    suspend fun deleteCachedChapter(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        includeLocal: Boolean = true,
    )

    suspend fun deleteCachedSeries(
        sourceId: String,
        mangaId: String,
        includeLocal: Boolean = true,
    )

    suspend fun deleteOtherEntry(entry: CachedOtherEntry)

    suspend fun deleteOtherCategory(category: OtherCacheCategory)

    suspend fun enforceAutoCacheBudget(maxBytes: Long)

    suspend fun clearAutoCachesOnly()

    suspend fun clearLocalChaptersOnly()

    suspend fun clearEverything()
}
