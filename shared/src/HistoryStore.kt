package com.masfana.fanacumik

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
)

/**
 * Reading-history storage contract. Android/JVM back it with SQLite, the web build with
 * `localStorage` (see `src@wasmJs/ReadingHistory.kt`).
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
    )
    suspend fun markChaptersUnread(sourceId: String, mangaId: String, chapterIds: List<String>)
    suspend fun clearAll()
    suspend fun deleteEntry(sourceId: String, mangaId: String, chapterId: String)
    suspend fun deleteManga(sourceId: String, mangaId: String)
    fun close()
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