package com.masfana.fanacumik.reader

import coil3.EventListener
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.decode.Decoder
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.ImageRequest
import coil3.request.Options
import com.masfana.fanacumik.testing.awaitCondition
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath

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
                sequence = 1,
                pages = listOf(url2),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = targetSize,
                prefetchEnabled = true,
                nextChapterId = "ch2",
                nextChapterPages = listOf(url1),
                decodeNextChapter = true,
            )
            delay(60)
            // Promote ch2 page 1 to visible foreground before gate completes
            controller.updatePlan(
                chapterId = "ch2",
                sequence = 2,
                pages = listOf(url1),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = targetSize,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterPages = null,
            )
            gate.complete(Unit)
            awaitCondition("promoted foreground page becomes ready") {
                controller.pageStates.value[ReaderImageKey(url1, targetSize.width, targetSize.height)] is PageImageState.Ready
            }
            val key = ReaderImageKey(url1, targetSize.width, targetSize.height)
            assertIs<PageImageState.Ready>(controller.pageStates.value[key])
            assertEquals(1, httpHits.get())
            assertEquals(1, decodeStartsByUrl[url1]?.get())

            // Re-running visibility update (simulating Hero transition/recomposition) decodes 0 more times
            controller.updatePlan(
                chapterId = "ch2",
                sequence = 3,
                pages = listOf(url1),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = targetSize,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterPages = null,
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
        server.createContext("/fresh2.png") { ex ->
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
            val fresh2Url = "http://127.0.0.1:$port/fresh2.png"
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
            controller.setHdTilesEnabled(true)

            controller.updatePlan(
                chapterId = "ch1",
                sequence = 4,
                pages = pages,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = webtoonSize,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterPages = null,
            )
            awaitCondition("expired page reports an error") {
                controller.pageStates.value[ReaderImageKey(expiredUrl, webtoonSize.width, webtoonSize.height)] is PageImageState.Error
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

            awaitCondition("refreshed page becomes ready with HD tiles") {
                val state = controller.pageStates.value[ReaderImageKey(freshUrl, webtoonSize.width, webtoonSize.height)]
                state is PageImageState.Ready && state.hdTiles.isNotEmpty()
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

            // Live decoded tiles are tracked separately from the encoded disk cache
            var live = controller.liveTiles.value
            assertEquals(1, live.pages)
            assertEquals(ready.hdTiles.size, live.tiles)
            assertEquals(
                ready.hdTiles.sumOf { it.width.toLong() * it.height.toLong() * 4L },
                live.estimatedBytes,
            )

            // A page that leaves the plan keeps its tiles in the LRU instead of dropping them
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 5,
                pages = listOf(freshUrl, fresh2Url),
                visibleIndices = listOf(1),
                viewportCenterIndex = 1f,
                targetSize = webtoonSize,
                prefetchEnabled = false,
                nextChapterId = null,
                nextChapterPages = null,
            )
            val secondKey = ReaderImageKey(fresh2Url, webtoonSize.width, webtoonSize.height)
            awaitCondition("second page decodes while the first page's tiles stay cached") {
                val state = controller.pageStates.value[secondKey]
                state is PageImageState.Ready && state.hdTiles.isNotEmpty()
            }
            live = controller.liveTiles.value
            assertEquals(2, live.pages)
            assertEquals(2 * ready.hdTiles.size, live.tiles)

            val displayed = assertIs<PageImageState.Ready>(controller.pageStates.value[secondKey])
            controller.trimDecodedCache()
            assertEquals(displayed, controller.pageStates.value[secondKey])
            assertEquals(1, controller.liveTiles.value.pages)
            assertEquals(displayed.hdTiles.size, controller.liveTiles.value.tiles)

            // Leaving the reader drops every decoded tile
            controller.cancelAllAndClearState()
            assertEquals(ReaderLiveTileStats.EMPTY, controller.liveTiles.value)

            // Non-HTTPS rejected in production mode
            val prodController = ReaderImageController(
                imageLoader = imageLoader,
                platformContext = PlatformContext.INSTANCE,
                scope = scope,
                allowInsecureHttp = false,
            )
            prodController.updatePlan(
                chapterId = "ch1",
                sequence = 6,
                pages = listOf(freshUrl),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = webtoonSize,
                prefetchEnabled = false,
                nextChapterId = null,
                nextChapterPages = null,
            )
            awaitCondition("insecure http page is rejected") {
                prodController.pageStates.value[ReaderImageKey(freshUrl, webtoonSize.width, webtoonSize.height)] is PageImageState.Error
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

    private suspend fun withReaderImageEnv(
        tempPrefix: String,
        configureServer: (HttpServer) -> Unit,
        block: suspend (port: Int, controller: ReaderImageController) -> Unit,
    ) = withReaderImageDiskEnv(tempPrefix, configureServer) { port, controller, _ ->
        block(port, controller)
    }

    private suspend fun withReaderImageDiskEnv(
        tempPrefix: String,
        configureServer: (HttpServer) -> Unit,
        onPageImageCached: ((String, Int, String, String, Long, Int, Int) -> Unit)? = null,
        diskBudgetBytes: (() -> Long?)? = null,
        block: suspend (port: Int, controller: ReaderImageController, diskCache: DiskCache) -> Unit,
    ) {
        val tempDir = Files.createTempDirectory(tempPrefix)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        configureServer(server)
        server.start()

        val client = HttpClient(OkHttp)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val diskCache = DiskCache.Builder()
            .directory(tempDir.toString().toPath())
            .maxSizeBytes(16L * 1024L * 1024L)
            .build()
        val imageLoader = ImageLoader.Builder(PlatformContext.INSTANCE)
            .memoryCache { MemoryCache.Builder().maxSizeBytes(16L * 1024L * 1024L).build() }
            .diskCache { diskCache }
            .components { add(KtorNetworkFetcherFactory(httpClient = { client })) }
            .build()
        val controller = ReaderImageController(
            imageLoader = imageLoader,
            platformContext = PlatformContext.INSTANCE,
            scope = scope,
            allowInsecureHttp = true,
            httpClient = client,
            onPageImageCached = onPageImageCached,
            diskSizeLookup = { key ->
                diskCache.openSnapshot(key)?.use { diskCache.fileSystem.metadataOrNull(it.data)?.size }
            },
            diskBudgetBytes = diskBudgetBytes,
        )
        try {
            block(server.address.port, controller, diskCache)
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
    fun `per-key registry attaches pre-plan collectors`() = runBlocking<Unit> {
        val pngBytes = makePngBytes(720, 1200)
        withReaderImageEnv(
            tempPrefix = "fana-img-registry",
            configureServer = { server ->
                server.createContext("/page.png") { ex ->
                    ex.responseHeaders.add("Content-Type", "image/png")
                    ex.sendResponseHeaders(200, pngBytes.size.toLong())
                    ex.responseBody.use { it.write(pngBytes) }
                    ex.close()
                }
            },
        ) { port, controller ->
            val url = "http://127.0.0.1:$port/page.png"
            val targetSize = computeBucketedImageSize(720, 1280, ReaderMode.PAGED_LTR)
            val key = ReaderImageKey(url, targetSize.width, targetSize.height)

            assertNull(controller.registeredStateForOrNull(key))
            val v0 = controller.perKeyRegistryVersion.value

            controller.updatePlan(
                chapterId = "ch1",
                sequence = 7,
                pages = listOf(url),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = targetSize,
                prefetchEnabled = false,
                nextChapterId = null,
                nextChapterPages = null,
            )

            awaitCondition("per-key flow registered and Ready") {
                controller.registeredStateForOrNull(key)?.value is PageImageState.Ready
            }
            assertTrue(controller.perKeyRegistryVersion.value > v0)
            val flow = controller.registeredStateForOrNull(key)
            assertNotNull(flow)
            assertIs<PageImageState.Ready>(flow.value)
        }
    }

    @Test
    fun `wide webtoon strip preserves aspect ratio without vertical stretch`() = runBlocking<Unit> {
        val widePng = makePngBytes(2400, 3600)
        withReaderImageEnv(
            tempPrefix = "fana-img-wide",
            configureServer = { server ->
                server.createContext("/wide.png") { ex ->
                    ex.responseHeaders.add("Content-Type", "image/png")
                    ex.sendResponseHeaders(200, widePng.size.toLong())
                    ex.responseBody.use { it.write(widePng) }
                    ex.close()
                }
            },
        ) { port, controller ->
            val url = "http://127.0.0.1:$port/wide.png"
            val webtoonSize = computeBucketedImageSize(800, 1200, ReaderMode.WEBTOON)
            assertEquals(896, webtoonSize.width)
            val key = ReaderImageKey(url, webtoonSize.width, webtoonSize.height)

            controller.setHdTilesEnabled(true)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 8,
                pages = listOf(url),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = webtoonSize,
                prefetchEnabled = false,
                nextChapterId = null,
                nextChapterPages = null,
            )

            awaitCondition("wide strip gets HD tiles") {
                (controller.pageStates.value[key] as? PageImageState.Ready)?.hdTiles?.isNotEmpty() == true
            }
            val ready = assertIs<PageImageState.Ready>(controller.pageStates.value[key])
            assertTrue(ready.hdTiles.isNotEmpty())
            assertTrue(ready.hdTiles.all { it.width == 1792 })
            val totalHeight = ready.hdTiles.sumOf { it.height }
            assertTrue(abs(totalHeight - 2688) <= 2, "expected ~2688, got $totalHeight")
        }
    }

    @Test
    fun `3-panel center-first HD window with prefetch`() = runBlocking<Unit> {
        val tallPng = makePngBytes(720, 5000)
        withReaderImageEnv(
            tempPrefix = "fana-img-hd-win-prefetch",
            configureServer = { server ->
                for (i in 0 until 5) {
                    server.createContext("/p$i.png") { ex ->
                        ex.responseHeaders.add("Content-Type", "image/png")
                        ex.sendResponseHeaders(200, tallPng.size.toLong())
                        ex.responseBody.use { it.write(tallPng) }
                        ex.close()
                    }
                }
            },
        ) { port, controller ->
            val urls = (0 until 5).map { "http://127.0.0.1:$port/p$it.png" }
            val webtoonSize = computeBucketedImageSize(720, 1280, ReaderMode.WEBTOON)
            val keys = urls.map { ReaderImageKey(it, webtoonSize.width, webtoonSize.height) }

            controller.setHdTilesEnabled(true)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 9,
                pages = urls,
                visibleIndices = listOf(2),
                viewportCenterIndex = 2f,
                targetSize = webtoonSize,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterPages = null,
            )

            awaitCondition("center-first 3-panel HD window populated") {
                listOf(2, 3, 1).all { idx ->
                    (controller.pageStates.value[keys[idx]] as? PageImageState.Ready)?.hdTiles?.isNotEmpty() == true
                }
            }
            delay(100)
            for (idx in listOf(0, 4)) {
                val state = controller.pageStates.value[keys[idx]]
                assertTrue(state == null || (state as? PageImageState.Ready)?.hdTiles?.isEmpty() != false)
            }
        }
    }

    @Test
    fun `3-panel center-first HD window caps all-visible list`() = runBlocking<Unit> {
        val tallPng = makePngBytes(720, 5000)
        withReaderImageEnv(
            tempPrefix = "fana-img-hd-win-visible",
            configureServer = { server ->
                for (i in 0 until 5) {
                    server.createContext("/p$i.png") { ex ->
                        ex.responseHeaders.add("Content-Type", "image/png")
                        ex.sendResponseHeaders(200, tallPng.size.toLong())
                        ex.responseBody.use { it.write(tallPng) }
                        ex.close()
                    }
                }
            },
        ) { port, controller ->
            val urls = (0 until 5).map { "http://127.0.0.1:$port/p$it.png" }
            val webtoonSize = computeBucketedImageSize(720, 1280, ReaderMode.WEBTOON)
            val keys = urls.map { ReaderImageKey(it, webtoonSize.width, webtoonSize.height) }

            controller.setHdTilesEnabled(true)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 10,
                pages = urls,
                visibleIndices = listOf(0, 1, 2, 3, 4),
                viewportCenterIndex = 2f,
                targetSize = webtoonSize,
                prefetchEnabled = false,
                nextChapterId = null,
                nextChapterPages = null,
            )

            awaitCondition("all 5 visible pages Ready and [1, 2, 3] have HD tiles") {
                keys.all { controller.pageStates.value[it] is PageImageState.Ready } &&
                    listOf(1, 2, 3).all { idx ->
                        (controller.pageStates.value[keys[idx]] as? PageImageState.Ready)?.hdTiles?.isNotEmpty() == true
                    }
            }
            delay(100)
            for (idx in listOf(1, 2, 3)) {
                val ready = assertIs<PageImageState.Ready>(controller.pageStates.value[keys[idx]])
                assertTrue(ready.hdTiles.isNotEmpty())
            }
            for (idx in listOf(0, 4)) {
                val ready = assertIs<PageImageState.Ready>(controller.pageStates.value[keys[idx]])
                assertTrue(ready.hdTiles.isEmpty())
            }
        }
    }

    @Test
    fun `HD decode failure does not blacklist base image`() = runBlocking<Unit> {
        val tallPng = makePngBytes(720, 5000)
        val smallPng = makePngBytes(720, 1200)
        val p0Hits = AtomicInteger(0)
        withReaderImageEnv(
            tempPrefix = "fana-img-hd-fail",
            configureServer = { server ->
                server.createContext("/p0.png") { ex ->
                    val hit = p0Hits.incrementAndGet()
                    if (hit == 2) {
                        ex.sendResponseHeaders(500, -1)
                        ex.close()
                    } else {
                        ex.responseHeaders.add("Content-Type", "image/png")
                        ex.responseHeaders.add("Cache-Control", "no-store")
                        ex.sendResponseHeaders(200, tallPng.size.toLong())
                        ex.responseBody.use { it.write(tallPng) }
                        ex.close()
                    }
                }
                server.createContext("/p1.png") { ex ->
                    ex.responseHeaders.add("Content-Type", "image/png")
                    ex.sendResponseHeaders(200, smallPng.size.toLong())
                    ex.responseBody.use { it.write(smallPng) }
                    ex.close()
                }
            },
        ) { port, controller ->
            val p0Url = "http://127.0.0.1:$port/p0.png"
            val p1Url = "http://127.0.0.1:$port/p1.png"
            val pages = listOf(p0Url, p1Url)
            val webtoonSize = computeBucketedImageSize(720, 1280, ReaderMode.WEBTOON)
            val key0 = ReaderImageKey(p0Url, webtoonSize.width, webtoonSize.height)
            val key1 = ReaderImageKey(p1Url, webtoonSize.width, webtoonSize.height)

            controller.setHdTilesEnabled(true)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 11,
                pages = pages,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = webtoonSize,
                prefetchEnabled = false,
                nextChapterId = null,
                nextChapterPages = null,
                cacheEnabled = false,
            )

            awaitCondition("p0 base Ready and 2nd request (HD) failed") {
                p0Hits.get() >= 2 && controller.pageStates.value[key0] is PageImageState.Ready
            }
            delay(100)
            val readyAfterHdFail = assertIs<PageImageState.Ready>(controller.pageStates.value[key0])
            assertNotNull(readyAfterHdFail.image)
            assertTrue(readyAfterHdFail.hdTiles.isEmpty())

            // Scroll away
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 12,
                pages = pages,
                visibleIndices = listOf(1),
                viewportCenterIndex = 1f,
                targetSize = webtoonSize,
                prefetchEnabled = false,
                nextChapterId = null,
                nextChapterPages = null,
                cacheEnabled = false,
            )
            awaitCondition("p1 ready") {
                controller.pageStates.value[key1] is PageImageState.Ready
            }

            // Scroll back with server serving 200 again
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 13,
                pages = pages,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = webtoonSize,
                prefetchEnabled = false,
                nextChapterId = null,
                nextChapterPages = null,
                cacheEnabled = false,
            )
            awaitCondition("p0 reloads base Ready without failedKeys poisoning") {
                controller.pageStates.value[key0] is PageImageState.Ready
            }
            val reloaded = assertIs<PageImageState.Ready>(controller.pageStates.value[key0])
            assertNotNull(reloaded.image)
        }
    }

    @Test
    fun `setHdTilesEnabled true upgrades already-Ready pages`() = runBlocking<Unit> {
        val tallPng = makePngBytes(720, 5000)
        withReaderImageEnv(
            tempPrefix = "fana-img-hd-upgrade",
            configureServer = { server ->
                server.createContext("/tall.png") { ex ->
                    ex.responseHeaders.add("Content-Type", "image/png")
                    ex.sendResponseHeaders(200, tallPng.size.toLong())
                    ex.responseBody.use { it.write(tallPng) }
                    ex.close()
                }
            },
        ) { port, controller ->
            val url = "http://127.0.0.1:$port/tall.png"
            val webtoonSize = computeBucketedImageSize(720, 1280, ReaderMode.WEBTOON)
            val key = ReaderImageKey(url, webtoonSize.width, webtoonSize.height)

            controller.setHdTilesEnabled(false)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 14,
                pages = listOf(url),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = webtoonSize,
                prefetchEnabled = false,
                nextChapterId = null,
                nextChapterPages = null,
            )

            awaitCondition("tall page becomes Ready without HD tiles") {
                controller.pageStates.value[key] is PageImageState.Ready
            }
            delay(50)
            val initialReady = assertIs<PageImageState.Ready>(controller.pageStates.value[key])
            assertTrue(initialReady.hdTiles.isEmpty())

            controller.setHdTilesEnabled(true)
            awaitCondition("already-Ready page upgrades to HD tiles") {
                (controller.pageStates.value[key] as? PageImageState.Ready)?.hdTiles?.isNotEmpty() == true
            }
            val upgraded = assertIs<PageImageState.Ready>(controller.pageStates.value[key])
            assertTrue(upgraded.hdTiles.isNotEmpty())
        }
    }
    @Test
    fun `a plan submitted before a newer one never replaces it`() = runBlocking<Unit> {
        val png = makePngBytes(360, 600)
        withReaderImageEnv(
            tempPrefix = "fana-img-plan-order",
            configureServer = { server ->
                for (name in listOf("p1.png", "p2.png")) {
                    server.createContext("/$name") { ex ->
                        ex.responseHeaders.add("Content-Type", "image/png")
                        ex.sendResponseHeaders(200, png.size.toLong())
                        ex.responseBody.use { it.write(png) }
                        ex.close()
                    }
                }
            },
        ) { port, controller ->
            val newer = "http://127.0.0.1:$port/p1.png"
            val stale = "http://127.0.0.1:$port/p2.png"
            val size = computeBucketedImageSize(360, 600, ReaderMode.PAGED_RTL)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 2,
                pages = listOf(newer),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = size,
                prefetchEnabled = false,
                nextChapterId = null,
                nextChapterPages = null,
            )
            awaitCondition("newer plan loads its page") {
                controller.pageStates.value[ReaderImageKey(newer, size.width, size.height)] is PageImageState.Ready
            }
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 1,
                pages = listOf(stale),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = size,
                prefetchEnabled = false,
                nextChapterId = null,
                nextChapterPages = null,
            )
            delay(80)
            assertTrue(
                controller.pageStates.value.keys.none { it.url == stale },
                "stale plan scheduled its page",
            )
            assertIs<PageImageState.Ready>(
                controller.pageStates.value[ReaderImageKey(newer, size.width, size.height)],
            )
        }
    }

    @Test
    fun `prefetch keeps two pages ahead with two speculative fetches in flight`() = runBlocking<Unit> {
        val png = makePngBytes(720, 1200)
        val hits = java.util.concurrent.ConcurrentHashMap<Int, AtomicInteger>()
        val openRequests = AtomicInteger(0)
        val maxOpenRequests = AtomicInteger(0)
        val gate = CountDownLatch(3)
        withReaderImageEnv(
            tempPrefix = "fana-img-prefetch-depth",
            configureServer = { server ->
                // Handler threads must be able to overlap, or the fetches cannot run concurrently.
                server.executor = Executors.newFixedThreadPool(4) { runnable ->
                    Thread(runnable).apply { isDaemon = true }
                }
                for (i in 0 until 6) {
                    server.createContext("/p$i.png") { ex ->
                        hits.computeIfAbsent(i) { AtomicInteger() }.incrementAndGet()
                        maxOpenRequests.updateAndGet { max -> maxOf(max, openRequests.incrementAndGet()) }
                        runCatching { gate.await(5, TimeUnit.SECONDS) }
                        openRequests.decrementAndGet()
                        ex.responseHeaders.add("Content-Type", "image/png")
                        ex.sendResponseHeaders(200, png.size.toLong())
                        ex.responseBody.use { it.write(png) }
                        ex.close()
                    }
                }
            },
        ) { port, controller ->
            val urls = (0 until 6).map { "http://127.0.0.1:$port/p$it.png" }
            val size = computeBucketedImageSize(720, 1280, ReaderMode.WEBTOON)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 1,
                pages = urls,
                visibleIndices = listOf(1),
                viewportCenterIndex = 1f,
                targetSize = size,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterPages = null,
            )

            awaitCondition("visible page and two prefetches run at the same time") { maxOpenRequests.get() >= 3 }
                awaitCondition("two pages past the viewport are prefetched") {
                    listOf(2, 3).all { (hits[it]?.get() ?: 0) >= 1 }
                }
        }
    }

    @Test
    fun `disk ahead fills the rest of the chapter without decoding`() = runBlocking<Unit> {
        val png = makePngBytes(720, 1200)
        val hits = java.util.concurrent.ConcurrentHashMap<Int, AtomicInteger>()
        withReaderImageDiskEnv(
            tempPrefix = "fana-img-disk-ahead",
            configureServer = { server ->
                server.executor = Executors.newFixedThreadPool(6) { r -> Thread(r).apply { isDaemon = true } }
                for (i in 0 until 6) {
                    server.createContext("/d$i.png") { ex ->
                        hits.computeIfAbsent(i) { AtomicInteger() }.incrementAndGet()
                        ex.responseHeaders.add("Content-Type", "image/png")
                        ex.sendResponseHeaders(200, png.size.toLong())
                        ex.responseBody.use { it.write(png) }
                        ex.close()
                    }
                }
            },
        ) { port, controller, diskCache ->
            val urls = (0 until 6).map { "http://127.0.0.1:$port/d$it.png" }
            val size = computeBucketedImageSize(720, 1280, ReaderMode.WEBTOON)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 1,
                pages = urls,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = size,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterPages = null,
            )
            awaitCondition("pages past the decode window reach the disk cache") {
                urls.drop(4).all { diskCache.openSnapshot(it)?.use { true } == true }
            }
            val decodedUrls = controller.pageStates.value.keys.map { it.url }.toSet()
            assertTrue(
                urls.drop(4).none { it in decodedUrls },
                "disk-ahead pages must not be decoded into page states",
            )
            assertEquals(720f / 1200f, controller.cachedAspectRatio(urls[4]))
        }
    }

    @Test
    fun `a page downloaded ahead is served from disk when it enters the window`() = runBlocking<Unit> {
        val png = makePngBytes(720, 1200)
        val hits = java.util.concurrent.ConcurrentHashMap<Int, AtomicInteger>()
        withReaderImageDiskEnv(
            tempPrefix = "fana-img-disk-ahead-reuse",
            configureServer = { server ->
                server.executor = Executors.newFixedThreadPool(6) { r -> Thread(r).apply { isDaemon = true } }
                for (i in 0 until 6) {
                    server.createContext("/r$i.png") { ex ->
                        hits.computeIfAbsent(i) { AtomicInteger() }.incrementAndGet()
                        ex.responseHeaders.add("Content-Type", "image/png")
                        ex.sendResponseHeaders(200, png.size.toLong())
                        ex.responseBody.use { it.write(png) }
                        ex.close()
                    }
                }
            },
        ) { port, controller, diskCache ->
            val urls = (0 until 6).map { "http://127.0.0.1:$port/r$it.png" }
            val size = computeBucketedImageSize(720, 1280, ReaderMode.WEBTOON)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 1,
                pages = urls,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = size,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterPages = null,
            )
            awaitCondition("last page is on disk before it is reached") {
                diskCache.openSnapshot(urls[5])?.use { true } == true
            }
            val fetchesBefore = hits[5]!!.get()
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 2,
                pages = urls,
                visibleIndices = listOf(5),
                viewportCenterIndex = 5f,
                targetSize = size,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterPages = null,
            )
            awaitCondition("page downloaded ahead becomes Ready") {
                controller.pageStates.value[ReaderImageKey(urls[5], size.width, size.height)] is PageImageState.Ready
            }
            assertEquals(fetchesBefore, hits[5]!!.get(), "page downloaded ahead was fetched from the network again")
        }
    }

    @Test
    fun `disk ahead is off when caching is disabled`() = runBlocking<Unit> {
        val png = makePngBytes(720, 1200)
        val hits = java.util.concurrent.ConcurrentHashMap<Int, AtomicInteger>()
        withReaderImageDiskEnv(
            tempPrefix = "fana-img-disk-ahead-off",
            configureServer = { server ->
                server.executor = Executors.newFixedThreadPool(6) { r -> Thread(r).apply { isDaemon = true } }
                for (i in 0 until 6) {
                    server.createContext("/o$i.png") { ex ->
                        hits.computeIfAbsent(i) { AtomicInteger() }.incrementAndGet()
                        ex.responseHeaders.add("Content-Type", "image/png")
                        ex.sendResponseHeaders(200, png.size.toLong())
                        ex.responseBody.use { it.write(png) }
                        ex.close()
                    }
                }
            },
        ) { port, controller, _ ->
            val urls = (0 until 6).map { "http://127.0.0.1:$port/o$it.png" }
            val size = computeBucketedImageSize(720, 1280, ReaderMode.WEBTOON)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 1,
                pages = urls,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = size,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterPages = null,
                cacheEnabled = false,
            )
            awaitCondition("the decode window still loads") {
                controller.pageStates.value[ReaderImageKey(urls[0], size.width, size.height)] is PageImageState.Ready
            }
            delay(500)
            assertTrue(
                urls.indices.drop(4).all { (hits[it]?.get() ?: 0) == 0 },
                "disk ahead ran while caching was disabled",
            )
        }
    }

    @Test
    fun `data saver keeps the plan one page ahead and arms no disk crawl`() = runBlocking<Unit> {
        val png = makePngBytes(720, 1200)
        val hits = java.util.concurrent.ConcurrentHashMap<Int, AtomicInteger>()
        withReaderImageDiskEnv(
            tempPrefix = "fana-img-data-saver-on",
            configureServer = { server ->
                server.executor = Executors.newFixedThreadPool(6) { r -> Thread(r).apply { isDaemon = true } }
                for (i in 0 until 6) {
                    server.createContext("/s$i.png") { ex ->
                        hits.computeIfAbsent(i) { AtomicInteger() }.incrementAndGet()
                        ex.responseHeaders.add("Content-Type", "image/png")
                        ex.sendResponseHeaders(200, png.size.toLong())
                        ex.responseBody.use { it.write(png) }
                        ex.close()
                    }
                }
                server.createContext("/sn1.png") { ex ->
                    hits.computeIfAbsent(6) { AtomicInteger() }.incrementAndGet()
                    ex.responseHeaders.add("Content-Type", "image/png")
                    ex.sendResponseHeaders(200, png.size.toLong())
                    ex.responseBody.use { it.write(png) }
                    ex.close()
                }
            },
        ) { port, controller, _ ->
            val urls = (0 until 6).map { "http://127.0.0.1:$port/s$it.png" }
            val nextUrl = "http://127.0.0.1:$port/sn1.png"
            val size = computeBucketedImageSize(720, 1280, ReaderMode.PAGED_RTL)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 1,
                pages = urls,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = size,
                prefetchEnabled = true,
                nextChapterId = "ch2",
                nextChapterPages = listOf(nextUrl),
                dataSaver = true,
            )
            awaitCondition("the visible page becomes Ready") {
                controller.pageStates.value[ReaderImageKey(urls[0], size.width, size.height)] is PageImageState.Ready
            }
            val planned = controller.pageStates.value.keys
            assertTrue(
                ReaderImageKey(urls[1], size.width, size.height) in planned,
                "the page just past the viewport is still loaded",
            )
            assertFalse(
                ReaderImageKey(urls[2], size.width, size.height) in planned,
                "the data saver keeps the paged plan at one page ahead",
            )
            delay(500)
            val fetched = (2 until 7).filter { (hits[it]?.get() ?: 0) > 0 }
            assertTrue(
                fetched.isEmpty(),
                "the data saver fetched pages beyond its window: $fetched",
            )
        }
    }

    @Test
    fun `without the data saver the plan runs two pages ahead and the disk crawl follows`() = runBlocking<Unit> {
        val png = makePngBytes(720, 1200)
        val hits = java.util.concurrent.ConcurrentHashMap<Int, AtomicInteger>()
        withReaderImageDiskEnv(
            tempPrefix = "fana-img-data-saver-off",
            configureServer = { server ->
                server.executor = Executors.newFixedThreadPool(6) { r -> Thread(r).apply { isDaemon = true } }
                for (i in 0 until 6) {
                    server.createContext("/f$i.png") { ex ->
                        hits.computeIfAbsent(i) { AtomicInteger() }.incrementAndGet()
                        ex.responseHeaders.add("Content-Type", "image/png")
                        ex.sendResponseHeaders(200, png.size.toLong())
                        ex.responseBody.use { it.write(png) }
                        ex.close()
                    }
                }
                server.createContext("/fn1.png") { ex ->
                    hits.computeIfAbsent(6) { AtomicInteger() }.incrementAndGet()
                    ex.responseHeaders.add("Content-Type", "image/png")
                    ex.sendResponseHeaders(200, png.size.toLong())
                    ex.responseBody.use { it.write(png) }
                    ex.close()
                }
            },
        ) { port, controller, _ ->
            val urls = (0 until 6).map { "http://127.0.0.1:$port/f$it.png" }
            val nextUrl = "http://127.0.0.1:$port/fn1.png"
            val size = computeBucketedImageSize(720, 1280, ReaderMode.PAGED_RTL)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 1,
                pages = urls,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = size,
                prefetchEnabled = true,
                nextChapterId = "ch2",
                nextChapterPages = listOf(nextUrl),
                dataSaver = false,
                decodeNextChapter = true,
            )
            awaitCondition("the visible page becomes Ready") {
                controller.pageStates.value[ReaderImageKey(urls[0], size.width, size.height)] is PageImageState.Ready
            }
            val planned = controller.pageStates.value.keys
            assertTrue(
                ReaderImageKey(urls[2], size.width, size.height) in planned,
                "without the data saver the plan reaches two pages ahead",
            )
            awaitCondition("the disk crawl reaches the last page of the chapter") {
                (hits[5]?.get() ?: 0) > 0
            }
            awaitCondition("the disk crawl carries on into the next chapter") {
                (hits[6]?.get() ?: 0) > 0
            }
        }
    }

    @Test
    fun `a jump past the queued region re-targets the disk ahead queue`() = runBlocking<Unit> {
        val png = makePngBytes(720, 1200)
        val hits = java.util.concurrent.ConcurrentHashMap<Int, AtomicInteger>()
        val gate = CountDownLatch(1)
        val pageCount = 20
        val crawlStart = pagedAheadEnd(0, pageCount, dataSaver = false)
        val jumpStart = pagedAheadEnd(8, pageCount, dataSaver = false)
        withReaderImageDiskEnv(
            tempPrefix = "fana-img-disk-ahead-jump",
            configureServer = { server ->
                server.executor = Executors.newFixedThreadPool(12) { r -> Thread(r).apply { isDaemon = true } }
                for (i in 0 until 20) {
                    server.createContext("/j$i.png") { ex ->
                        hits.computeIfAbsent(i) { AtomicInteger() }.incrementAndGet()
                        if (i in crawlStart..crawlStart + 3) runCatching { gate.await(10, TimeUnit.SECONDS) }
                        runCatching {
                            ex.responseHeaders.add("Content-Type", "image/png")
                            ex.sendResponseHeaders(200, png.size.toLong())
                            ex.responseBody.use { it.write(png) }
                        }
                        ex.close()
                    }
                }
            },
        ) { port, controller, _ ->
            val urls = (0 until 20).map { "http://127.0.0.1:$port/j$it.png" }
            val size = computeBucketedImageSize(720, 1280, ReaderMode.WEBTOON)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 1,
                pages = urls,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = size,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterPages = null,
            )
            awaitCondition("disk ahead starts on the first page past the window") {
                (hits[crawlStart]?.get() ?: 0) >= 1
            }
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 2,
                pages = urls,
                visibleIndices = listOf(8),
                viewportCenterIndex = 8f,
                targetSize = size,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterPages = null,
            )
            awaitCondition("queue re-targets below the new position") {
                (hits[jumpStart]?.get() ?: 0) >= 1 && (hits[pageCount - 1]?.get() ?: 0) >= 1
            }
            assertEquals(1, hits[crawlStart]!!.get(), "page from the abandoned queue was fetched again")
            assertTrue((hits[crawlStart + 1]?.get() ?: 0) == 0, "pages behind the jump kept downloading")
            gate.countDown()
        }
    }

    @Test
    fun `disk ahead books its downloads in the auto cache ledger`() = runBlocking<Unit> {
        val png = makePngBytes(720, 1200)
        val hits = java.util.concurrent.ConcurrentHashMap<Int, AtomicInteger>()
        val ledger = java.util.concurrent.ConcurrentHashMap<Int, Long>()
        withReaderImageDiskEnv(
            tempPrefix = "fana-img-disk-ahead-ledger",
            configureServer = { server ->
                server.executor = Executors.newFixedThreadPool(6) { r -> Thread(r).apply { isDaemon = true } }
                for (i in 0 until 6) {
                    server.createContext("/l$i.png") { ex ->
                        hits.computeIfAbsent(i) { AtomicInteger() }.incrementAndGet()
                        ex.responseHeaders.add("Content-Type", "image/png")
                        ex.sendResponseHeaders(200, png.size.toLong())
                        ex.responseBody.use { it.write(png) }
                        ex.close()
                    }
                }
            },
            onPageImageCached = { _, pageIndex, _, _, bytes, _, _ -> ledger[pageIndex] = bytes },
        ) { port, controller, _ ->
            val urls = (0 until 6).map { "http://127.0.0.1:$port/l$it.png" }
            val size = computeBucketedImageSize(720, 1280, ReaderMode.WEBTOON)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 1,
                pages = urls,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = size,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterPages = null,
            )
            awaitCondition("a page downloaded ahead is booked with its byte size") {
                (ledger[4] ?: 0L) > 0L && (ledger[5] ?: 0L) > 0L
            }
            assertTrue(
                controller.pageStates.value.keys.none { it.url == urls[4] },
                "the booked page must not have been decoded",
            )
        }
    }

    @Test
    fun `auto-next decodes one screen of the next chapter`() = runBlocking<Unit> {
        val png = makePngBytes(720, 1200)
        withReaderImageDiskEnv(
            tempPrefix = "fana-img-next-screen",
            configureServer = { server ->
                server.executor = Executors.newFixedThreadPool(4) { r -> Thread(r).apply { isDaemon = true } }
                server.createContext("/") { ex ->
                    ex.responseHeaders.add("Content-Type", "image/png")
                    ex.sendResponseHeaders(200, png.size.toLong())
                    ex.responseBody.use { it.write(png) }
                    ex.close()
                }
            },
        ) { port, controller, _ ->
            val urls = (0 until 4).map { "http://127.0.0.1:$port/c$it.png" }
            val nextUrls = (0 until 3).map { "http://127.0.0.1:$port/n$it.png" }
            val size = computeBucketedImageSize(720, 1280, ReaderMode.WEBTOON)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 1,
                pages = urls,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = size,
                prefetchEnabled = true,
                nextChapterId = "ch2",
                nextChapterPages = nextUrls,
                dataSaver = false,
                decodeNextChapter = true,
                webtoonWindow = WebtoonImageWindow(
                    firstAheadIndex = 1,
                    widthPx = 720,
                    aheadPx = 1280,
                    behindPx = 1280,
                ),
            )
            awaitCondition("one screen of the next chapter is planned and decoded", timeoutMs = 10_000) {
                val states = controller.pageStates.value
                nextUrls.take(2).all { ReaderImageKey(it, size.width, size.height) in states }
            }
        }
    }

    @Test
    fun `disk ahead stops at the cache budget`() = runBlocking<Unit> {
        val png = makePngBytes(720, 1200)
        val hits = java.util.concurrent.ConcurrentHashMap<Int, AtomicInteger>()
        withReaderImageDiskEnv(
            tempPrefix = "fana-img-disk-ahead-budget",
            configureServer = { server ->
                server.executor = Executors.newFixedThreadPool(6) { r -> Thread(r).apply { isDaemon = true } }
                for (i in 0 until 6) {
                    server.createContext("/b$i.png") { ex ->
                        hits.computeIfAbsent(i) { AtomicInteger() }.incrementAndGet()
                        ex.responseHeaders.add("Content-Type", "image/png")
                        ex.sendResponseHeaders(200, png.size.toLong())
                        ex.responseBody.use { it.write(png) }
                        ex.close()
                    }
                }
            },
            diskBudgetBytes = { 1024L },
        ) { port, controller, _ ->
            val urls = (0 until 6).map { "http://127.0.0.1:$port/b$it.png" }
            val size = computeBucketedImageSize(720, 1280, ReaderMode.WEBTOON)
            // Spend the budget on the window first, so the download ahead is armed over a full cache.
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 1,
                pages = urls,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = size,
                prefetchEnabled = false,
                nextChapterId = null,
                nextChapterPages = null,
            )
            awaitCondition("the window page is cached") {
                controller.pageStates.value[ReaderImageKey(urls[0], size.width, size.height)] is PageImageState.Ready
            }
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 2,
                pages = urls,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = size,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterPages = null,
            )
            delay(500)
            assertTrue(
                urls.indices.drop(4).all { (hits[it]?.get() ?: 0) == 0 },
                "disk ahead filled the cache past its budget",
            )
        }
    }

    @Test
    fun `the queue takes the next chapter from its second page when the window runs out`() = runBlocking<Unit> {
        val png = makePngBytes(720, 1200)
        val hits = java.util.concurrent.ConcurrentHashMap<Int, AtomicInteger>()
        withReaderImageDiskEnv(
            tempPrefix = "fana-img-disk-ahead-boundary",
            configureServer = { server ->
                server.executor = Executors.newFixedThreadPool(6) { r -> Thread(r).apply { isDaemon = true } }
                for (i in 0 until 8) {
                    server.createContext("/b$i.png") { ex ->
                        hits.computeIfAbsent(i) { AtomicInteger() }.incrementAndGet()
                        ex.responseHeaders.add("Content-Type", "image/png")
                        ex.sendResponseHeaders(200, png.size.toLong())
                        ex.responseBody.use { it.write(png) }
                        ex.close()
                    }
                }
            },
        ) { port, controller, diskCache ->
            val current = (0 until 3).map { "http://127.0.0.1:$port/b$it.png" }
            val next = (3 until 7).map { "http://127.0.0.1:$port/b$it.png" }
            val size = computeBucketedImageSize(720, 1280, ReaderMode.WEBTOON)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 1,
                pages = current,
                visibleIndices = listOf(2),
                viewportCenterIndex = 2f,
                targetSize = size,
                prefetchEnabled = true,
                nextChapterId = "ch2",
                nextChapterPages = next,
                decodeNextChapter = true,
            )
            awaitCondition("every page of the next chapter reaches the disk") {
                next.drop(1).all { diskCache.openSnapshot(it)?.use { true } == true }
            }
            // Page one is the plan's own speculative decode, so the queue must leave it alone.
            assertEquals(1, hits[3]?.get() ?: 0, "next chapter page one was fetched twice")
        }
    }

    @Test
    fun `disk ahead carries on into the next chapter's pages`() = runBlocking<Unit> {
        val png = makePngBytes(720, 1200)
        val hits = java.util.concurrent.ConcurrentHashMap<Int, AtomicInteger>()
        val ledger = java.util.concurrent.ConcurrentHashMap<String, Long>()
        withReaderImageDiskEnv(
            tempPrefix = "fana-img-disk-ahead-next-chapter",
            configureServer = { server ->
                server.executor = Executors.newFixedThreadPool(6) { r -> Thread(r).apply { isDaemon = true } }
                for (i in 0 until 6) {
                    server.createContext("/n$i.png") { ex ->
                        hits.computeIfAbsent(i) { AtomicInteger() }.incrementAndGet()
                        ex.responseHeaders.add("Content-Type", "image/png")
                        ex.sendResponseHeaders(200, png.size.toLong())
                        ex.responseBody.use { it.write(png) }
                        ex.close()
                    }
                }
            },
            onPageImageCached = { chapterId, pageIndex, _, _, bytes, _, _ ->
                ledger["$chapterId:$pageIndex"] = bytes
            },
        ) { port, controller, diskCache ->
            val current = (0 until 3).map { "http://127.0.0.1:$port/n$it.png" }
            val next = (3 until 6).map { "http://127.0.0.1:$port/n$it.png" }
            val size = computeBucketedImageSize(720, 1280, ReaderMode.WEBTOON)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 1,
                pages = current,
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = size,
                prefetchEnabled = true,
                nextChapterId = "ch2",
                nextChapterPages = next,
                decodeNextChapter = true,
            )
            awaitCondition("the far page of the next chapter reaches the disk") {
                diskCache.openSnapshot(next[2])?.use { true } == true
            }
            val decodedUrls = controller.pageStates.value.keys.map { it.url }.toSet()
            assertTrue(
                next[2] !in decodedUrls,
                "a next chapter page was decoded rather than only downloaded",
            )
            // Booked under its own chapter and index, so the evictor can reclaim it. The disk
            // snapshot above lands before the booking, so this waits rather than reads once.
            awaitCondition("the next chapter page is booked under its own chapter and index") {
                (ledger["ch2:2"] ?: 0L) > 0L
            }
        }
    }
}
