package com.masfana.fanacumik.data

interface ManifestCacheStore {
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
