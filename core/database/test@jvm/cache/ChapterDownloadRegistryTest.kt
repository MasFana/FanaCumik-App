package com.masfana.fanacumik.cache

import com.masfana.fanacumik.data.MangaKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChapterDownloadRegistryTest {
    private val mangaKey = MangaKey("src", "manga")

    @Test
    fun `a completed chapter leaves the progress map`() = runBlocking<Unit> {
        val registry = ChapterDownloadRegistry()
        val key = ChapterDownloadKey(mangaKey, "ch1")
        registry.publish(mangaKey, ChapterDownloadProgress("ch1", ChapterDownloadState.Running(1, 5)))
        assertTrue(key in registry.progress.value)

        registry.publish(mangaKey, ChapterDownloadProgress("ch1", ChapterDownloadState.Completed(5, 5)))

        assertFalse(key in registry.progress.value)
        assertTrue(registry.completedFor(mangaKey)?.get("ch1")?.isCompleted == true)
    }

    @Test
    fun `only the job that still holds a slot is removed from it`() = runBlocking<Unit> {
        val registry = ChapterDownloadRegistry()
        val key = ChapterDownloadKey(mangaKey, "ch1")
        val first = Job()
        val second = Job()

        registry.withJobs { it.put(key, second) }
        registry.withJobs { it.removeIfCurrent(key, first) }
        assertTrue(registry.withJobs { it.isLive(key) })

        registry.withJobs { it.removeIfCurrent(key, second) }
        assertFalse(registry.withJobs { it.isLive(key) })
        assertEquals(0, registry.withJobs { it.liveKeys().size })
        assertNull(registry.withJobs { it.remove(key) })
    }

    @Test
    fun `a bulk seed never resurrects a completed chapter`() = runBlocking<Unit> {
        val registry = ChapterDownloadRegistry()
        val key = ChapterDownloadKey(mangaKey, "ch1")
        registry.publish(mangaKey, ChapterDownloadProgress("ch1", ChapterDownloadState.Completed(5, 5)))

        registry.publishAll(mapOf(key to ChapterDownloadProgress("ch1", ChapterDownloadState.Running(0, 0))))

        assertFalse(key in registry.progress.value)
        assertTrue(registry.completedFor(mangaKey)?.get("ch1")?.isCompleted == true)
    }

    @Test
    fun `a bulk seed keeps a newer running row`() = runBlocking<Unit> {
        val registry = ChapterDownloadRegistry()
        val key = ChapterDownloadKey(mangaKey, "ch1")
        registry.publish(mangaKey, ChapterDownloadProgress("ch1", ChapterDownloadState.Running(3, 10)))

        registry.publishAll(mapOf(key to ChapterDownloadProgress("ch1", ChapterDownloadState.Running(0, 0))))

        assertEquals(3, registry.progress.value[key]?.downloadedPages)
        assertEquals(10, registry.progress.value[key]?.totalPages)
    }
}