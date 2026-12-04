package com.masfana.fanacumik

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
}
