package com.masfana.fanacumik.vm

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CheckpointTrackerTest {
    private fun checkpoint(
        pageIndex: Int = 0,
        scrollPx: Float = 0f,
        offsetFraction: Float = 0f,
    ) = PendingCheckpoint(
        sourceId = "src",
        mangaId = "manga",
        chapterId = "ch1",
        mangaTitle = "Title",
        coverUrl = "",
        chapterTitle = "Ch. 1",
        chapterNumber = 1.0,
        chapterTotal = 10,
        chaptersSyncedAtMs = 100L,
        pageIndex = pageIndex,
        pageCount = 20,
        offsetFraction = offsetFraction,
        completed = false,
        scrollPx = scrollPx,
        clearGeneration = 0L,
    )

    @Test
    fun `the first position of a visit always writes`() {
        val tracker = CheckpointTracker()

        assertTrue(tracker.record(checkpoint(), nowMs = 1_000L, scrollThresholdPx = 24f))
    }

    @Test
    fun `a move inside the two second window waits even on a new page`() {
        val tracker = CheckpointTracker()
        tracker.record(checkpoint(), nowMs = 1_000L, scrollThresholdPx = 24f)
        tracker.markPersisted(checkpoint(), nowMs = 1_000L)

        assertFalse(tracker.record(checkpoint(pageIndex = 3), nowMs = 1_500L, scrollThresholdPx = 24f))
    }

    @Test
    fun `after two seconds a new page writes but a small scroll does not`() {
        val tracker = CheckpointTracker()
        tracker.record(checkpoint(), nowMs = 1_000L, scrollThresholdPx = 24f)
        tracker.markPersisted(checkpoint(), nowMs = 1_000L)

        assertFalse(tracker.record(checkpoint(scrollPx = 10f), nowMs = 3_500L, scrollThresholdPx = 24f))
        assertTrue(tracker.record(checkpoint(scrollPx = 30f), nowMs = 3_500L, scrollThresholdPx = 24f))
        assertTrue(tracker.record(checkpoint(pageIndex = 2), nowMs = 3_500L, scrollThresholdPx = 24f))
    }

    @Test
    fun `an unchanged position is a duplicate once it reached the store`() {
        val tracker = CheckpointTracker()
        val position = checkpoint()
        tracker.record(position, nowMs = 1_000L, scrollThresholdPx = 24f)
        assertFalse(tracker.isDuplicate(position))

        tracker.markPersisted(position, nowMs = 1_000L)

        assertTrue(tracker.isDuplicate(position))
        assertFalse(tracker.isDuplicate(checkpoint(offsetFraction = 0.5f)))
    }

    @Test
    fun `clearing with a position reset makes the next record a first visit again`() {
        val tracker = CheckpointTracker()
        tracker.record(checkpoint(), nowMs = 1_000L, scrollThresholdPx = 24f)
        tracker.markPersisted(checkpoint(), nowMs = 1_000L)
        tracker.clear(resetPosition = true)

        assertTrue(tracker.record(checkpoint(), nowMs = 1_100L, scrollThresholdPx = 24f))
    }
}