package com.masfana.fanacumik.data

import kotlinx.serialization.Serializable

internal object CachedImageCategory {
    const val PAGE = "PAGE"
    const val COVER = "COVER"
    const val METADATA = "METADATA"
    const val OTHER = "OTHER"
}

@Serializable
internal data class MangaManifestRecord(
    val sourceId: String,
    val mangaId: String,
    val title: String,
    val coverUrl: String,
    val description: String = "",
    val authors: List<String> = emptyList(),
    val status: String = "",
    val genres: List<String> = emptyList(),
    val updatedAtMs: Long,
)

@Serializable
internal data class ChapterManifestRecord(
    val sourceId: String,
    val mangaId: String,
    val chapterId: String,
    val chapterTitle: String,
    val chapterNumber: Double,
    val sortOrder: Int,
    val pageUrls: List<String>,
    val pageCount: Int,
    val updatedAtMs: Long,
)

@Serializable
internal data class CachedImageRecord(
    val diskKey: String,
    val sourceId: String,
    val mangaId: String,
    val chapterId: String,
    val pageIndex: Int,
    val url: String,
    val category: String, // "PAGE", "COVER", "METADATA", "OTHER"
    val bytes: Long,
    val widthPx: Int,
    val heightPx: Int,
    val isLocal: Boolean,
    val localRelPath: String?,
    val cachedAtMs: Long,
    val label: String = "",
    val subtitle: String = "",
)

@Serializable
internal data class ChapterUrlDiff(
    val chapterId: String,
    val removedOrChangedDiskKeys: List<String>,
    val removedLocalRelPaths: List<String>,
)

@Serializable
internal data class SeriesSyncResult(
    val removedChapterIds: List<String>,
    val removedDiskKeys: List<String>,
    val removedLocalRelPaths: List<String>,
)

@Serializable
internal data class DanglingPruneResult(
    val prunedImageRows: Int,
    val prunedChapterRows: Int,
    val prunedMangaRows: Int,
)

internal data class CachedImageByteTotals(
    val localBytes: Long,
    val autoBytes: Long,
    val metadataBytes: Long,
)

internal interface ManifestCacheStore {
    suspend fun upsertMangaManifest(record: MangaManifestRecord)
    suspend fun getMangaManifest(sourceId: String, mangaId: String): MangaManifestRecord?
    suspend fun syncSeriesChapters(
        manga: MangaManifestRecord,
        chapters: List<ChapterManifestRecord>,
    ): SeriesSyncResult
    suspend fun listChaptersForManga(sourceId: String, mangaId: String): List<ChapterManifestRecord>
    suspend fun getChapterManifest(sourceId: String, chapterId: String): ChapterManifestRecord?
    suspend fun syncChapterPages(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        chapterTitle: String,
        chapterNumber: Double,
        pageUrls: List<String>,
        updatedAtMs: Long,
    ): ChapterUrlDiff
    suspend fun upsertCachedImage(record: CachedImageRecord)
    suspend fun upsertCachedImages(records: List<CachedImageRecord>)
    suspend fun listAllCachedImages(): List<CachedImageRecord>
    suspend fun listCachedImagesForChapter(sourceId: String, mangaId: String, chapterId: String): List<CachedImageRecord>
    suspend fun listAllMangaManifests(): List<MangaManifestRecord>
    suspend fun listAllChapterManifests(): List<ChapterManifestRecord>
    suspend fun listAutoCachedImagesFifo(limit: Int = 512): List<CachedImageRecord>
    suspend fun deleteCachedImageByKey(diskKey: String)
    suspend fun deleteCachedImagesByKeys(diskKeys: List<String>)
    suspend fun deleteCachedChapterImages(sourceId: String, mangaId: String, chapterId: String, includeLocal: Boolean)
    suspend fun deleteCachedSeriesImages(sourceId: String, mangaId: String, includeLocal: Boolean)
    suspend fun deleteCachedImagesByCategory(category: String, includeLocal: Boolean = false)
    suspend fun clearAutoCachedImages()
    suspend fun clearLocalCachedImages()
    suspend fun clearAllCachedImages()
    suspend fun listAllHistoryEntries(): List<HistoryCheckpoint>
    suspend fun cachedImageByteTotals(): CachedImageByteTotals
    suspend fun pruneDanglingManifests(): DanglingPruneResult
}
