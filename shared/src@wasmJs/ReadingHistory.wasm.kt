package com.masfana.fanacumik

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.browser.localStorage
import kotlinx.serialization.json.Json

/**
 * Browser history store. Mirrors the SQLite semantics (one row per chapter, latest-per-manga
 * compaction, newest-first ordering with insertion-order tiebreak) on top of `localStorage`.
 */
internal class ReadingHistory(
    private val storageKey: String = STORAGE_KEY,
) : HistoryStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val _revision = MutableStateFlow(0L)
    override val revision: StateFlow<Long> = _revision.asStateFlow()
    private var rows: MutableList<HistoryCheckpoint>? = null
    private var closed = false

    override suspend fun upsertCheckpoint(entry: HistoryCheckpoint): Unit = mutex.withLock {
        val all = load()
        val normalized = entry.normalized()
        val index = all.indexOfFirst {
            it.sourceId == normalized.sourceId &&
                it.mangaId == normalized.mangaId &&
                it.chapterId == normalized.chapterId
        }
        if (index >= 0) {
            val existing = all[index]
            all[index] = normalized.copy(
                coverUrl = if (normalized.coverUrl.isNotEmpty()) normalized.coverUrl else existing.coverUrl,
            )
        } else {
            all += normalized
        }
        persist(all)
        _revision.value += 1L
    }

    override suspend fun listRecent(limit: Int, offset: Int): List<HistoryCheckpoint> = mutex.withLock {
        load().withIndex()
            .groupBy { it.value.sourceId to it.value.mangaId }
            .values
            .map { group -> group.maxWith(compareBy({ it.value.updatedAtMs }, { it.index })) }
            .sortedWith(
                compareByDescending<IndexedValue<HistoryCheckpoint>> { it.value.updatedAtMs }
                    .thenBy { it.value.sourceId }
                    .thenBy { it.value.mangaId }
                    .thenBy { it.value.chapterId },
            )
            .drop(offset.coerceAtLeast(0))
            .take(limit.coerceAtLeast(1))
            .map { it.value.normalized() }
    }

    override suspend fun latestGlobal(): HistoryCheckpoint? = mutex.withLock {
        load().minWithOrNull(
            compareByDescending<HistoryCheckpoint> { it.updatedAtMs }
                .thenBy { it.sourceId }
                .thenBy { it.mangaId }
                .thenBy { it.chapterId },
        )?.normalized()
    }

    override suspend fun latestForManga(sourceId: String, mangaId: String): HistoryCheckpoint? = mutex.withLock {
        load().filter { it.sourceId == sourceId && it.mangaId == mangaId }
            .minWithOrNull(
                compareByDescending<HistoryCheckpoint> { it.updatedAtMs }.thenBy { it.chapterId },
            )
            ?.normalized()
    }

    override suspend fun entriesForManga(
        sourceId: String,
        mangaId: String,
    ): Map<String, HistoryCheckpoint> = mutex.withLock {
        load().filter { it.sourceId == sourceId && it.mangaId == mangaId }
            .associate { it.chapterId to it.normalized() }
    }

    override suspend fun clearAll(): Unit = mutex.withLock {
        load().clear()
        persist(emptyList())
        _revision.value += 1L
    }

    override suspend fun deleteEntry(
        sourceId: String,
        mangaId: String,
        chapterId: String,
    ): Unit = mutex.withLock {
        val all = load()
        all.removeAll { it.sourceId == sourceId && it.mangaId == mangaId && it.chapterId == chapterId }
        persist(all)
        _revision.value += 1L
    }

    override suspend fun deleteManga(sourceId: String, mangaId: String): Unit = mutex.withLock {
        val all = load()
        all.removeAll { it.sourceId == sourceId && it.mangaId == mangaId }
        persist(all)
        _revision.value += 1L
    }

    override fun close() {
        closed = true
    }

    private fun load(): MutableList<HistoryCheckpoint> {
        check(!closed) { "ReadingHistory has been closed" }
        rows?.let { return it }
        val raw = runCatching { localStorage.getItem(storageKey) }.getOrNull()
        val restored = if (raw.isNullOrBlank()) {
            mutableListOf()
        } else {
            runCatching { json.decodeFromString<List<HistoryCheckpoint>>(raw).toMutableList() }
                .getOrElse { mutableListOf() }
        }
        rows = restored
        return restored
    }

    private fun persist(all: List<HistoryCheckpoint>) {
        runCatching { localStorage.setItem(storageKey, json.encodeToString(all)) }
    }

    private companion object {
        const val STORAGE_KEY = "fana-cumik/history-v1"
    }
}