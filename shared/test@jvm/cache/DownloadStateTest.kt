package com.masfana.fanacumik.cache

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One download lifecycle: counters live with the state that owns them, so a progress row cannot be
 * completed and running at the same time.
 */
class DownloadStateTest {

    @Test
    fun `running reports its counters and no completion`() {
        val progress = ChapterDownloadProgress(
            chapterId = "ch",
            state = ChapterDownloadState.Running(downloadedPages = 3, totalPages = 10),
        )

        assertTrue(progress.isRunning)
        assertFalse(progress.isCompleted)
        assertEquals(3, progress.downloadedPages)
        assertEquals(10, progress.totalPages)
        assertNull(progress.error)
    }

    @Test
    fun `completed keeps the page counts for the saved badge`() {
        val progress = ChapterDownloadProgress(
            chapterId = "ch",
            state = ChapterDownloadState.Completed(downloadedPages = 10, totalPages = 10),
        )

        assertTrue(progress.isCompleted)
        assertFalse(progress.isRunning)
        assertEquals(10, progress.downloadedPages)
        assertEquals(10, progress.totalPages)
    }

    @Test
    fun `failed keeps the partial counters and the message`() {
        val progress = ChapterDownloadProgress(
            chapterId = "ch",
            state = ChapterDownloadState.Failed(
                message = "Download failed",
                downloadedPages = 4,
                totalPages = 10,
            ),
        )

        assertEquals("Download failed", progress.error)
        assertEquals(4, progress.downloadedPages)
        assertEquals(10, progress.totalPages)
        assertFalse(progress.isRunning)
        assertFalse(progress.isCompleted)
    }
}