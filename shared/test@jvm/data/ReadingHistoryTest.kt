package com.masfana.fanacumik.data

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.masfana.fanacumik.reader.computeRestoreScrollOffsetPx
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class ReadingHistoryTest {

    @Test
    fun `checkpoints persist across reopen clamp on shrink and isolate clearAll`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-history-test")
        val dbPath = tempDir.resolve("history.db").toString()
        val store1 = ReadingHistory(dbPath)
        try {
            // Save two chapters for same manga
            store1.upsertCheckpoint(
                HistoryCheckpoint(
                    sourceId = "mangadex",
                    mangaId = "m1",
                    chapterId = "ch_a",
                    mangaTitle = "Title One",
                    chapterTitle = "Ch. 1",
                    pageIndex = 2,
                    pageCount = 10,
                    offsetFraction = 0.40f,
                    completed = false,
                    updatedAtMs = 1000L,
                    coverUrl = "https://cdn.example/cover.jpg",
                ),
            )
            store1.upsertCheckpoint(
                HistoryCheckpoint(
                    sourceId = "mangadex",
                    mangaId = "m1",
                    chapterId = "ch_b",
                    mangaTitle = "Title One",
                    chapterTitle = "Ch. 2",
                    pageIndex = 0,
                    pageCount = 8,
                    offsetFraction = 0.0f,
                    completed = false,
                    updatedAtMs = 2000L,
                ),
            )
            store1.upsertCheckpoint(
                HistoryCheckpoint(
                    sourceId = "asura",
                    mangaId = "m2",
                    chapterId = "ch_m2",
                    mangaTitle = "Title Two",
                    chapterTitle = "Ch. 5",
                    pageIndex = 1,
                    pageCount = 10,
                    offsetFraction = 0.25f,
                    completed = false,
                    updatedAtMs = 1500L,
                ),
            )
        } finally {
            store1.close()
        }

        // Reopen store and verify ordering + fractional offset restore across different viewport height
        val store2 = ReadingHistory(dbPath)
        try {
            // listRecent compacts multiple chapters of same manga into the latest read
            val rows = store2.listRecent()
            assertEquals(2, rows.size)
            assertEquals("ch_b", rows[0].chapterId)
            assertEquals("ch_m2", rows[1].chapterId)

            // Per-chapter checkpoints remain intact for Details/Reader
            val m1Chapters = store2.entriesForManga("mangadex", "m1")
            assertEquals(2, m1Chapters.size)
            val chA = m1Chapters["ch_a"]!!
            assertEquals("ch_b", m1Chapters["ch_b"]?.chapterId)
            assertEquals(2, chA.pageIndex)
            assertEquals(0.40f, chA.offsetFraction, 0.001f)
            assertEquals("https://cdn.example/cover.jpg", chA.coverUrl)
            val restoredPx = computeRestoreScrollOffsetPx(chA.offsetFraction, measuredItemHeightPx = 2500)
            assertEquals(1000, restoredPx)

            // Shrunk manifest clamps pageIndex safely
            val shrunkPageCount = 2
            val clampedIndex = chA.pageIndex.coerceIn(0, shrunkPageCount - 1)
            assertEquals(1, clampedIndex)
            // Deleting a manga from History removes all its chapters without revealing older chapters
            store2.deleteManga("mangadex", "m1")
            assertTrue(store2.entriesForManga("mangadex", "m1").isEmpty())
            val afterMangaDelete = store2.listRecent()
            assertEquals(1, afterMangaDelete.size)
            assertEquals("ch_m2", afterMangaDelete.single().chapterId)
            // Clear history deletes remaining rows
            store2.clearAll()
            assertTrue(store2.listRecent().isEmpty())
            assertNull(store2.latestGlobal())
        } finally {
            store2.close()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `throttled periodic writes preserve progress when interrupted before settle`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-throttle-test")
        val dbPath = tempDir.resolve("history.db").toString()
        val store = ReadingHistory(dbPath)
        val clock = AtomicLong(10_000L)

        try {
            // Simulate continuous scrolling: first ready position, then >=2s periodic writes
            var lastWriteTime = 0L
            var lastPage = -1
            var lastScrollPx = 0f

            suspend fun recordReadyPosition(page: Int, scrollPx: Float, fraction: Float) {
                val now = clock.get()
                val first = lastPage == -1
                val deltaPx = kotlin.math.abs(scrollPx - lastScrollPx)
                val periodic = now - lastWriteTime >= 2000L && (page != lastPage || deltaPx >= 24f)
                if (first || periodic) {
                    store.upsertCheckpoint(
                        HistoryCheckpoint(
                            sourceId = "mangadex",
                            mangaId = "m1",
                            chapterId = "ch1",
                            mangaTitle = "Title",
                            chapterTitle = "Ch. 1",
                            pageIndex = page,
                            pageCount = 12,
                            offsetFraction = fraction,
                            completed = false,
                            updatedAtMs = now,
                        ),
                    )
                    lastWriteTime = now
                    lastPage = page
                    lastScrollPx = scrollPx
                }
            }

            recordReadyPosition(page = 0, scrollPx = 0f, fraction = 0.0f)
            // 1s later: should throttle
            clock.addAndGet(1000L)
            recordReadyPosition(page = 0, scrollPx = 300f, fraction = 0.25f)
            assertEquals(0, store.latestGlobal()?.pageIndex)

            // 2.2s later (>2s): should persist periodic checkpoint
            clock.addAndGet(2200L)
            recordReadyPosition(page = 1, scrollPx = 1200f, fraction = 0.15f)
            clock.addAndGet(2200L)
            recordReadyPosition(page = 3, scrollPx = 2800f, fraction = 0.55f)

            val saved = store.latestGlobal()
            assertNotNull(saved)
            assertEquals(3, saved.pageIndex)
            assertEquals(0.55f, saved.offsetFraction, 0.001f)
            assertFalse(saved.completed)
        } finally {
            store.close()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `sqlite v2 database upgrades to current schema preserving history and pruning dangling manifests on delete`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-history-v2-upgrade")
        val dbPath = tempDir.resolve("history.db").toString()
        val driver = BundledSQLiteDriver()
        val v2Conn = driver.open(dbPath)
        try {
            v2Conn.execSQL(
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
            v2Conn.execSQL(
                """
                INSERT INTO reading_history (
                    source_id, manga_id, chapter_id, manga_title, chapter_title,
                    page_index, page_count, offset_fraction, completed, updated_at_ms, cover_url
                ) VALUES (
                    'src1', 'm_v2', 'ch_v2', 'Legacy Title', 'Legacy Ch 1',
                    3, 12, 0.45, 0, 5000, 'https://img.example/legacy.png'
                )
                """.trimIndent(),
            )
            v2Conn.execSQL("PRAGMA user_version = 2")
        } finally {
            v2Conn.close()
        }

        val store1 = ReadingHistory(dbPath)
        try {
            val rows = store1.listRecent()
            assertEquals(1, rows.size)
            val row = rows.single()
            assertEquals("src1", row.sourceId)
            assertEquals("m_v2", row.mangaId)
            assertEquals("ch_v2", row.chapterId)
            assertEquals("Legacy Title", row.mangaTitle)
            assertEquals("Legacy Ch 1", row.chapterTitle)
            assertEquals(3, row.pageIndex)
            assertEquals(12, row.pageCount)
            assertEquals(0.45f, row.offsetFraction, 0.001f)
            assertEquals("https://img.example/legacy.png", row.coverUrl)

            store1.upsertMangaManifest(
                MangaManifestRecord(
                    sourceId = "src1",
                    mangaId = "m_v2",
                    title = "Legacy Title",
                    coverUrl = "https://img.example/legacy.png",
                    description = "Upgraded description",
                    authors = listOf("Author V2"),
                    status = "ongoing",
                    genres = listOf("Action", "Drama"),
                    updatedAtMs = 6_000L,
                ),
            )
            store1.syncChapterPages(
                sourceId = "src1",
                mangaId = "m_v2",
                chapterId = "ch_v2",
                chapterTitle = "Legacy Ch 1",
                chapterNumber = 1.0,
                pageUrls = listOf("https://img.example/p0.png", "https://img.example/p1.png"),
                updatedAtMs = 6_000L,
            )
            val manifest = store1.getMangaManifest("src1", "m_v2")
            assertNotNull(manifest)
            assertEquals(listOf("Author V2"), manifest.authors)
            assertEquals("ongoing", manifest.status)
            assertEquals(listOf("Action", "Drama"), manifest.genres)
        } finally {
            store1.close()
        }

        val inspectConn = driver.open(dbPath)
        try {
            val userVersion = inspectConn.prepare("PRAGMA user_version").use { stmt ->
                if (stmt.step()) stmt.getInt(0) else -1
            }
            assertEquals(7, userVersion)
            val tables = buildSet {
                inspectConn.prepare("SELECT name FROM sqlite_master WHERE type = 'table'").use { stmt ->
                    while (stmt.step()) {
                        add(stmt.getText(0))
                    }
                }
            }
            assertTrue("manga_manifest" in tables)
            assertTrue("chapter_manifest" in tables)
            assertTrue("cached_image_index" in tables)
            assertTrue("reading_latest" in tables)
        } finally {
            inspectConn.close()
        }

        val store2 = ReadingHistory(dbPath)
        try {
            assertEquals(1, store2.listAllMangaManifests().size)
            assertEquals(1, store2.listAllChapterManifests().size)
            store2.deleteManga("src1", "m_v2")
            assertTrue(store2.listAllMangaManifests().isEmpty())
            assertTrue(store2.listAllChapterManifests().isEmpty())
        } finally {
            store2.close()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `bulk mark read keeps partial progress and mark unread deletes rows`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-history-bulk-test")
        val dbPath = tempDir.resolve("history.db").toString()
        val store = ReadingHistory(dbPath)
        try {
            store.upsertCheckpoint(
                HistoryCheckpoint(
                    sourceId = "mangadex",
                    mangaId = "m1",
                    chapterId = "ch_partial",
                    mangaTitle = "Title One",
                    chapterTitle = "Ch. 3",
                    pageIndex = 3,
                    pageCount = 10,
                    offsetFraction = 0.30f,
                    completed = false,
                    updatedAtMs = 5000L,
                ),
            )
            store.upsertCheckpoint(
                HistoryCheckpoint(
                    sourceId = "mangadex",
                    mangaId = "m1",
                    chapterId = "ch_progress",
                    mangaTitle = "Title One",
                    chapterTitle = "Ch. 4",
                    pageIndex = 2,
                    pageCount = 12,
                    offsetFraction = 0.10f,
                    completed = false,
                    updatedAtMs = 3000L,
                ),
            )

            val revisionBeforeRead = store.revision.value
            store.markChaptersRead(
                sourceId = "mangadex",
                mangaId = "m1",
                mangaTitle = "Title One",
                coverUrl = "https://cdn.example/cover.jpg",
                chapters = listOf(
                    Chapter(id = "ch_partial", title = "Ch. 3", number = 3.0, date = "2026-01-01", ago = "1y"),
                    Chapter(id = "ch_new", title = "Ch. 1", number = 1.0, date = "2026-01-02", ago = "1y"),
                ),
                chapterTotal = 24,
                chaptersSyncedAtMs = 1000L,
            )

            val afterRead = store.entriesForManga("mangadex", "m1")
            val partial = assertNotNull(afterRead["ch_partial"])
            assertTrue(partial.completed)
            assertEquals(3, partial.pageIndex)
            assertEquals(10, partial.pageCount)
            assertEquals(5000L, partial.updatedAtMs)
            assertEquals(3.0, partial.chapterNumber)
            assertEquals(24, partial.chapterTotal)
            val fresh = assertNotNull(afterRead["ch_new"])
            assertTrue(fresh.completed)
            assertEquals(0, fresh.pageIndex)
            assertEquals(1, fresh.pageCount)
            assertEquals(0L, fresh.updatedAtMs)
            assertEquals(revisionBeforeRead + 1L, store.revision.value)

            val revisionBeforeUnread = store.revision.value
            store.markChaptersUnread("mangadex", "m1", listOf("ch_partial", "ch_new", "ch_progress"))

            val afterUnread = store.entriesForManga("mangadex", "m1")
            assertNull(afterUnread["ch_partial"])
            assertNull(afterUnread["ch_new"])
            // Mark-unread drops the row entirely, so a partially-read chapter loses its progress.
            assertNull(afterUnread["ch_progress"])
            assertEquals(revisionBeforeUnread + 1L, store.revision.value)
        } finally {
            store.close()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `v4 database gains chapter metadata columns and batched updates respect sync timestamps`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-history-migrate-test")
        val dbPath = tempDir.resolve("history.db").toString()
        BundledSQLiteDriver().open(dbPath).use { conn ->
            conn.execSQL(
                """
                CREATE TABLE reading_history (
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
                """
                INSERT INTO reading_history
                    (source_id, manga_id, chapter_id, manga_title, chapter_title,
                     page_index, page_count, offset_fraction, completed, updated_at_ms, cover_url)
                VALUES ('mangadex', 'm1', 'ch_a', 'Title One', 'Ch. 5', 4, 20, 0.2, 0, 7000, '')
                """.trimIndent(),
            )
            conn.execSQL("PRAGMA user_version = 4")
        }

        val store = ReadingHistory(dbPath)
        try {
            val before = assertNotNull(store.entriesForManga("mangadex", "m1")["ch_a"])
            assertNull(before.chapterNumber)
            assertNull(before.chapterTotal)
            assertEquals(0L, before.chaptersSyncedAtMs)

            // Stale metadata must not clobber the newer row.
            store.updateMangaMetadataBatch(
                listOf(
                    MangaChapterMetaUpdate(
                        sourceId = "mangadex",
                        mangaId = "m1",
                        chapterId = "ch_a",
                        chapterTitle = "Ch. 5",
                        chapterNumber = 5.0,
                        chapterTotal = 40,
                        syncedAtMs = 1000L,
                    ),
                ),
                notify = false,
            )
            store.updateMangaMetadataBatch(
                listOf(
                    MangaChapterMetaUpdate(
                        sourceId = "mangadex",
                        mangaId = "m1",
                        chapterTotal = 99,
                        syncedAtMs = 500L,
                    ),
                ),
                notify = false,
            )
            val afterFirst = assertNotNull(store.entriesForManga("mangadex", "m1")["ch_a"])
            assertEquals(5.0, afterFirst.chapterNumber)
            assertEquals(40, afterFirst.chapterTotal)
            assertEquals(1000L, afterFirst.chaptersSyncedAtMs)

            // Newer metadata wins.
            store.updateMangaMetadataBatch(
                listOf(
                    MangaChapterMetaUpdate(
                        sourceId = "mangadex",
                        mangaId = "m1",
                        chapterTotal = 42,
                        syncedAtMs = 2000L,
                    ),
                ),
                notify = false,
            )
            val afterSecond = assertNotNull(store.entriesForManga("mangadex", "m1")["ch_a"])
            assertEquals(42, afterSecond.chapterTotal)
            assertEquals(5.0, afterSecond.chapterNumber)
        } finally {
            store.close()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `reading latest repairs downward timestamp regression on the continue list`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-history-demote")
        val dbPath = tempDir.resolve("history.db").toString()
        val store = ReadingHistory(dbPath)
        try {
            // A is the latest at t=1000; B lags at t=900 and does not displace it.
            store.upsertCheckpoint(historyCheckpoint("ch_a", 1000L))
            store.upsertCheckpoint(historyCheckpoint("ch_b", 900L))
            assertEquals("ch_a", store.listRecent().single().chapterId)

            // Regression: A moves DOWN past B. Without the demote trigger the materialised row
            // keeps the stale A/1000 pair, so the Continue list still shows A.
            store.upsertCheckpoint(historyCheckpoint("ch_a", 100L))
            val latest = store.listRecent().single()
            assertEquals("ch_b", latest.chapterId)
            assertEquals(900L, latest.updatedAtMs)
        } finally {
            store.close()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `equal timestamps tie break by chapter id ascending`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-history-tie")
        val dbPath = tempDir.resolve("history.db").toString()
        val store = ReadingHistory(dbPath)
        try {
            // Same timestamp: the lexicographically smaller chapter id wins.
            store.upsertCheckpoint(historyCheckpoint("ch_b", 1000L))
            store.upsertCheckpoint(historyCheckpoint("ch_a", 1000L))
            assertEquals("ch_a", store.listRecent().single().chapterId)

            // Re-saving the loser at the same timestamp does not displace the winner.
            store.upsertCheckpoint(historyCheckpoint("ch_b", 1000L))
            assertEquals("ch_a", store.listRecent().single().chapterId)

            // Demote the winner below the loser: the repair recompute must promote ch_b.
            store.upsertCheckpoint(historyCheckpoint("ch_a", 500L))
            val latest = store.listRecent().single()
            assertEquals("ch_b", latest.chapterId)
            assertEquals(1000L, latest.updatedAtMs)
        } finally {
            store.close()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `v6 database without demote trigger upgrades to 7 and repairs demotion`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-history-v6-upgrade")
        val dbPath = tempDir.resolve("history.db").toString()
        val driver = BundledSQLiteDriver()
        val store1 = ReadingHistory(dbPath)
        try {
            store1.upsertCheckpoint(historyCheckpoint("ch_a", 1000L))
            store1.upsertCheckpoint(historyCheckpoint("ch_b", 900L))
        } finally {
            store1.close()
        }

        // Rewind to the shipped v6 state: update-only trigger, no demote trigger.
        driver.open(dbPath).use { conn ->
            conn.execSQL("DROP TRIGGER IF EXISTS trg_reading_latest_demote")
            conn.execSQL("PRAGMA user_version = 6")
        }

        val store2 = ReadingHistory(dbPath)
        try {
            store2.upsertCheckpoint(historyCheckpoint("ch_a", 100L))
            assertEquals("ch_b", store2.listRecent().single().chapterId)
        } finally {
            store2.close()
        }

        val inspectConn = driver.open(dbPath)
        try {
            val userVersion = inspectConn.prepare("PRAGMA user_version").use { stmt ->
                if (stmt.step()) stmt.getInt(0) else -1
            }
            assertEquals(7, userVersion)
            val demoteTrigger = inspectConn.prepare(
                "SELECT 1 FROM sqlite_master WHERE type = 'trigger' AND name = 'trg_reading_latest_demote'",
            ).use { it.step() }
            assertTrue(demoteTrigger)
        } finally {
            inspectConn.close()
        }
        tempDir.toFile().deleteRecursively()
    }

    private fun historyCheckpoint(chapterId: String, updatedAtMs: Long) = HistoryCheckpoint(
        sourceId = "mangadex",
        mangaId = "m1",
        chapterId = chapterId,
        mangaTitle = "Title One",
        chapterTitle = "Ch. $chapterId",
        pageIndex = 0,
        pageCount = 10,
        offsetFraction = 0f,
        completed = false,
        updatedAtMs = updatedAtMs,
    )
}
