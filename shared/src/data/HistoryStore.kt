package com.masfana.fanacumik.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Immutable
@Serializable
internal data class HistoryCheckpoint(
    val sourceId: String,
    val mangaId: String,
    val chapterId: String,
    val mangaTitle: String,
    val chapterTitle: String,
    val pageIndex: Int,
    val pageCount: Int,
    val offsetFraction: Float,
    val completed: Boolean,
    val updatedAtMs: Long,
    val coverUrl: String = "",
    val chapterNumber: Double? = null,
    val chapterTotal: Int? = null,
    val chaptersSyncedAtMs: Long = 0L,
)

internal data class MangaChapterMetaUpdate(
    val sourceId: String,
    val mangaId: String,
    val chapterId: String? = null,
    val chapterTitle: String? = null,
    val chapterNumber: Double? = null,
    val chapterTotal: Int? = null,
    val syncedAtMs: Long = 0L,
    val coverUrl: String? = null,
)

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
internal interface HistoryStore {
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



internal fun HistoryCheckpoint.normalized(): HistoryCheckpoint {
    val safeCount = pageCount.coerceAtLeast(1)
    val safeFraction = if (offsetFraction.isFinite()) offsetFraction.coerceIn(0f, 0.9999f) else 0f
    return copy(
        pageCount = safeCount,
        pageIndex = pageIndex.coerceIn(0, safeCount - 1),
        offsetFraction = safeFraction,
    )
}

internal val LATEST_CHECKPOINT_COMPARATOR: Comparator<HistoryCheckpoint> =
    compareByDescending<HistoryCheckpoint> { it.updatedAtMs }.thenBy { it.chapterId }

internal fun Collection<HistoryCheckpoint>.latestCheckpoint(): HistoryCheckpoint? =
    minWithOrNull(LATEST_CHECKPOINT_COMPARATOR)