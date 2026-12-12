package com.masfana.fanacumik.reader

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.masfana.fanacumik.testing.awaitCondition
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath

class ReaderImageProbeTest {
    @Test
    fun `metered window measures nine short panels in parallel and slides without full downloads`() = runBlocking<Unit> {
        val releaseHeaders = CompletableDeferred<Unit>()
        withReader(40, beforeResponse = { index, ranged ->
            if (ranged && index in 3..4) runBlocking { releaseHeaders.await() }
        }) {
            try {
                plan(1, 0..2, prefetch = false)
                awaitCondition("both header requests start before either finishes", timeoutMs = 5_000) {
                    3 in rangeHits && 4 in rangeHits
                }
            } finally {
                releaseHeaders.complete(Unit)
            }
            awaitIdle()
            assertEquals((0..2).toSet(), fullHits)
            assertEquals((3..11).toSet(), rangeHits)
            assertEquals(3f, controller.cachedAspectRatio(urls[11]))

            plan(2, 20..22, prefetch = false)
            awaitIdle()
            assertEquals((0..2).toSet() + (20..22), fullHits)
            assertEquals((3..11).toSet() + (23..31), rangeHits)
        }
    }

    @Test
    fun `prefetch keeps three screens of decoded short or tall panels ready`() = runBlocking<Unit> {
        for ((height, visibleCount, aheadCount) in listOf(Triple(40, 3, 9), Triple(120, 1, 3))) {
            withReader(height) {
                val readyThrough = visibleCount + aheadCount - 1
                var sequence = 0L
                val replans = launch {
                    controller.aspectRatioVersion.collect {
                        plan(++sequence, 0 until visibleCount, prefetch = true)
                    }
                }
                try {
                    awaitCondition("three screens of $height px images have decoded", timeoutMs = 5_000) {
                        readyIndices() == (0..readyThrough).toSet()
                    }
                } finally {
                    replans.cancelAndJoin()
                }
                awaitIdle()
                assertEquals((0..readyThrough).toSet(), fullHits)
                assertTrue(rangeHits.isEmpty())
            }
        }
    }

    @Test
    fun `moving the render window releases old decoded pages`() = runBlocking<Unit> {
        withReader(40) {
            var sequence = 0L
            var visible = 0..2
            val replans = launch {
                controller.aspectRatioVersion.collect { plan(++sequence, visible, prefetch = true) }
            }
            try {
                awaitCondition("first short-panel window decoded", timeoutMs = 5_000) {
                    readyIndices() == (0..11).toSet()
                }
                visible = 20..22
                plan(++sequence, visible, prefetch = true)
                awaitCondition("only the new window and its previous page are retained", timeoutMs = 5_000) {
                    readyIndices() == (19..31).toSet()
                }
            } finally {
                replans.cancelAndJoin()
            }
            awaitIdle()
            assertEquals((0..11).toSet() + (19..31), fullHits)
            assertTrue(rangeHits.isEmpty())
        }
    }

    @Test
    fun `the window behind budget keeps pages above the straddling one`() = runBlocking<Unit> {
        withReader(40) {
            var sequence = 0L
            val visible = 20..22
            val window = WebtoonImageWindow(21, 30, 90, behindPx = 90)
            val replans = launch {
                controller.aspectRatioVersion.collect { plan(++sequence, visible, prefetch = true, window = window) }
            }
            try {
                plan(++sequence, visible, prefetch = true, window = window)
                // 18 is only planned when behindPx widens the above side past the 19 straddler.
                awaitCondition("a page beyond the straddler is retained above", timeoutMs = 5_000) {
                    readyIndices().contains(18) && readyIndices().contains(19)
                }
            } finally {
                replans.cancelAndJoin()
            }
            awaitIdle()
            assertTrue(rangeHits.isEmpty())
        }
    }

    @Test
    fun `disk prefetch records later sizes without ranged reads`() = runBlocking<Unit> {
        withReader(120) {
            plan(1, 0..0, prefetch = true, cache = true)
            awaitCondition("the last page's disk header was read", timeoutMs = 5_000) {
                controller.cachedAspectRatio(urls.last()) == 1f
            }
            awaitIdle()
            assertTrue(rangeHits.isEmpty())
        }
    }

    @Test
    fun `paged mode does not probe beyond the viewport`() = runBlocking<Unit> {
        withReader(120) {
            plan(1, 0..0, prefetch = false, window = null)
            awaitIdle()
            assertEquals(setOf(0), readyIndices())
            assertEquals(setOf(0), fullHits)
            assertTrue(rangeHits.isEmpty())
        }
    }

    private class Fixture(
        val controller: ReaderImageController,
        val urls: List<String>,
        val rangeHits: Set<Int>,
        val fullHits: Set<Int>,
        val readerJob: Job,
    ) {
        suspend fun awaitIdle() = awaitCondition("image workers finished", timeoutMs = 5_000) {
            readerJob.children.none()
        }

        fun readyIndices(): Set<Int> {
            val states = controller.pageStates.value
            return urls.indices.filterTo(mutableSetOf()) {
                states[ReaderImageKey(urls[it], TARGET_SIZE.width, TARGET_SIZE.height)] is PageImageState.Ready
            }
        }

        suspend fun plan(
            sequence: Long,
            visible: IntRange,
            prefetch: Boolean,
            cache: Boolean = false,
            window: WebtoonImageWindow? = WebtoonImageWindow(visible.last + 1, 30, 90),
        ) = controller.updatePlan(
            chapterId = "chapter",
            sequence = sequence,
            pages = urls,
            visibleIndices = visible.toList(),
            viewportCenterIndex = (visible.first + visible.last) / 2f,
            targetSize = TARGET_SIZE,
            prefetchEnabled = prefetch,
            nextChapterId = null,
            nextChapterPages = null,
            cacheEnabled = cache,
            webtoonWindow = window,
        )
    }

    private suspend fun withReader(
        height: Int,
        beforeResponse: (Int, Boolean) -> Unit = { _, _ -> },
        test: suspend Fixture.() -> Unit,
    ) {
        val png = ByteArrayOutputStream().also {
            ImageIO.write(BufferedImage(120, height, BufferedImage.TYPE_INT_RGB), "png", it)
        }.toByteArray()
        val rangeHits = ConcurrentHashMap.newKeySet<Int>()
        val fullHits = ConcurrentHashMap.newKeySet<Int>()
        val executor = Executors.newFixedThreadPool(6)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = executor
        server.createContext("/pages/") { exchange ->
            try {
                val index = exchange.requestURI.path.substringAfterLast('/').toInt()
                val range = exchange.requestHeaders.getFirst("Range")
                (if (range == null) fullHits else rangeHits).add(index)
                beforeResponse(index, range != null)
                exchange.responseHeaders.add("Content-Type", "image/png")
                exchange.responseHeaders.add("Cache-Control", "max-age=3600")
                val end = range?.substringAfter("bytes=0-")?.toInt()?.coerceAtMost(png.lastIndex) ?: png.lastIndex
                if (range != null) exchange.responseHeaders.add("Content-Range", "bytes 0-$end/${png.size}")
                exchange.sendResponseHeaders(if (range == null) 200 else 206, (end + 1).toLong())
                exchange.responseBody.use { it.write(png, 0, end + 1) }
            } finally {
                exchange.close()
            }
        }
        server.start()

        val client = HttpClient(OkHttp)
        val readerJob = SupervisorJob()
        val directory = Files.createTempDirectory("fana-reader-window")
        val diskCache = DiskCache.Builder().directory(directory.toString().toPath()).maxSizeBytes(8_388_608).build()
        val imageLoader = ImageLoader.Builder(PlatformContext.INSTANCE)
            .diskCache { diskCache }
            .components { add(KtorNetworkFetcherFactory(httpClient = { client })) }
            .build()
        try {
            val controller = ReaderImageController(
                imageLoader = imageLoader,
                platformContext = PlatformContext.INSTANCE,
                scope = CoroutineScope(readerJob + Dispatchers.Default),
                allowInsecureHttp = true,
                httpClient = client,
            )
            val urls = List(36) { "http://127.0.0.1:${server.address.port}/pages/$it" }
            Fixture(controller, urls, rangeHits, fullHits, readerJob).test()
        } finally {
            readerJob.cancelAndJoin()
            server.stop(0)
            executor.shutdownNow()
            imageLoader.shutdown()
            diskCache.shutdown()
            client.close()
            directory.toFile().deleteRecursively()
        }
    }

    private companion object {
        val TARGET_SIZE = computeBucketedImageSize(30, 30, ReaderMode.WEBTOON)
    }
}
