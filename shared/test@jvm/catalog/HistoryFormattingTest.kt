package com.masfana.fanacumik.catalog

import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.HistoryCheckpoint
import kotlin.test.Test
import kotlin.test.assertEquals

class HistoryFormattingTest {
    private val dayMs = 86_400_000L
    private val nowMs = 100L * dayMs + 12L * 3_600_000L

    @Test
    fun `historyBucket classifies day boundaries`() {
        assertEquals("Today", historyBucket(nowMs - 3_600_000L, nowMs))
        assertEquals("Yesterday", historyBucket(nowMs - dayMs, nowMs))
        assertEquals("Previous 7 days", historyBucket(nowMs - 3L * dayMs, nowMs))
        assertEquals("Older", historyBucket(nowMs - 30L * dayMs, nowMs))
    }

    @Test
    fun `formatRelativeTime formats seconds and hours`() {
        assertEquals("just now", formatRelativeTime(nowMs - 30_000L, nowMs))
        assertEquals("3h ago", formatRelativeTime(nowMs - 3L * 3_600_000L, nowMs))
    }

    @Test
    fun `history chapter progress shows position over total and drops redundant titles`() {
        fun entry(number: Double?, total: Int?, title: String) = HistoryCheckpoint(
            sourceId = "src",
            mangaId = "m",
            chapterId = "c",
            mangaTitle = "M",
            chapterTitle = title,
            pageIndex = 0,
            pageCount = 1,
            offsetFraction = 0f,
            completed = false,
            updatedAtMs = 0L,
            chapterNumber = number,
            chapterTotal = total,
        )

        assertEquals("Ch. 12/40", formatHistoryChapterProgress(entry(12.0, 40, "Ch. 12")))
        assertEquals("Ch. 12/40", formatHistoryChapterProgress(entry(12.0, 40, "Chapter 12")))
        assertEquals("Ch. 12/40 · The Storm", formatHistoryChapterProgress(entry(12.0, 40, "The Storm")))
        assertEquals("Ch. 12", formatHistoryChapterProgress(entry(12.0, null, "")))
        assertEquals("Ch. 590", formatHistoryChapterProgress(entry(590.0, 46, "Chapter 590")))
        assertEquals("Ch. 12.5/13", formatHistoryChapterProgress(entry(12.5, 13, "Chapter 12.5")))
        assertEquals("Ch. 12.5", formatHistoryChapterProgress(entry(12.5, 12, "Chapter 12.5")))
        assertEquals("Special", formatHistoryChapterProgress(entry(null, 40, "Special")))
    }
}
