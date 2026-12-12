package com.masfana.fanacumik.domain

import com.masfana.fanacumik.data.ChapterPages
import com.masfana.fanacumik.data.Manga
import com.masfana.fanacumik.data.MangaDetails
import com.masfana.fanacumik.data.RepoResult
import com.masfana.fanacumik.data.Source

/** Catalog access; implemented by `core/network`'s `MangaRepository`. */
interface CatalogRepository {
    suspend fun sources(forceRefresh: Boolean = false): RepoResult<List<Source>>

    suspend fun latest(source: String, page: Int, forceRefresh: Boolean = false): RepoResult<List<Manga>>

    suspend fun search(source: String, query: String, page: Int, forceRefresh: Boolean = false): RepoResult<List<Manga>>

    suspend fun details(
        source: String,
        mangaId: String,
        forceRefresh: Boolean = false,
    ): RepoResult<MangaDetails>

    /**
     * Cache-only counterpart of [details]: a RAM entry inside its TTL, else a fresh disk entry, never
     * a request. A stale disk entry counts as a miss and waits for an explicit refresh.
     */
    suspend fun cachedDetails(source: String, mangaId: String): MangaDetails?

    suspend fun pages(
        source: String,
        mangaId: String,
        chapterId: String,
        forceRefresh: Boolean = false,
    ): RepoResult<ChapterPages>

    suspend fun clearAll()

    suspend fun diskCacheSizeBytes(): Long

    suspend fun removeDiskEntryByKey(key: String)
}
