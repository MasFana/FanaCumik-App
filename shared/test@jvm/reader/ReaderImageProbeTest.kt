package com.masfana.fanacumik.reader

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.masfana.fanacumik.testing.awaitCondition
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath

/**
 * A source that slices a chapter into one image per panel serves slivers a few pixels tall next to
 * full pages. Their placeholder can only reserve the right height if the size is known before the
 * page decodes, which is what the ranged header read ahead of the viewport is for.
 */
class ReaderImageProbeTest {
    private fun makePngBytes(width: Int, height: Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val out = ByteArrayOutputStream()
        ImageIO.write(img, "png", out)
        return out.toByteArray()
    }

    private fun servePng(exchange: HttpExchange, bytes: ByteArray, rangeHits: AtomicInteger, fullHits: AtomicInteger) {
        val range = exchange.requestHeaders.getFirst("Range")
        if (range != null) {
            rangeHits.incrementAndGet()
            val end = range.removePrefix("bytes=0-").toIntOrNull()?.coerceAtMost(bytes.size - 1) ?: (bytes.size - 1)
            exchange.responseHeaders.add("Content-Range", "bytes 0-$end/${bytes.size}")
            exchange.sendResponseHeaders(206, (end + 1).toLong())
            exchange.responseBody.use { it.write(bytes, 0, end + 1) }
        } else {
            fullHits.incrementAndGet()
            exchange.responseHeaders.add("Content-Type", "image/png")
            exchange.responseHeaders.add("Cache-Control", "max-age=3600")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        exchange.close()
    }

    @Test
    fun `a page ahead of the viewport learns its size from a ranged read, without being downloaded`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-img-probe")
        val rangeHits = ConcurrentHashMap<String, AtomicInteger>()
        val fullHits = ConcurrentHashMap<String, AtomicInteger>()
        val pageBytes = makePngBytes(800, 1200)
        val sliverBytes = makePngBytes(800, 160)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        for (index in 0 until 60) {
            val bytes = if (index == 6) sliverBytes else pageBytes
            server.createContext("/p$index.png") { ex ->
                servePng(
                    exchange = ex,
                    bytes = bytes,
                    rangeHits = rangeHits.computeIfAbsent("/p$index.png") { AtomicInteger(0) },
                    fullHits = fullHits.computeIfAbsent("/p$index.png") { AtomicInteger(0) },
                )
            }
        }
        server.start()

        val client = HttpClient(OkHttp)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val diskCache = DiskCache.Builder()
            .directory(tempDir.toString().toPath())
            .maxSizeBytes(8L * 1024L * 1024L)
            .build()
        val imageLoader = ImageLoader.Builder(PlatformContext.INSTANCE)
            .memoryCache { MemoryCache.Builder().maxSizeBytes(16L * 1024L * 1024L).build() }
            .diskCache { diskCache }
            .components { add(KtorNetworkFetcherFactory(httpClient = { client })) }
            .build()

        try {
            val controller = ReaderImageController(
                imageLoader = imageLoader,
                platformContext = PlatformContext.INSTANCE,
                scope = scope,
                allowInsecureHttp = true,
                httpClient = client,
            )
            val urls = (0 until 60).map { "http://127.0.0.1:${server.address.port}/p$it.png" }
            val targetSize = computeBucketedImageSize(800, 1600, ReaderMode.WEBTOON)
            controller.setHdTilesEnabled(true)

            // Prefetch off is the metered-network case: nothing ahead of the viewport is downloaded,
            // so without the probe every placeholder in front of the reader is a default-shaped guess.
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 1,
                pages = urls.take(12),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = targetSize,
                prefetchEnabled = false,
                nextChapterId = null,
                nextChapterPages = null,
            )

            awaitCondition("the sliver's size is probed from its header") {
                controller.cachedAspectRatio(urls[6]) == 800f / 160f
            }
            // The worker reads the window in batches, so a neighbour of a page it has already
            // recorded is not necessarily done: wait for the end of the window it walks.
            awaitCondition("the window ahead of the viewport is probed") {
                controller.cachedAspectRatio(urls[11]) == 800f / 1200f
            }
            // The very first page past the viewport matters most: with prefetch off nothing downloads
            // ahead of it, so an unsized placeholder there is the one the reader scrolls into next.
            assertEquals(800f / 1200f, controller.cachedAspectRatio(urls[1]))
            assertEquals(0, fullHits["/p1.png"]?.get() ?: 0)
            assertEquals(0, fullHits["/p6.png"]?.get() ?: 0)
            assertEquals(800f / 160f, controller.cachedAspectRatio(urls[6]))
            assertEquals(800f / 1200f, controller.cachedAspectRatio(urls[7]))
            assertEquals(0, fullHits["/p7.png"]?.get() ?: 0)
            assertEquals(0, fullHits["/p11.png"]?.get() ?: 0)

            // With prefetch on, the download queue itself records each size as the page lands, so the
            // probe must stay out of its way: the pages it would walk are fetched, never ranged.
            val rangeHitsBeforePrefetch = rangeHits.values.sumOf { it.get() }
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 2,
                pages = urls,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = targetSize,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterPages = null,
            )
            awaitCondition("the queue fetches past the viewport") {
                (fullHits["/p20.png"]?.get() ?: 0) > 0
            }
            assertEquals(0, rangeHits.values.sumOf { it.get() } - rangeHitsBeforePrefetch)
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
    fun `paged reading does not probe, its placeholder is the viewport`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-img-probe-paged")
        val rangeHits = ConcurrentHashMap<String, AtomicInteger>()
        val fullHits = ConcurrentHashMap<String, AtomicInteger>()
        val pageBytes = makePngBytes(800, 1200)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        for (index in 0 until 12) {
            server.createContext("/q$index.png") { ex ->
                servePng(
                    exchange = ex,
                    bytes = pageBytes,
                    rangeHits = rangeHits.computeIfAbsent("/q$index.png") { AtomicInteger(0) },
                    fullHits = fullHits.computeIfAbsent("/q$index.png") { AtomicInteger(0) },
                )
            }
        }
        server.start()

        val client = HttpClient(OkHttp)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val diskCache = DiskCache.Builder()
            .directory(tempDir.toString().toPath())
            .maxSizeBytes(8L * 1024L * 1024L)
            .build()
        val imageLoader = ImageLoader.Builder(PlatformContext.INSTANCE)
            .memoryCache { MemoryCache.Builder().maxSizeBytes(16L * 1024L * 1024L).build() }
            .diskCache { diskCache }
            .components { add(KtorNetworkFetcherFactory(httpClient = { client })) }
            .build()

        try {
            val controller = ReaderImageController(
                imageLoader = imageLoader,
                platformContext = PlatformContext.INSTANCE,
                scope = scope,
                allowInsecureHttp = true,
                httpClient = client,
            )
            val urls = (0 until 12).map { "http://127.0.0.1:${server.address.port}/q$it.png" }
            controller.updatePlan(
                chapterId = "ch-paged",
                sequence = 1,
                pages = urls,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = computeBucketedImageSize(800, 1200, ReaderMode.PAGED_RTL),
                prefetchEnabled = false,
                nextChapterId = null,
                nextChapterPages = null,
            )

            awaitCondition("the visible page is ready") {
                controller.pageStates.value.values.any { it is PageImageState.Ready }
            }
            delay(300)
            assertEquals(0, rangeHits.values.sumOf { it.get() })
            assertNull(controller.cachedAspectRatio(urls[6]))
        } finally {
            server.stop(0)
            scope.cancel()
            imageLoader.shutdown()
            diskCache.shutdown()
            client.close()
            tempDir.toFile().deleteRecursively()
        }
    }
}
