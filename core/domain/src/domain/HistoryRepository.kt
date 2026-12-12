package com.masfana.fanacumik.domain

import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.MangaChapterMetaUpdate
import kotlinx.coroutines.flow.StateFlow

/**
 * Reading-history contract; implemented by `core/database`'s `HistoryStore`.
 *
 * Implementations agree on the contract callers rely on: the latest-row ordering and
 * mark-unread deleting the row instead of resetting it. Two behaviours are deliberately
 * platform-specific because `localStorage` is synchronous and quota-bound: the web build
 * coalesces writes and caps rows, and copies a chapter total to the manga's sibling rows in one
 * pass — the SQLite stores reach the same state through SQL. Treat both as part of the contract.
 */
interface HistoryRepository {
    val revision: StateFlow<Long>

    suspend fun upsertCheckpoint(entry: HistoryCheckpoint, notify: Boolean = true)

    suspend fun listRecent(limit: Int = 50, offset: Int = 0): List<HistoryCheckpoint>

    suspend fun latestGlobal(): HistoryCheckpoint?

    suspend fun latestForManga(sourceId: String, mangaId: String): HistoryCheckpoint?

    suspend fun entriesForManga(sourceId: String, mangaId: String): Map<String, HistoryCheckpoint>

    suspend fun markChaptersRead(
        sourceId: String,
        mangaId: String,
        mangaTitle: String,
        coverUrl: String,
        chapters: List<Chapter>,
        chapterTotal: Int? = null,
        chaptersSyncedAtMs: Long = 0L,
    )

    suspend fun markChaptersUnread(sourceId: String, mangaId: String, chapterIds: List<String>)

    suspend fun updateMangaMetadataBatch(updates: List<MangaChapterMetaUpdate>, notify: Boolean = false)

    suspend fun clearAll()

    suspend fun deleteEntry(sourceId: String, mangaId: String, chapterId: String)

    suspend fun deleteManga(sourceId: String, mangaId: String)

    suspend fun close()
}
