package com.masfana.fanacumik

import coil3.EventListener
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.decode.Decoder
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.ImageRequest
import coil3.request.Options
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CompletableDeferred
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
import kotlin.test.assertTrue

class ReaderImageReuseTest {

    private fun makePngBytes(width: Int, height: Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val out = ByteArrayOutputStream()
        ImageIO.write(img, "png", out)
        return out.toByteArray()
    }

    @Test
    fun `hero key reuse produces zero duplicate decodes and promotes in-flight preload`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-img-reuse")
        val decodeStartsByUrl = java.util.concurrent.ConcurrentHashMap<String, AtomicInteger>()
        val httpHits = AtomicInteger(0)
        val gate = CompletableDeferred<Unit>()
        val pngBytes = makePngBytes(720, 1200)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/page1.png") { ex ->
            httpHits.incrementAndGet()
            runBlocking { gate.await() }
            ex.responseHeaders.add("Content-Type", "image/png")
            ex.responseHeaders.add("Cache-Control", "max-age=3600")
            ex.sendResponseHeaders(200, pngBytes.size.toLong())
            ex.responseBody.use { it.write(pngBytes) }
            ex.close()
        }
        server.createContext("/page2.png") { ex ->
            ex.responseHeaders.add("Content-Type", "image/png")
            ex.sendResponseHeaders(200, pngBytes.size.toLong())
            ex.responseBody.use { it.write(pngBytes) }
            ex.close()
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
            .eventListener(object : EventListener() {
                override fun decodeStart(request: ImageRequest, decoder: Decoder, options: Options) {
                    decodeStartsByUrl.computeIfAbsent(request.data.toString()) { AtomicInteger(0) }.incrementAndGet()
                }
            })
            .components { add(KtorNetworkFetcherFactory(httpClient = { client })) }
            .build()

        try {
            val controller = ReaderImageController(
                imageLoader = imageLoader,
                platformContext = PlatformContext.INSTANCE,
                scope = scope,
                allowInsecureHttp = true,
            )

            val url1 = "http://127.0.0.1:${server.address.port}/page1.png"
            val url2 = "http://127.0.0.1:${server.address.port}/page2.png"
            val targetSize = computeBucketedImageSize(800, 1200, ReaderMode.PAGED_RTL)

            // Start speculative preload of ch2 page 1 while ch1 is visible near end
            controller.updatePlan(
                chapterId = "ch1",
                pages = listOf(url2),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = targetSize,
                prefetchEnabled = true,
                nextChapterId = "ch2",
                nextChapterFirstPageUrl = url1,
            )
            delay(60)
            // Promote ch2 page 1 to visible foreground before gate completes
            controller.updatePlan(
                chapterId = "ch2",
                pages = listOf(url1),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = targetSize,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterFirstPageUrl = null,
            )
            gate.complete(Unit)
            repeat(50) {
                if (controller.pageStates.value[ReaderImageKey(url1, targetSize.width, targetSize.height)] is PageImageState.Ready) {
                    return@repeat
                }
                delay(20)
            }
            val key = ReaderImageKey(url1, targetSize.width, targetSize.height)
            assertIs<PageImageState.Ready>(controller.pageStates.value[key])
            assertEquals(1, httpHits.get())
            assertEquals(1, decodeStartsByUrl[url1]?.get())

            // Re-running visibility update (simulating Hero transition/recomposition) decodes 0 more times
            controller.updatePlan(
                chapterId = "ch2",
                pages = listOf(url1),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = targetSize,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterFirstPageUrl = null,
            )
            delay(50)
            assertEquals(1, decodeStartsByUrl[url1]?.get())

            // Cache clear keeps displayed Ready entries
            controller.cancelInFlightKeepDisplayedReady()
            assertIs<PageImageState.Ready>(controller.pageStates.value[key])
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
    fun `403 or 404 retry triggers at most one manifest refresh and tall webtoon image stays capped`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-img-403")
        val refreshCount = AtomicInteger(0)
        val tallPng = makePngBytes(720, 6000)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/expired.png") { ex ->
            ex.sendResponseHeaders(403, -1)
            ex.close()
        }
        server.createContext("/fresh.png") { ex ->
            ex.responseHeaders.add("Content-Type", "image/png")
            ex.sendResponseHeaders(200, tallPng.size.toLong())
            ex.responseBody.use { it.write(tallPng) }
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
            .memoryCache { MemoryCache.Builder().maxSizeBytes(16L * 1024L * 1024L).build() }
            .diskCache { diskCache }
            .components { add(KtorNetworkFetcherFactory(httpClient = { client })) }
            .build()

        try {
            val port = server.address.port
            val expiredUrl = "http://127.0.0.1:$port/expired.png"
            val freshUrl = "http://127.0.0.1:$port/fresh.png"
            var pages = listOf(expiredUrl)
            val webtoonSize = computeBucketedImageSize(720, 1280, ReaderMode.WEBTOON)
            assertEquals(768, webtoonSize.width)
            assertEquals(4096, webtoonSize.height)
            assertTrue(webtoonSize.width * webtoonSize.height <= 4_194_304)

            val controller = ReaderImageController(
                imageLoader = imageLoader,
                platformContext = PlatformContext.INSTANCE,
                scope = scope,
                allowInsecureHttp = true,
            )

            controller.updatePlan(
                chapterId = "ch1",
                pages = pages,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = webtoonSize,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterFirstPageUrl = null,
            )
            repeat(50) {
                if (controller.pageStates.value[ReaderImageKey(expiredUrl, webtoonSize.width, webtoonSize.height)] is PageImageState.Error) {
                    return@repeat
                }
                delay(20)
            }
            val errState = controller.pageStates.value[ReaderImageKey(expiredUrl, webtoonSize.width, webtoonSize.height)]
            assertIs<PageImageState.Error>(errState)
            assertTrue(errState.is403Or404)

            // Retry once with manifest refresh -> switches to freshUrl and succeeds without looping
            controller.retryPage(
                slot = ReaderPageSlot("ch1", 0),
                currentPages = pages,
                targetSize = webtoonSize,
                onRefreshManifestOnce = {
                    refreshCount.incrementAndGet()
                    pages = listOf(freshUrl)
                    pages
                },
            )
            assertEquals(1, refreshCount.get())

            repeat(50) {
                if (controller.pageStates.value[ReaderImageKey(freshUrl, webtoonSize.width, webtoonSize.height)] is PageImageState.Ready) {
                    return@repeat
                }
                delay(20)
            }
            val ready = controller.pageStates.value[ReaderImageKey(freshUrl, webtoonSize.width, webtoonSize.height)]
            assertIs<PageImageState.Ready>(ready)
            assertTrue(ready.widthPx <= webtoonSize.width)
            assertTrue(ready.heightPx <= webtoonSize.height)
            assertTrue(ready.widthPx * ready.heightPx <= 4_194_304)
            assertTrue(ready.heightPx > ready.widthPx * 7)
            assertTrue(ready.hdTiles.size >= 3)
            assertEquals(720, ready.hdTiles.first().width)
            assertTrue(ready.hdTiles.all { it.height <= 2048 })
            assertEquals(6000, ready.hdTiles.sumOf { it.height })
            // Calling retryPage a second time on same slot does NOT refresh again
            controller.retryPage(
                slot = ReaderPageSlot("ch1", 0),
                currentPages = listOf(expiredUrl),
                targetSize = webtoonSize,
                onRefreshManifestOnce = {
                    refreshCount.incrementAndGet()
                    pages
                },
            )
            assertEquals(1, refreshCount.get())

            // Non-HTTPS rejected in production mode
            val prodController = ReaderImageController(
                imageLoader = imageLoader,
                platformContext = PlatformContext.INSTANCE,
                scope = scope,
                allowInsecureHttp = false,
            )
            prodController.updatePlan(
                chapterId = "ch1",
                pages = listOf(freshUrl),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = webtoonSize,
                prefetchEnabled = false,
                nextChapterId = null,
                nextChapterFirstPageUrl = null,
            )
            repeat(20) {
                if (prodController.pageStates.value[ReaderImageKey(freshUrl, webtoonSize.width, webtoonSize.height)] is PageImageState.Error) {
                    return@repeat
                }
                delay(10)
            }
            val rejected = prodController.pageStates.value[ReaderImageKey(freshUrl, webtoonSize.width, webtoonSize.height)]
            assertIs<PageImageState.Error>(rejected)
            assertFalse(rejected.is403Or404)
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
