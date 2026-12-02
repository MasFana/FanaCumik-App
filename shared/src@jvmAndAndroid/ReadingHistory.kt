package com.masfana.fanacumik

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

internal class ReadingHistory(
    private val dbPath: String,
    private val driver: BundledSQLiteDriver = BundledSQLiteDriver(),
) : HistoryStore {
    private val dbDispatcher = Dispatchers.IO.limitedParallelism(1)
    private var connection: SQLiteConnection? = null
    private var closed = false

    private val _revision = MutableStateFlow(0L)
    override val revision: StateFlow<Long> = _revision.asStateFlow()

    override suspend fun upsertCheckpoint(entry: HistoryCheckpoint): Unit = withContext(dbDispatcher) {
        val conn = ensureConnection()
        val safeCount = entry.pageCount.coerceAtLeast(1)
        val safeIndex = entry.pageIndex.coerceIn(0, safeCount - 1)
        val safeFraction = if (entry.offsetFraction.isFinite()) {
            entry.offsetFraction.coerceIn(0f, 0.9999f)
        } else {
            0f
        }
        val sql = """
            INSERT INTO reading_history (
                source_id, manga_id, chapter_id, manga_title, chapter_title,
                page_index, page_count, offset_fraction, completed, updated_at_ms, cover_url
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(source_id, manga_id, chapter_id) DO UPDATE SET
                manga_title = excluded.manga_title,
                chapter_title = excluded.chapter_title,
                page_index = excluded.page_index,
                page_count = excluded.page_count,
                offset_fraction = excluded.offset_fraction,
                completed = excluded.completed,
                updated_at_ms = excluded.updated_at_ms,
                cover_url = CASE
                    WHEN excluded.cover_url != '' THEN excluded.cover_url
                    ELSE reading_history.cover_url
                END
        """.trimIndent()
        conn.prepare(sql).use { stmt ->
            stmt.bindText(1, entry.sourceId)
            stmt.bindText(2, entry.mangaId)
            stmt.bindText(3, entry.chapterId)
            stmt.bindText(4, entry.mangaTitle)
            stmt.bindText(5, entry.chapterTitle)
            stmt.bindInt(6, safeIndex)
            stmt.bindInt(7, safeCount)
            stmt.bindDouble(8, safeFraction.toDouble())
            stmt.bindInt(9, if (entry.completed) 1 else 0)
            stmt.bindLong(10, entry.updatedAtMs)
            stmt.bindText(11, entry.coverUrl)
            stmt.step()
        }
        _revision.value += 1L
    }

    override suspend fun listRecent(limit: Int, offset: Int): List<HistoryCheckpoint> = withContext(dbDispatcher) {
        val conn = ensureConnection()
        val sql = """
            SELECT source_id, manga_id, chapter_id, manga_title, chapter_title,
                   page_index, page_count, offset_fraction, completed, updated_at_ms, cover_url
            FROM (
                SELECT *,
                       ROW_NUMBER() OVER (
                           PARTITION BY source_id, manga_id
                           ORDER BY updated_at_ms DESC, rowid DESC
                       ) AS rn
                FROM reading_history
            )
            WHERE rn = 1
            ORDER BY updated_at_ms DESC, source_id ASC, manga_id ASC, chapter_id ASC
            LIMIT ? OFFSET ?
        """.trimIndent()
        buildList {
            conn.prepare(sql).use { stmt ->
                stmt.bindInt(1, limit.coerceAtLeast(1))
                stmt.bindInt(2, offset.coerceAtLeast(0))
                while (stmt.step()) {
                    add(readRow(stmt))
                }
            }
        }
    }

    override suspend fun latestGlobal(): HistoryCheckpoint? = withContext(dbDispatcher) {
        val conn = ensureConnection()
        val sql = """
            SELECT source_id, manga_id, chapter_id, manga_title, chapter_title,
                   page_index, page_count, offset_fraction, completed, updated_at_ms, cover_url
            FROM reading_history
            ORDER BY updated_at_ms DESC, source_id ASC, manga_id ASC, chapter_id ASC
            LIMIT 1
        """.trimIndent()
        conn.prepare(sql).use { stmt ->
            if (stmt.step()) readRow(stmt) else null
        }
    }

    override suspend fun latestForManga(sourceId: String, mangaId: String): HistoryCheckpoint? = withContext(dbDispatcher) {
        val conn = ensureConnection()
        val sql = """
            SELECT source_id, manga_id, chapter_id, manga_title, chapter_title,
                   page_index, page_count, offset_fraction, completed, updated_at_ms, cover_url
            FROM reading_history
            WHERE source_id = ? AND manga_id = ?
            ORDER BY updated_at_ms DESC, chapter_id ASC
            LIMIT 1
        """.trimIndent()
        conn.prepare(sql).use { stmt ->
            stmt.bindText(1, sourceId)
            stmt.bindText(2, mangaId)
            if (stmt.step()) readRow(stmt) else null
        }
    }

    override suspend fun entriesForManga(sourceId: String, mangaId: String): Map<String, HistoryCheckpoint> =
        withContext(dbDispatcher) {
            val conn = ensureConnection()
            val sql = """
                SELECT source_id, manga_id, chapter_id, manga_title, chapter_title,
                       page_index, page_count, offset_fraction, completed, updated_at_ms, cover_url
                FROM reading_history
                WHERE source_id = ? AND manga_id = ?
            """.trimIndent()
            buildMap {
                conn.prepare(sql).use { stmt ->
                    stmt.bindText(1, sourceId)
                    stmt.bindText(2, mangaId)
                    while (stmt.step()) {
                        val row = readRow(stmt)
                        put(row.chapterId, row)
                    }
                }
            }
        }

    override suspend fun clearAll(): Unit = withContext(dbDispatcher) {
        val conn = ensureConnection()
        conn.execSQL("DELETE FROM reading_history")
        _revision.value += 1L
    }

    override suspend fun deleteEntry(sourceId: String, mangaId: String, chapterId: String): Unit =
        withContext(dbDispatcher) {
            val conn = ensureConnection()
            conn.prepare(
                "DELETE FROM reading_history WHERE source_id = ? AND manga_id = ? AND chapter_id = ?",
            ).use { stmt ->
                stmt.bindText(1, sourceId)
                stmt.bindText(2, mangaId)
                stmt.bindText(3, chapterId)
                stmt.step()
            }
            _revision.value += 1L
        }

    override suspend fun deleteManga(sourceId: String, mangaId: String): Unit =
        withContext(dbDispatcher) {
            val conn = ensureConnection()
            conn.prepare(
                "DELETE FROM reading_history WHERE source_id = ? AND manga_id = ?",
            ).use { stmt ->
                stmt.bindText(1, sourceId)
                stmt.bindText(2, mangaId)
                stmt.step()
            }
            _revision.value += 1L
        }

    override fun close() {
        runBlocking(dbDispatcher) {
            closed = true
            runCatching { connection?.close() }
            connection = null
        }
    }

    private fun ensureConnection(): SQLiteConnection {
        check(!closed) { "ReadingHistory has been closed" }
        val existing = connection
        if (existing != null) return existing
        val conn = driver.open(dbPath)
        try {
            val version = conn.prepare("PRAGMA user_version").use { stmt ->
                if (stmt.step()) stmt.getInt(0) else 0
            }
            if (version < 1) {
                conn.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS reading_history (
                        source_id TEXT NOT NULL,
                        manga_id TEXT NOT NULL,
                        chapter_id TEXT NOT NULL,
                        manga_title TEXT NOT NULL,
                        chapter_title TEXT NOT NULL,
                        page_index INTEGER NOT NULL,
                        page_count INTEGER NOT NULL,
                        offset_fraction REAL NOT NULL,
                        completed INTEGER NOT NULL,
                        updated_at_ms INTEGER NOT NULL,
                        cover_url TEXT NOT NULL DEFAULT '',
                        PRIMARY KEY (source_id, manga_id, chapter_id)
                    )
                    """.trimIndent(),
                )
                conn.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_history_updated ON reading_history(updated_at_ms DESC)",
                )
                conn.execSQL(
                    "CREATE INDEX IF NOT EXISTS idx_history_manga_updated ON reading_history(source_id, manga_id, updated_at_ms DESC)",
                )
                conn.execSQL("PRAGMA user_version = 2")
            } else if (version < 2) {
                conn.execSQL("ALTER TABLE reading_history ADD COLUMN cover_url TEXT NOT NULL DEFAULT ''")
                conn.execSQL("PRAGMA user_version = 2")
            }
            connection = conn
            return conn
        } catch (t: Throwable) {
            runCatching { conn.close() }
            throw t
        }
    }

    private fun readRow(stmt: androidx.sqlite.SQLiteStatement): HistoryCheckpoint {
        val pageCount = stmt.getInt(6).coerceAtLeast(1)
        val pageIndex = stmt.getInt(5).coerceIn(0, pageCount - 1)
        val rawFraction = stmt.getDouble(7).toFloat()
        val safeFraction = if (rawFraction.isFinite()) rawFraction.coerceIn(0f, 0.9999f) else 0f
        return HistoryCheckpoint(
            sourceId = stmt.getText(0),
            mangaId = stmt.getText(1),
            chapterId = stmt.getText(2),
            mangaTitle = stmt.getText(3),
            chapterTitle = stmt.getText(4),
            pageIndex = pageIndex,
            pageCount = pageCount,
            offsetFraction = safeFraction,
            completed = stmt.getInt(8) != 0,
            updatedAtMs = stmt.getLong(9),
            coverUrl = stmt.getText(10),
        )
    }
}
