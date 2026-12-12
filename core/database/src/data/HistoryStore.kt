package com.masfana.fanacumik.data

import com.masfana.fanacumik.domain.HistoryRepository
import kotlinx.coroutines.flow.StateFlow

/**
 * Reading-history storage contract. Android/JVM back it with SQLite, the web build with
 * `localStorage` (see `src@wasmJs/data/ReadingHistory.wasm.kt`).
 *
 * Implementations agree on the contract that callers rely on: the latest-row ordering
 * ([LATEST_CHECKPOINT_COMPARATOR], [latestCheckpoint]), and mark-unread deleting the row instead of
 * resetting it. Two behaviours are deliberately platform-specific because `localStorage` is
 * synchronous and quota-bound:
 * - the web build coalesces writes on a 5 s throttle, keeps at most 500 rows and backs off when the
 *   quota is exceeded; Android/JVM write every upsert and never drop rows,
 * - the web build copies a chapter total to the manga's sibling rows in one pass and dedupes
 *   [updateMangaMetadataBatch] by chapter; the SQLite stores reach the same state through SQL.
 * Treat both lists as part of the contract, not as local optimisation.
 */
interface HistoryStore : HistoryRepository {
    override val revision: StateFlow<Long>

    override suspend fun upsertCheckpoint(entry: HistoryCheckpoint, notify: Boolean)
    override suspend fun listRecent(limit: Int, offset: Int): List<HistoryCheckpoint>
    override suspend fun latestGlobal(): HistoryCheckpoint?
    override suspend fun latestForManga(sourceId: String, mangaId: String): HistoryCheckpoint?
    override suspend fun entriesForManga(sourceId: String, mangaId: String): Map<String, HistoryCheckpoint>
    override suspend fun markChaptersRead(
        sourceId: String,
        mangaId: String,
        mangaTitle: String,
        coverUrl: String,
        chapters: List<Chapter>,
        chapterTotal: Int?,
        chaptersSyncedAtMs: Long,
    )
    override suspend fun markChaptersUnread(sourceId: String, mangaId: String, chapterIds: List<String>)
    override suspend fun updateMangaMetadataBatch(updates: List<MangaChapterMetaUpdate>, notify: Boolean)
    override suspend fun clearAll()
    override suspend fun deleteEntry(sourceId: String, mangaId: String, chapterId: String)
    override suspend fun deleteManga(sourceId: String, mangaId: String)
    override suspend fun close()
}