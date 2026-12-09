package com.masfana.fanacumik.reader

import coil3.ImageLoader
import coil3.PlatformContext
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.masfana.fanacumik.testing.awaitCondition
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertIs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath

class ReaderImageRescheduleTest {
    private fun makePngBytes(width: Int, height: Int): ByteArray {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val out = ByteArrayOutputStream()
        ImageIO.write(img, "png", out)
        return out.toByteArray()
    }

    @Test
    fun `cache clear re-plans a stalled page so it still reaches Ready`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-img-reschedule")
        val hits = AtomicInteger(0)
        val firstHitGate = CompletableDeferred<Unit>()
        val pngBytes = makePngBytes(720, 1200)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/stalled.png") { ex ->
            // The first request stalls across the cache clear; later re-plans respond immediately.
            if (hits.incrementAndGet() == 1) {
                runBlocking { firstHitGate.await() }
            }
            try {
                ex.responseHeaders.add("Content-Type", "image/png")
                ex.responseHeaders.add("Cache-Control", "max-age=3600")
                ex.sendResponseHeaders(200, pngBytes.size.toLong())
                ex.responseBody.use { it.write(pngBytes) }
            } finally {
                ex.close()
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
            )
            val url = "http://127.0.0.1:${server.address.port}/stalled.png"
            val targetSize = computeBucketedImageSize(800, 1200, ReaderMode.PAGED_RTL)
            val key = ReaderImageKey(url, targetSize.width, targetSize.height)
            controller.updatePlan(
                chapterId = "ch1",
                sequence = 1,
                pages = listOf(url),
                visibleIndices = listOf(0),
                viewportCenterIndex = 0f,
                targetSize = targetSize,
                prefetchEnabled = true,
                nextChapterId = null,
                nextChapterFirstPageUrl = null,
            )
            awaitCondition("page enters Loading") {
                controller.stateFor(key).value is PageImageState.Loading
            }
            awaitCondition("stalled request reached the server") { hits.get() >= 1 }
            // Registered cache-clear hook: cancels the stalled job and drops it from activeJobs.
            controller.cancelInFlightKeepDisplayedReady()
            firstHitGate.complete(Unit)
            // Without the re-plan in cancelInFlightKeepDisplayedReady the key stays Idle: no job
            // exists for it and nothing schedules another until a new plan arrives, so this times out.
            awaitCondition("re-planned page becomes Ready") {
                controller.stateFor(key).value is PageImageState.Ready
            }
            assertIs<PageImageState.Ready>(controller.stateFor(key).value)
        } finally {
            firstHitGate.complete(Unit)
            server.stop(0)
            scope.cancel()
            imageLoader.shutdown()
            diskCache.shutdown()
            client.close()
            tempDir.toFile().deleteRecursively()
        }
    }
}