package com.masfana.fanacumik

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReaderBehaviorTest {

    @Test
    fun `chrome visibility tracker enforces 48dp hide and 32dp reveal thresholds and resets on reversal`() {
        val tracker = ChromeVisibilityTracker()

        // Small forward scroll (<48) keeps visible
        assertTrue(tracker.onWebtoonScrollDelta(deltaPx = 30f, density = 1f, autoHideEnabled = true, suspended = false, currentlyVisible = true))
        // Direction reversal clears accumulated forward delta
        assertTrue(tracker.onWebtoonScrollDelta(deltaPx = -10f, density = 1f, autoHideEnabled = true, suspended = false, currentlyVisible = true))
        // Another 30px forward still < 48px because reversed
        assertTrue(tracker.onWebtoonScrollDelta(deltaPx = 30f, density = 1f, autoHideEnabled = true, suspended = false, currentlyVisible = true))
        // Crossing 48px hides
        assertFalse(tracker.onWebtoonScrollDelta(deltaPx = 20f, density = 1f, autoHideEnabled = true, suspended = false, currentlyVisible = true))

        // While suspended, scroll never hides
        assertTrue(tracker.onWebtoonScrollDelta(deltaPx = 100f, density = 1f, autoHideEnabled = true, suspended = true, currentlyVisible = true))

        // Reveal requires 32px backward
        assertFalse(tracker.onWebtoonScrollDelta(deltaPx = -20f, density = 1f, autoHideEnabled = true, suspended = false, currentlyVisible = false))
        assertTrue(tracker.onWebtoonScrollDelta(deltaPx = -15f, density = 1f, autoHideEnabled = true, suspended = false, currentlyVisible = false))
    }

    @Test
    fun `webtoon auto scroll clamps background frame gaps and holds when next slot loading`() {
        val stepper = WebtoonAutoScrollStepper()

        // Zero delta returns 0px
        assertEquals(0, stepper.stepFrame(0L, viewportHeightPx = 1200, secondsPerScreen = 12, nextSlotLoading = false))

        // Large 5-second background gap clamped to 50ms -> 1200 / 12 * 0.05 = 5px
        val clampedStep = stepper.stepFrame(5_000_000_000L, viewportHeightPx = 1200, secondsPerScreen = 12, nextSlotLoading = false)
        assertEquals(5, clampedStep)

        // When next slot is loading, holds motion without consuming delta
        assertEquals(0, stepper.stepFrame(50_000_000L, viewportHeightPx = 1200, secondsPerScreen = 12, nextSlotLoading = true))

        // Reset clears residual fractional px cleanly
        stepper.reset()
        assertEquals(5, stepper.stepFrame(50_000_000L, viewportHeightPx = 1200, secondsPerScreen = 12, nextSlotLoading = false))
    }

    @Test
    fun `chapter deduplication and details primary action handle same-number editions and completion`() {
        val ch3 = Chapter("id_3", "Newest", 3.0, "2026-01-03", "1d")
        val ch2b = Chapter("id_2b", "Ed B", 2.0, "2026-01-02", "2d")
        val ch2a = Chapter("id_2a", "Ed A", 2.0, "2026-01-02", "2d")
        val ch2Dup = Chapter("id_2a", "Ed A dup", 2.0, "2026-01-02", "2d")
        val ch1 = Chapter("id_1", "First", 1.0, "2026-01-01", "3d")

        val deduped = deduplicateChapters(listOf(ch3, ch2b, ch2a, ch2Dup, ch1))
        assertEquals(listOf("id_3", "id_2b", "id_2a", "id_1"), deduped.map { it.id })

        // No history -> Read first chapter
        val (freshAction, freshNotice) = resolveDetailsPrimaryAction(deduped, emptyMap(), null)
        assertNull(freshNotice)
        assertEquals("Read first chapter", freshAction?.label)
        assertEquals("id_1", freshAction?.chapter?.id)
        assertFalse(freshAction?.isReread ?: true)
        // Incomplete saved chapter -> Resume includes chapter badge
        val cp2aIncomplete = HistoryCheckpoint("src", "m", "id_2a", "M", "Ed A", 2, 5, 0.4f, completed = false, updatedAtMs = 9L)
        val (resumeAction, _) = resolveDetailsPrimaryAction(deduped, mapOf("id_2a" to cp2aIncomplete), cp2aIncomplete)
        assertEquals("Resume Ch. 2", resumeAction?.label)
        assertEquals("id_2a", resumeAction?.chapter?.id)

        // Completed ch2a -> neighbor ch2b shares number 2.0, so no auto-advance to ch2b
        val cp2a = HistoryCheckpoint("src", "m", "id_2a", "M", "Ed A", 4, 5, 0f, completed = true, updatedAtMs = 10L)
        val (sameNumAction, _) = resolveDetailsPrimaryAction(deduped, mapOf("id_2a" to cp2a), cp2a)
        assertEquals("id_2a", sameNumAction?.chapter?.id)
        assertTrue(sameNumAction?.isReread ?: false)

        // Completed ch2b -> strictly newer incomplete neighbor is ch3
        val cp2b = HistoryCheckpoint("src", "m", "id_2b", "M", "Ed B", 4, 5, 0f, completed = true, updatedAtMs = 15L)
        val (nextAction, _) = resolveDetailsPrimaryAction(deduped, mapOf("id_2b" to cp2b), cp2b)
        assertEquals("id_3", nextAction?.chapter?.id)
        assertFalse(nextAction?.isReread ?: true)

        // Completed ch3 (newest) -> Reread Ch. 3
        val cp3 = HistoryCheckpoint("src", "m", "id_3", "M", "Newest", 4, 5, 0f, completed = true, updatedAtMs = 20L)
        val (rereadAction, _) = resolveDetailsPrimaryAction(deduped, mapOf("id_3" to cp3), cp3)
        assertEquals("id_3", rereadAction?.chapter?.id)
        assertTrue(rereadAction?.isReread ?: false)

        // Missing saved chapter -> notice + fallback
        val cpMissing = HistoryCheckpoint("src", "m", "gone", "M", "Gone", 1, 5, 0f, completed = false, updatedAtMs = 30L)
        val (fallbackAction, missingNotice) = resolveDetailsPrimaryAction(deduped, mapOf("gone" to cpMissing), cpMissing)
        assertNotNull(missingNotice)
        assertEquals("id_1", fallbackAction?.chapter?.id)
    }

    @Test
    fun `prefetch disabled blocks speculative image loads while keeping visible loads`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-prefetch-gate")
        val p1Hits = AtomicInteger(0)
        val p2Hits = AtomicInteger(0)
        val nextHits = AtomicInteger(0)

        val img = BufferedImage(400, 600, BufferedImage.TYPE_INT_RGB)
        val bytes = ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/p1.png") { ex ->
            p1Hits.incrementAndGet()
            ex.responseHeaders.add("Content-Type", "image/png")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
            ex.close()
        }
        server.createContext("/p2.png") { ex ->
            p2Hits.incrementAndGet()
            ex.responseHeaders.add("Content-Type", "image/png")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
            ex.close()
        }
        server.createContext("/next.png") { ex ->
            nextHits.incrementAndGet()
            ex.responseHeaders.add("Content-Type", "image/png")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
            ex.close()
        }
        server.start()

        val client = HttpClient(OkHttp)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val diskCache = DiskCache.Builder()
            .directory(tempDir.toString().toPath())
            .maxSizeBytes(4L * 1024L * 1024L)
            .build()
        val imageLoader = ImageLoader.Builder(PlatformContext.INSTANCE)
            .memoryCache { MemoryCache.Builder().maxSizeBytes(8L * 1024L * 1024L).build() }
            .diskCache { diskCache }
            .components { add(KtorNetworkFetcherFactory(httpClient = { client })) }
            .build()

        try {
            val port = server.address.port
            val p1 = "http://127.0.0.1:$port/p1.png"
            val p2 = "http://127.0.0.1:$port/p2.png"
            val next = "http://127.0.0.1:$port/next.png"
            val targetSize = computeBucketedImageSize(600, 900, ReaderMode.PAGED_RTL)

            val controller = ReaderImageController(
                imageLoader = imageLoader,
                platformContext = PlatformContext.INSTANCE,
                scope = scope,
                allowInsecureHttp = true,
            )

            controller.updatePlan(
                chapterId = "ch1",
                pages = listOf(p1, p2),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = targetSize,
                prefetchEnabled = false,
                nextChapterId = "ch2",
                nextChapterFirstPageUrl = next,
            )

            repeat(40) {
                if (controller.pageStates.value[ReaderImageKey(p1, targetSize.width, targetSize.height)] is PageImageState.Ready) {
                    return@repeat
                }
                delay(20)
            }
            delay(80)

            assertIs<PageImageState.Ready>(controller.pageStates.value[ReaderImageKey(p1, targetSize.width, targetSize.height)])
            assertEquals(1, p1Hits.get())
            assertEquals(0, p2Hits.get())
            assertEquals(0, nextHits.get())

            // When prefetch enabled, speculative p2 & next page 1 load
            controller.updatePlan(
                chapterId = "ch1",
                pages = listOf(p1, p2),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = targetSize,
                prefetchEnabled = true,
                nextChapterId = "ch2",
                nextChapterFirstPageUrl = next,
            )
            repeat(50) {
                if (p2Hits.get() >= 1 && nextHits.get() >= 1) return@repeat
                delay(20)
            }
            assertTrue(p2Hits.get() >= 1)
            assertTrue(nextHits.get() >= 1)
        } finally {
            server.stop(0)
            scope.cancel()
            imageLoader.shutdown()
            diskCache.shutdown()
            client.close()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `webtoon flat items insert chapter dividers and resolve cross-chapter scroll targets`() {
        val ch1 = Chapter("c1", "First", 1.0, "2026-01-01", "2d")
        val ch2 = Chapter("c2", "Second", 2.0, "2026-01-02", "1d")
        val seg1 = ReaderChapterSegment(chapterIndex = 1, chapter = ch1, pages = listOf("https://cdn/1.jpg", "https://cdn/2.jpg"))
        val seg2Loading = ReaderChapterSegment(chapterIndex = 0, chapter = ch2, isLoading = true)

        val loadingList = buildWebtoonFlatItems(listOf(seg1, seg2Loading), hasMoreChaptersAfterLast = false)
        assertEquals(4, loadingList.size)
        assertIs<WebtoonFlatItem.Page>(loadingList[0])
        assertIs<WebtoonFlatItem.Page>(loadingList[1])
        val divider = assertIs<WebtoonFlatItem.Divider>(loadingList[2])
        assertEquals("c1", divider.prevChapter.id)
        assertTrue(divider.nextSegment.isLoading)
        assertIs<WebtoonFlatItem.EndFooter>(loadingList[3])

        val seg2Loaded = seg2Loading.copy(pages = listOf("https://cdn/3.jpg", "https://cdn/4.jpg"), isLoading = false)
        val loadedMore = buildWebtoonFlatItems(listOf(seg1, seg2Loaded), hasMoreChaptersAfterLast = true)
        assertEquals(5, loadedMore.size)
        assertEquals(3, resolveWebtoonScrollTarget(loadedMore, chapterIndex = 0, pageIndex = 0))
        assertEquals(4, resolveWebtoonScrollTarget(loadedMore, chapterIndex = 0, pageIndex = 1))
        assertEquals(3, resolveWebtoonScrollTarget(loadedMore, chapterIndex = 0, pageIndex = 99))
        assertEquals(-1, resolveWebtoonScrollTarget(loadedMore, chapterIndex = 99, pageIndex = 0))
    }
}
