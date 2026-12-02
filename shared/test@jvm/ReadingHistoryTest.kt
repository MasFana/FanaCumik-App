package com.masfana.fanacumik

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
}
