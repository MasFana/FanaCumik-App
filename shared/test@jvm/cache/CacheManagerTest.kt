package com.masfana.fanacumik.cache

import coil3.disk.DiskCache
import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.ChapterPages
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.ImageUrls
import com.masfana.fanacumik.data.Manga
import com.masfana.fanacumik.data.MangaApi
import com.masfana.fanacumik.data.MangaDetails
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.data.MangaRepository
import com.masfana.fanacumik.data.ReadingHistory
import com.masfana.fanacumik.testing.awaitCondition
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.Url
import java.io.File
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath

class CacheManagerTest {

    private fun createClient(): HttpClient = HttpClient(OkHttp) {
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000L
            socketTimeoutMillis = 30_000L
        }
    }

    private fun writeImageDiskEntry(diskCache: DiskCache, key: String, bytes: ByteArray) {
        val editor = diskCache.openEditor(key) ?: error("Failed to open image DiskCache editor for $key")
        try {
            diskCache.fileSystem.write(editor.data) {
                write(bytes)
            }
            editor.commit()
        } catch (t: Throwable) {
            runCatching { editor.abort() }
            throw t
        }
    }

    private fun writeMetadataDiskEntry(
        diskCache: DiskCache,
        key: String,
        bytes: ByteArray,
        metadataText: String = "{}",
    ) {
        val editor = diskCache.openEditor(key) ?: error("Failed to open metadata DiskCache editor for $key")
        try {
            diskCache.fileSystem.write(editor.metadata) {
                writeUtf8(metadataText)
            }
            diskCache.fileSystem.write(editor.data) {
                write(bytes)
            }
            editor.commit()
        } catch (t: Throwable) {
            runCatching { editor.abort() }
            throw t
        }
    }

    private fun hasDiskEntry(diskCache: DiskCache, key: String): Boolean =
        diskCache.openSnapshot(key)?.use { true } ?: false

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.split('&').mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx < 0) {
                null
            } else {
                URLDecoder.decode(pair.substring(0, idx), Charsets.UTF_8) to
                    URLDecoder.decode(pair.substring(idx + 1), Charsets.UTF_8)
            }
        }.toMap()
    }

    @Test
    fun `series grouping other cache breakdown and granular deletions work cleanly`() = runBlocking<Unit> {
        ImageUrls.install { it }
        val tempDir = Files.createTempDirectory("fana-cache-mgr-1")
        val dataDir = tempDir.resolve("data").toFile().apply { mkdirs() }
        val cacheDir = tempDir.resolve("cache").toFile().apply { mkdirs() }
        val nowMs = AtomicLong(1_000L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val httpClient = createClient()
        val imageDiskCache = DiskCache.Builder()
            .directory(File(cacheDir, "images-v1").absolutePath.toPath())
            .maxSizeBytes(8L * 1024L * 1024L)
            .build()
        val metadataDiskCache = DiskCache.Builder()
            .directory(File(cacheDir, "metadata-v1").absolutePath.toPath())
            .maxSizeBytes(4L * 1024L * 1024L)
            .build()

        val historyStore = ReadingHistory(tempDir.resolve("test-history.db").toString())
        try {
            lateinit var repository: MangaRepository
            val cacheManager = CacheManager(
                bridge = createLocalStorageBridge(dataDir.absolutePath, cacheDir.absolutePath),
                manifestStore = historyStore,
                scope = scope,
                imageDiskCacheProvider = { imageDiskCache },
                memoryCacheProvider = { null },
                metadataDiskCacheProvider = { metadataDiskCache },
                repositoryProvider = { repository },
                httpClient = httpClient,
                clockMs = { nowMs.get() },
            )
            val api = MangaApi(httpClient, Url("http://127.0.0.1:1/"))
            repository = MangaRepository(
                api = api,
                metadataDiskCache = metadataDiskCache,
                scope = scope,
                clockMs = { nowMs.get() },
            )

            val a1p0Key = "https://img.example/a-ch1-p0.png"
            val a1p1Key = "https://img.example/a-ch1-p1.png"
            val a2p0Key = "https://img.example/a-ch2-p0.png"
            val b1p0Key = "https://img.example/b-ch1-p0.png"
            val b1p1Key = "https://img.example/b-ch1-p1.png"
            val otherCoverKey = "https://img.example/other-cover.png"
            val otherMetaKey = "http://127.0.0.1:1/sources/src1/latest?page=1"

            writeImageDiskEntry(imageDiskCache, a1p0Key, ByteArray(100) { 1 })
            writeImageDiskEntry(imageDiskCache, a1p1Key, ByteArray(120) { 2 })
            writeImageDiskEntry(imageDiskCache, a2p0Key, ByteArray(140) { 3 })
            writeImageDiskEntry(imageDiskCache, b1p0Key, ByteArray(160) { 4 })
            writeImageDiskEntry(imageDiskCache, b1p1Key, ByteArray(180) { 5 })
            writeImageDiskEntry(imageDiskCache, otherCoverKey, ByteArray(200) { 6 })
            val metaDataBytes = ByteArray(220) { 7 }
            val metaHeader = "{\"storedAtMs\":1000}"
            writeMetadataDiskEntry(metadataDiskCache, otherMetaKey, metaDataBytes, metaHeader)
            val metaTotalBytes = metaDataBytes.size.toLong() + metaHeader.encodeToByteArray().size.toLong()

            // Record page 1 before page 0 in ch-a1 to verify sorted page order.
            nowMs.set(1_000L)
            cacheManager.recordReaderPageCached(
                sourceId = "src1",
                mangaId = "manga-a",
                mangaTitle = "Alpha Series",
                coverUrl = "",
                chapterId = "ch-a1",
                chapterTitle = "Chapter 1",
                chapterNumber = 1.0,
                totalPages = 2,
                pageIndex = 1,
                url = a1p1Key,
                diskKey = a1p1Key,
                bytes = 120L,
                widthPx = 800,
                heightPx = 1200,
            )
            nowMs.set(1_100L)
            cacheManager.recordReaderPageCached(
                sourceId = "src1",
                mangaId = "manga-a",
                mangaTitle = "Alpha Series",
                coverUrl = "",
                chapterId = "ch-a1",
                chapterTitle = "Chapter 1",
                chapterNumber = 1.0,
                totalPages = 2,
                pageIndex = 0,
                url = a1p0Key,
                diskKey = a1p0Key,
                bytes = 100L,
                widthPx = 800,
                heightPx = 1200,
            )
            nowMs.set(1_200L)
            cacheManager.recordReaderPageCached(
                sourceId = "src1",
                mangaId = "manga-a",
                mangaTitle = "Alpha Series",
                coverUrl = "",
                chapterId = "ch-a2",
                chapterTitle = "Chapter 2",
                chapterNumber = 2.0,
                totalPages = 1,
                pageIndex = 0,
                url = a2p0Key,
                diskKey = a2p0Key,
                bytes = 140L,
                widthPx = 800,
                heightPx = 1200,
            )
            nowMs.set(1_300L)
            cacheManager.recordReaderPageCached(
                sourceId = "src1",
                mangaId = "manga-b",
                mangaTitle = "Beta Series",
                coverUrl = "",
                chapterId = "ch-b1",
                chapterTitle = "Chapter 1",
                chapterNumber = 1.0,
                totalPages = 2,
                pageIndex = 0,
                url = b1p0Key,
                diskKey = b1p0Key,
                bytes = 160L,
                widthPx = 800,
                heightPx = 1200,
            )
            nowMs.set(1_400L)
            cacheManager.recordReaderPageCached(
                sourceId = "src1",
                mangaId = "manga-b",
                mangaTitle = "Beta Series",
                coverUrl = "",
                chapterId = "ch-b1",
                chapterTitle = "Chapter 1",
                chapterNumber = 1.0,
                totalPages = 2,
                pageIndex = 1,
                url = b1p1Key,
                diskKey = b1p1Key,
                bytes = 180L,
                widthPx = 800,
                heightPx = 1200,
            )
            nowMs.set(1_500L)
            cacheManager.recordOtherImageCached(
                url = otherCoverKey,
                diskKey = otherCoverKey,
                bytes = 200L,
                category = OtherCacheCategory.COVER,
                label = "Browse Cover",
            )
            nowMs.set(1_600L)
            cacheManager.recordMetadataCached(
                key = otherMetaKey,
                bytes = metaTotalBytes,
                label = "/sources/src1/latest",
            )

            val initial = cacheManager.inspectSnapshot(10L * 1024L * 1024L)
            assertEquals(initial.totalBytes, cacheManager.totalCacheBytes())
            assertEquals(2, initial.seriesGroups.size)

            val seriesA = initial.seriesGroups.first { it.mangaId == "manga-a" }
            assertEquals(listOf("ch-a2", "ch-a1"), seriesA.chapters.map { it.chapterId })
            val chA1 = seriesA.chapters.first { it.chapterId == "ch-a1" }
            assertEquals(listOf(0, 1), chA1.images.map { it.pageIndex })

            val seriesB = initial.seriesGroups.first { it.mangaId == "manga-b" }
            assertEquals(listOf("ch-b1"), seriesB.chapters.map { it.chapterId })
            assertEquals(listOf(0, 1), seriesB.chapters.single().images.map { it.pageIndex })

            val coverEntry = initial.otherEntries.firstOrNull {
                it.category == OtherCacheCategory.COVER && it.key == otherCoverKey
            }
            val metaEntry = initial.otherEntries.firstOrNull {
                it.category == OtherCacheCategory.METADATA && it.key == otherMetaKey
            }
            assertNotNull(coverEntry)
            assertNotNull(metaEntry)
            assertEquals(200L, coverEntry.bytes)
            assertEquals(metaTotalBytes, metaEntry.bytes)

            // 1. Delete single page image
            cacheManager.deleteCachedImage("src1", "manga-a", "ch-a1", chA1.images.first { it.pageIndex == 0 })
            assertFalse(hasDiskEntry(imageDiskCache, a1p0Key))
            assertTrue(hasDiskEntry(imageDiskCache, a1p1Key))
            val afterImageDelete = cacheManager.inspectSnapshot(10L * 1024L * 1024L)
            val remainingChA1 = afterImageDelete.seriesGroups
                .first { it.mangaId == "manga-a" }
                .chapters.first { it.chapterId == "ch-a1" }
            assertEquals(listOf(1), remainingChA1.images.map { it.pageIndex })

            // 2. Delete chapter
            cacheManager.deleteCachedChapter("src1", "manga-a", "ch-a1")
            assertFalse(hasDiskEntry(imageDiskCache, a1p1Key))
            val afterChapterDelete = cacheManager.inspectSnapshot(10L * 1024L * 1024L)
            assertEquals(
                listOf("ch-a2"),
                afterChapterDelete.seriesGroups.first { it.mangaId == "manga-a" }.chapters.map { it.chapterId },
            )

            // 3. Delete other entries (COVER + METADATA)
            cacheManager.deleteOtherEntry(coverEntry)
            cacheManager.deleteOtherEntry(metaEntry)
            assertFalse(hasDiskEntry(imageDiskCache, otherCoverKey))
            assertFalse(hasDiskEntry(metadataDiskCache, otherMetaKey))
            val afterOtherDelete = cacheManager.inspectSnapshot(10L * 1024L * 1024L)
            assertTrue(afterOtherDelete.otherEntries.none { it.key == otherCoverKey || it.key == otherMetaKey })

            // 4. Delete entire series B
            cacheManager.deleteCachedSeries("src1", "manga-b")
            assertFalse(hasDiskEntry(imageDiskCache, b1p0Key))
            assertFalse(hasDiskEntry(imageDiskCache, b1p1Key))
            val afterSeriesDelete = cacheManager.inspectSnapshot(10L * 1024L * 1024L)
            assertEquals(listOf("manga-a"), afterSeriesDelete.seriesGroups.map { it.mangaId })
        } finally {
            historyStore.close()
            scope.cancel()
            httpClient.close()
            imageDiskCache.shutdown()
            metadataDiskCache.shutdown()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `enforceAutoCacheBudget evicts least-recently-cached rows first and preserves local chapters`() = runBlocking<Unit> {
        ImageUrls.install { it }
        val tempDir = Files.createTempDirectory("fana-cache-mgr-2")
        val dataDir = tempDir.resolve("data").toFile().apply { mkdirs() }
        val cacheDir = tempDir.resolve("cache").toFile().apply { mkdirs() }
        val nowMs = AtomicLong(1_000L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val httpClient = createClient()
        val imageDiskCache = DiskCache.Builder()
            .directory(File(cacheDir, "images-v1").absolutePath.toPath())
            .maxSizeBytes(8L * 1024L * 1024L)
            .build()
        val metadataDiskCache = DiskCache.Builder()
            .directory(File(cacheDir, "metadata-v1").absolutePath.toPath())
            .maxSizeBytes(4L * 1024L * 1024L)
            .build()

        val localPageBytes = ByteArray(1024) { 42 }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var port = 0
        server.createContext("/") { ex ->
            val path = ex.requestURI.rawPath
            when (path) {
                "/sources/src1/pages" -> {
                    val body = """{"id":"ch-local","pages":["http://127.0.0.1:$port/local/0.png"]}""".toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                "/local/0.png" -> {
                    ex.sendResponseHeaders(200, localPageBytes.size.toLong())
                    ex.responseBody.use { it.write(localPageBytes) }
                }
                else -> ex.sendResponseHeaders(404, -1)
            }
            ex.close()
        }
        server.start()
        port = server.address.port

        val historyStore = ReadingHistory(tempDir.resolve("test-history.db").toString())
        try {
            lateinit var repository: MangaRepository
            val cacheManager = CacheManager(
                bridge = createLocalStorageBridge(dataDir.absolutePath, cacheDir.absolutePath),
                manifestStore = historyStore,
                scope = scope,
                imageDiskCacheProvider = { imageDiskCache },
                memoryCacheProvider = { null },
                metadataDiskCacheProvider = { metadataDiskCache },
                repositoryProvider = { repository },
                httpClient = httpClient,
                clockMs = { nowMs.get() },
            )
            val api = MangaApi(httpClient, Url("http://127.0.0.1:$port/"))
            repository = MangaRepository(
                api = api,
                metadataDiskCache = metadataDiskCache,
                scope = scope,
                shouldDiskCache = { false },
                localChapterPages = { s, m, c -> cacheManager.readLocalChapterPages(s, m, c) },
                clockMs = { nowMs.get() },
            )

            val pageSize = 4096L
            val auto0Key = "https://img.example/fifo-0.png"
            val auto1Key = "https://img.example/fifo-1.png"
            val auto2Key = "https://img.example/fifo-2.png"
            writeImageDiskEntry(imageDiskCache, auto0Key, ByteArray(pageSize.toInt()) { 1 })
            writeImageDiskEntry(imageDiskCache, auto1Key, ByteArray(pageSize.toInt()) { 2 })
            writeImageDiskEntry(imageDiskCache, auto2Key, ByteArray(pageSize.toInt()) { 3 })

            nowMs.set(1_000L)
            cacheManager.recordReaderPageCached(
                sourceId = "src1",
                mangaId = "manga-auto",
                mangaTitle = "Auto Manga",
                coverUrl = "",
                chapterId = "ch-auto",
                chapterTitle = "Auto Ch",
                chapterNumber = 1.0,
                totalPages = 3,
                pageIndex = 0,
                url = auto0Key,
                diskKey = auto0Key,
                bytes = pageSize,
                widthPx = 600,
                heightPx = 900,
            )
            nowMs.set(2_000L)
            cacheManager.recordReaderPageCached(
                sourceId = "src1",
                mangaId = "manga-auto",
                mangaTitle = "Auto Manga",
                coverUrl = "",
                chapterId = "ch-auto",
                chapterTitle = "Auto Ch",
                chapterNumber = 1.0,
                totalPages = 3,
                pageIndex = 1,
                url = auto1Key,
                diskKey = auto1Key,
                bytes = pageSize,
                widthPx = 600,
                heightPx = 900,
            )
            nowMs.set(3_000L)
            cacheManager.recordReaderPageCached(
                sourceId = "src1",
                mangaId = "manga-auto",
                mangaTitle = "Auto Manga",
                coverUrl = "",
                chapterId = "ch-auto",
                chapterTitle = "Auto Ch",
                chapterNumber = 1.0,
                totalPages = 3,
                pageIndex = 2,
                url = auto2Key,
                diskKey = auto2Key,
                bytes = pageSize,
                widthPx = 600,
                heightPx = 900,
            )

            // Re-reading page 0 at t = 4000 refreshes its last-access time (LRU), replacing the stale 1000.
            nowMs.set(4_000L)
            cacheManager.recordReaderPageCached(
                sourceId = "src1",
                mangaId = "manga-auto",
                mangaTitle = "Auto Manga",
                coverUrl = "",
                chapterId = "ch-auto",
                chapterTitle = "Auto Ch",
                chapterNumber = 1.0,
                totalPages = 3,
                pageIndex = 0,
                url = auto0Key,
                diskKey = auto0Key,
                bytes = pageSize,
                widthPx = 600,
                heightPx = 900,
            )

            val localMangaKey = MangaKey("src1", "manga-local")
            cacheManager.enqueueLocalChapter(
                mangaKey = localMangaKey,
                mangaTitle = "Local Manga",
                coverUrl = "",
                chapter = Chapter(
                    id = "ch-local",
                    title = "Local Ch",
                    number = 1.0,
                    date = "",
                    ago = "",
                ),
            )
            awaitCondition("local chapter download finishes") {
                cacheManager.localCompletedChapters.value[localMangaKey]?.get("ch-local")?.isCompleted == true
            }

            val snap = cacheManager.inspectSnapshot(Long.MAX_VALUE)
            assertTrue(
                snap.seriesGroups
                    .firstOrNull { it.mangaId == "manga-local" }
                    ?.chapters
                    ?.any { it.chapterId == "ch-local" && it.isLocalComplete } == true,
            )
            // LRU-by-last-access: the re-read bumped page 0 to t = 4000, so it is the newest auto row
            // while page 1 (t=2000) is now the least recently cached one.
            val autoImages = snap.seriesGroups
                .first { it.mangaId == "manga-auto" }
                .chapters.single()
                .images
            assertEquals(listOf(4_000L, 2_000L, 3_000L), autoImages.map { it.cachedAtMs })

            cacheManager.enforceAutoCacheBudget(maxBytes = 2L * pageSize)

            // Eviction order is auto1 (t=2000), auto2 (t=3000), auto0 (t=4000): the least-recently-cached
            // row goes first, so the re-read page 0 outlives the untouched older page 1.
            assertFalse(hasDiskEntry(imageDiskCache, auto1Key))
            assertTrue(hasDiskEntry(imageDiskCache, auto0Key))
            assertTrue(hasDiskEntry(imageDiskCache, auto2Key))

            // Budget guarantee, independent of which row went: only surviving auto pages count against it.
            val afterEvict = cacheManager.inspectSnapshot(Long.MAX_VALUE)
            assertEquals(2L * pageSize, afterEvict.autoImageBytes)

            val untrackedKey = "https://img.example/untracked.png"
            writeImageDiskEntry(imageDiskCache, untrackedKey, ByteArray((3L * pageSize).toInt()))
            cacheManager.enforceAutoCacheBudget(maxBytes = 2L * pageSize)
            assertTrue(imageDiskCache.size <= 2L * pageSize)
            assertFalse(hasDiskEntry(imageDiskCache, untrackedKey))

            val localPages = cacheManager.readLocalChapterPages("src1", "manga-local", "ch-local")
            assertNotNull(localPages)
            assertEquals(1, localPages.pages.size)
            val localPath = cacheManager.resolveLocalPagePath("src1", "manga-local", "ch-local", 0)
            assertNotNull(localPath)
            assertContentEquals(localPageBytes, File(localPath).readBytes())
            assertTrue(cacheManager.localCompletedChapters.value[localMangaKey]?.get("ch-local")?.isCompleted == true)
        } finally {
            historyStore.close()
            server.stop(0)
            scope.cancel()
            httpClient.close()
            imageDiskCache.shutdown()
            metadataDiskCache.shutdown()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `local chapter download reuses disk cache reads offline and survives clearAutoCachesOnly`() = runBlocking<Unit> {
        ImageUrls.install { it }
        val tempDir = Files.createTempDirectory("fana-cache-mgr-3")
        val dataDir = tempDir.resolve("data").toFile().apply { mkdirs() }
        val cacheDir = tempDir.resolve("cache").toFile().apply { mkdirs() }
        val nowMs = AtomicLong(10_000L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val httpClient = createClient()
        val imageDiskCache = DiskCache.Builder()
            .directory(File(cacheDir, "images-v1").absolutePath.toPath())
            .maxSizeBytes(8L * 1024L * 1024L)
            .build()
        val metadataDiskCache = DiskCache.Builder()
            .directory(File(cacheDir, "metadata-v1").absolutePath.toPath())
            .maxSizeBytes(4L * 1024L * 1024L)
            .build()

        val page0Bytes = "cached-page-0-bytes".encodeToByteArray()
        val page1Bytes = "network-page-1-bytes".encodeToByteArray()
        val page2Bytes = "network-page-2-bytes".encodeToByteArray()
        val requestedPaths = Collections.synchronizedList(mutableListOf<String>())
        var serverRunning = true

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var port = 0
        server.createContext("/") { ex ->
            val path = ex.requestURI.rawPath
            val query = parseQuery(ex.requestURI.rawQuery)
            requestedPaths.add(path)
            when (path) {
                "/sources/src1/pages" -> {
                    val chId = query["id"].orEmpty()
                    val body = when (chId) {
                        "ch1" -> """{"id":"ch1","pages":["http://127.0.0.1:$port/img/0.png","http://127.0.0.1:$port/img/1.png"]}"""
                        "ch2" -> """{"id":"ch2","pages":["http://127.0.0.1:$port/img/2.png"]}"""
                        else -> """{"id":"$chId","pages":[]}"""
                    }.toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                "/img/0.png" -> {
                    ex.sendResponseHeaders(200, page0Bytes.size.toLong())
                    ex.responseBody.use { it.write(page0Bytes) }
                }
                "/img/1.png" -> {
                    ex.sendResponseHeaders(200, page1Bytes.size.toLong())
                    ex.responseBody.use { it.write(page1Bytes) }
                }
                "/img/2.png" -> {
                    ex.sendResponseHeaders(200, page2Bytes.size.toLong())
                    ex.responseBody.use { it.write(page2Bytes) }
                }
                else -> ex.sendResponseHeaders(404, -1)
            }
            ex.close()
        }
        server.start()
        port = server.address.port

        val historyStore = ReadingHistory(tempDir.resolve("test-history.db").toString())
        val downloadedManifests = Collections.synchronizedList(mutableListOf<LocalChapterManifest>())
        try {
            lateinit var repository: MangaRepository
            val cacheManager = CacheManager(
                bridge = createLocalStorageBridge(dataDir.absolutePath, cacheDir.absolutePath),
                manifestStore = historyStore,
                scope = scope,
                imageDiskCacheProvider = { imageDiskCache },
                memoryCacheProvider = { null },
                metadataDiskCacheProvider = { metadataDiskCache },
                repositoryProvider = { repository },
                httpClient = httpClient,
                clockMs = { nowMs.get() },
                onChapterDownloaded = { downloadedManifests += it },
            )
            val api = MangaApi(httpClient, Url("http://127.0.0.1:$port/"))
            repository = MangaRepository(
                api = api,
                metadataDiskCache = metadataDiskCache,
                scope = scope,
                localChapterPages = { s, m, c -> cacheManager.readLocalChapterPages(s, m, c) },
                onDiskEntryWritten = { key, bytes, label ->
                    cacheManager.recordMetadataCached(key = key, bytes = bytes, label = label)
                },
                onDiskEntryRemoved = { key ->
                    cacheManager.removeMetadataRecord(key)
                },
                clockMs = { nowMs.get() },
            )

            val page0Url = "http://127.0.0.1:$port/img/0.png"
            val page1Url = "http://127.0.0.1:$port/img/1.png"
            writeImageDiskEntry(imageDiskCache, page0Url, page0Bytes)

            val mangaKey = MangaKey("src1", "manga1")
            val ch1 = Chapter(
                id = "ch1",
                title = "Chapter 1",
                number = 1.0,
                date = "",
                ago = "",
            )
            val ch2 = Chapter(
                id = "ch2",
                title = "Chapter 2",
                number = 2.0,
                date = "",
                ago = "",
            )
            cacheManager.enqueueLocalChapter(
                mangaKey = mangaKey,
                mangaTitle = "Offline Manga",
                coverUrl = "",
                chapter = ch1,
            )
            awaitCondition("ch1 local download completes") {
                cacheManager.localCompletedChapters.value[mangaKey]?.get("ch1")?.isCompleted == true
            }
            awaitCondition("ch1 download reported to history") { downloadedManifests.isNotEmpty() }
            assertEquals("ch1", downloadedManifests.first().chapterId)
            assertEquals("Offline Manga", downloadedManifests.first().mangaTitle)
            assertEquals(2, downloadedManifests.first().totalPages)
            assertTrue(cacheManager.downloadProgress.value.isEmpty())

            assertTrue("/sources/src1/pages" in requestedPaths)
            assertTrue("/img/1.png" in requestedPaths)
            assertFalse("/img/0.png" in requestedPaths)

            // Download a second chapter so clearLocalChaptersOnly can also be verified after deleteLocalChapter.
            cacheManager.enqueueLocalChapter(
                mangaKey = mangaKey,
                mangaTitle = "Offline Manga",
                coverUrl = "",
                chapter = ch2,
            )
            awaitCondition("ch2 local download completes") {
                cacheManager.localCompletedChapters.value[mangaKey]?.get("ch2")?.isCompleted == true
            }
            server.stop(0)
            serverRunning = false

            val offlinePages = cacheManager.readLocalChapterPages("src1", "manga1", "ch1")
            assertEquals(ChapterPages(id = "ch1", pages = listOf(page0Url, page1Url)), offlinePages)
            assertEquals(offlinePages, repository.pages("src1", "manga1", "ch1").value)

            val path0 = cacheManager.resolveLocalPagePath("src1", "manga1", "ch1", 0)
            val path1 = cacheManager.resolveLocalPagePath("src1", "manga1", "ch1", 1)
            assertNotNull(path0)
            assertNotNull(path1)
            assertTrue(File(path0).exists())
            assertTrue(File(path1).exists())
            assertContentEquals(page0Bytes, File(path0).readBytes())
            assertContentEquals(page1Bytes, File(path1).readBytes())

            val details = MangaDetails(
                id = "manga1",
                title = "Offline Manga",
                cover = "https://img.example/cover.png",
                sourceId = "src1",
                description = "Saved offline",
                authors = listOf("Author"),
                status = "ongoing",
                genres = listOf("Action"),
                chapters = listOf(ch1, ch2),
            )
            cacheManager.syncSeriesManifest("src1", details)
            assertEquals(details, cacheManager.readOfflineSeriesDetails("src1", "manga1"))

            assertTrue(imageDiskCache.size > 0L)
            assertTrue(metadataDiskCache.size > 0L)

            cacheManager.clearAutoCachesOnly()

            assertFalse(hasDiskEntry(imageDiskCache, page0Url))
            assertEquals(0L, imageDiskCache.size)
            assertEquals(0L, metadataDiskCache.size)

            // Local chapter & offline series details remain intact after clearAutoCachesOnly.
            assertEquals(offlinePages, cacheManager.readLocalChapterPages("src1", "manga1", "ch1"))
            assertContentEquals(page0Bytes, File(path0).readBytes())
            assertContentEquals(page1Bytes, File(path1).readBytes())
            assertTrue(cacheManager.localCompletedChapters.value[mangaKey]?.get("ch1")?.isCompleted == true)
            assertEquals(details, cacheManager.readOfflineSeriesDetails("src1", "manga1"))

            // Delete ch1 cleanly
            cacheManager.deleteLocalChapter(mangaKey, "ch1")
            assertNull(cacheManager.readLocalChapterPages("src1", "manga1", "ch1"))
            assertNull(cacheManager.resolveLocalPagePath("src1", "manga1", "ch1", 0))
            assertNull(cacheManager.resolveLocalPagePath("src1", "manga1", "ch1", 1))
            assertNull(cacheManager.localCompletedChapters.value[mangaKey]?.get("ch1"))
            assertFalse(File(path0).exists())
            assertFalse(File(path1).exists())

            // ch2 still exists until clearLocalChaptersOnly wipes all remaining local chapters.
            assertNotNull(cacheManager.readLocalChapterPages("src1", "manga1", "ch2"))
            cacheManager.clearLocalChaptersOnly()
            assertNull(cacheManager.readLocalChapterPages("src1", "manga1", "ch2"))
            assertNull(cacheManager.resolveLocalPagePath("src1", "manga1", "ch2", 0))
            assertTrue(cacheManager.localCompletedChapters.value.isEmpty())
            assertNull(cacheManager.readOfflineSeriesDetails("src1", "manga1"))
        } finally {
            historyStore.close()
            if (serverRunning) server.stop(0)
            scope.cancel()
            httpClient.close()
            imageDiskCache.shutdown()
            metadataDiskCache.shutdown()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `reloading chapter pages rewrites urls deletes stale blobs and prunes excess local files`() = runBlocking<Unit> {
        ImageUrls.install { it }
        val tempDir = Files.createTempDirectory("fana-cache-mgr-4")
        val dataDir = tempDir.resolve("data").toFile().apply { mkdirs() }
        val cacheDir = tempDir.resolve("cache").toFile().apply { mkdirs() }
        val nowMs = AtomicLong(20_000L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val httpClient = createClient()
        val imageDiskCache = DiskCache.Builder()
            .directory(File(cacheDir, "images-v1").absolutePath.toPath())
            .maxSizeBytes(8L * 1024L * 1024L)
            .build()
        val metadataDiskCache = DiskCache.Builder()
            .directory(File(cacheDir, "metadata-v1").absolutePath.toPath())
            .maxSizeBytes(4L * 1024L * 1024L)
            .build()

        val p0Bytes = "reload-page-0".encodeToByteArray()
        val p1Bytes = "reload-page-1".encodeToByteArray()
        val p2Bytes = "reload-page-2".encodeToByteArray()
        var serverRunning = true
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var port = 0
        server.createContext("/") { ex ->
            val path = ex.requestURI.rawPath
            val query = parseQuery(ex.requestURI.rawQuery)
            when (path) {
                "/sources/src1/pages" -> {
                    val chId = query["id"].orEmpty()
                    val body = when (chId) {
                        "ch1" -> """{"id":"ch1","pages":["http://127.0.0.1:$port/img/p0.png","http://127.0.0.1:$port/img/p1.png","http://127.0.0.1:$port/img/p2.png"]}"""
                        else -> """{"id":"$chId","pages":[]}"""
                    }.toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                "/img/p0.png" -> {
                    ex.sendResponseHeaders(200, p0Bytes.size.toLong())
                    ex.responseBody.use { it.write(p0Bytes) }
                }
                "/img/p1.png" -> {
                    ex.sendResponseHeaders(200, p1Bytes.size.toLong())
                    ex.responseBody.use { it.write(p1Bytes) }
                }
                "/img/p2.png" -> {
                    ex.sendResponseHeaders(200, p2Bytes.size.toLong())
                    ex.responseBody.use { it.write(p2Bytes) }
                }
                else -> ex.sendResponseHeaders(404, -1)
            }
            ex.close()
        }
        server.start()
        port = server.address.port

        val historyStore = ReadingHistory(tempDir.resolve("test-history.db").toString())
        try {
            lateinit var repository: MangaRepository
            val cacheManager = CacheManager(
                bridge = createLocalStorageBridge(dataDir.absolutePath, cacheDir.absolutePath),
                manifestStore = historyStore,
                scope = scope,
                imageDiskCacheProvider = { imageDiskCache },
                memoryCacheProvider = { null },
                metadataDiskCacheProvider = { metadataDiskCache },
                repositoryProvider = { repository },
                httpClient = httpClient,
                clockMs = { nowMs.get() },
            )
            val api = MangaApi(httpClient, Url("http://127.0.0.1:$port/"))
            repository = MangaRepository(
                api = api,
                metadataDiskCache = metadataDiskCache,
                scope = scope,
                localChapterPages = { s, m, c -> cacheManager.readLocalChapterPages(s, m, c) },
                onDiskEntryWritten = { key, bytes, label ->
                    cacheManager.recordMetadataCached(key = key, bytes = bytes, label = label)
                },
                onDiskEntryRemoved = { key ->
                    cacheManager.removeMetadataRecord(key)
                },
                clockMs = { nowMs.get() },
            )

            val mangaKey = MangaKey("src1", "manga1")
            cacheManager.enqueueLocalChapter(
                mangaKey = mangaKey,
                mangaTitle = "Reload Manga",
                coverUrl = "",
                chapter = Chapter(
                    id = "ch1",
                    title = "Chapter 1",
                    number = 1.0,
                    date = "",
                    ago = "",
                ),
            )
            awaitCondition("ch1 3-page local download completes") {
                cacheManager.localCompletedChapters.value[mangaKey]?.get("ch1")?.isCompleted == true
            }

            val path0 = cacheManager.resolveLocalPagePath("src1", "manga1", "ch1", 0)
            val path1 = cacheManager.resolveLocalPagePath("src1", "manga1", "ch1", 1)
            val path2 = cacheManager.resolveLocalPagePath("src1", "manga1", "ch1", 2)
            assertNotNull(path0)
            assertNotNull(path1)
            assertNotNull(path2)
            assertTrue(path0.endsWith("0000.img") && File(path0).exists())
            assertTrue(path1.endsWith("0001.img") && File(path1).exists())
            assertTrue(path2.endsWith("0002.img") && File(path2).exists())

            val oldUrl = "http://127.0.0.1:$port/img/ch2-old.png"
            val oldBytes = "ch2-old-bytes".encodeToByteArray()
            writeImageDiskEntry(imageDiskCache, oldUrl, oldBytes)
            assertTrue(hasDiskEntry(imageDiskCache, oldUrl))
            cacheManager.recordReaderPageCached(
                sourceId = "src1",
                mangaId = "manga1",
                mangaTitle = "Reload Manga",
                coverUrl = "",
                chapterId = "ch2",
                chapterTitle = "Chapter 2",
                chapterNumber = 2.0,
                totalPages = 1,
                pageIndex = 0,
                url = oldUrl,
                diskKey = oldUrl,
                bytes = oldBytes.size.toLong(),
                widthPx = 600,
                heightPx = 900,
            )

            server.stop(0)
            serverRunning = false

            val p0New = "http://127.0.0.1:$port/img/p0-new.png"
            val p1Same = "http://127.0.0.1:$port/img/p1.png"
            val newUrl = "http://127.0.0.1:$port/img/ch2-new.png"
            nowMs.set(21_000L)
            cacheManager.syncChapterManifest(
                sourceId = "src1",
                mangaId = "manga1",
                chapterId = "ch1",
                chapterTitle = "Chapter 1",
                chapterNumber = 1.0,
                pageUrls = listOf(p0New, p1Same),
            )
            cacheManager.syncChapterManifest(
                sourceId = "src1",
                mangaId = "manga1",
                chapterId = "ch2",
                chapterTitle = "Chapter 2",
                chapterNumber = 2.0,
                pageUrls = listOf(newUrl),
            )

            assertFalse(File(path0).exists())
            assertTrue(File(path1).exists())
            assertFalse(File(path2).exists())

            val ch1Manifest = historyStore.getChapterManifest("src1", "ch1")
            assertNotNull(ch1Manifest)
            assertEquals(2, ch1Manifest.pageCount)
            assertEquals(listOf(p0New, p1Same), ch1Manifest.pageUrls)

            assertFalse(hasDiskEntry(imageDiskCache, oldUrl))
            val ch2Manifest = historyStore.getChapterManifest("src1", "ch2")
            assertNotNull(ch2Manifest)
            assertEquals(1, ch2Manifest.pageCount)
            assertEquals(listOf(newUrl), ch2Manifest.pageUrls)
        } finally {
            historyStore.close()
            if (serverRunning) server.stop(0)
            scope.cancel()
            httpClient.close()
            imageDiskCache.shutdown()
            metadataDiskCache.shutdown()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `clearAutoCachesOnly keeps history bound manifests while pruneDanglingData removes orphans`() = runBlocking<Unit> {
        ImageUrls.install { it }
        val tempDir = Files.createTempDirectory("fana-cache-mgr-5")
        val dataDir = tempDir.resolve("data").toFile().apply { mkdirs() }
        val cacheDir = tempDir.resolve("cache").toFile().apply { mkdirs() }
        val nowMs = AtomicLong(30_000L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val httpClient = createClient()
        val imageDiskCache = DiskCache.Builder()
            .directory(File(cacheDir, "images-v1").absolutePath.toPath())
            .maxSizeBytes(8L * 1024L * 1024L)
            .build()
        val metadataDiskCache = DiskCache.Builder()
            .directory(File(cacheDir, "metadata-v1").absolutePath.toPath())
            .maxSizeBytes(4L * 1024L * 1024L)
            .build()

        val historyStore = ReadingHistory(tempDir.resolve("test-history.db").toString())
        try {
            lateinit var repository: MangaRepository
            val cacheManager = CacheManager(
                bridge = createLocalStorageBridge(dataDir.absolutePath, cacheDir.absolutePath),
                manifestStore = historyStore,
                scope = scope,
                imageDiskCacheProvider = { imageDiskCache },
                memoryCacheProvider = { null },
                metadataDiskCacheProvider = { metadataDiskCache },
                repositoryProvider = { repository },
                httpClient = httpClient,
                clockMs = { nowMs.get() },
            )
            val api = MangaApi(httpClient, Url("http://127.0.0.1:1/"))
            repository = MangaRepository(
                api = api,
                metadataDiskCache = metadataDiskCache,
                scope = scope,
                localChapterPages = { s, m, c -> cacheManager.readLocalChapterPages(s, m, c) },
                onDiskEntryWritten = { key, bytes, label ->
                    cacheManager.recordMetadataCached(key = key, bytes = bytes, label = label)
                },
                onDiskEntryRemoved = { key ->
                    cacheManager.removeMetadataRecord(key)
                },
                clockMs = { nowMs.get() },
            )

            historyStore.upsertCheckpoint(
                HistoryCheckpoint(
                    sourceId = "src1",
                    mangaId = "mHist",
                    chapterId = "chHist",
                    mangaTitle = "History Manga",
                    chapterTitle = "History Ch 1",
                    pageIndex = 1,
                    pageCount = 4,
                    offsetFraction = 0.2f,
                    completed = false,
                    updatedAtMs = nowMs.get(),
                    coverUrl = "https://img.example/hist-cover.png",
                ),
            )
            val histChapter = Chapter(
                id = "chHist",
                title = "History Ch 1",
                number = 1.0,
                date = "",
                ago = "",
            )
            val histDetails = MangaDetails(
                id = "mHist",
                title = "History Manga",
                cover = "https://img.example/hist-cover.png",
                sourceId = "src1",
                description = "Bound to history",
                authors = listOf("Hist Author"),
                status = "completed",
                genres = listOf("Mystery"),
                chapters = listOf(histChapter),
            )
            cacheManager.syncSeriesManifest("src1", histDetails)
            cacheManager.syncChapterManifest(
                sourceId = "src1",
                mangaId = "mHist",
                chapterId = "chHist",
                chapterTitle = histChapter.title,
                chapterNumber = histChapter.number,
                pageUrls = listOf("https://img.example/hist-0.png", "https://img.example/hist-1.png"),
            )

            val orphanChapter = Chapter(
                id = "chOrphan",
                title = "Orphan Ch 1",
                number = 1.0,
                date = "",
                ago = "",
            )
            cacheManager.syncSeriesManifest(
                sourceId = "src1",
                details = MangaDetails(
                    id = "mOrphan",
                    title = "Orphan Manga",
                    cover = "https://img.example/orphan-cover.png",
                    sourceId = "src1",
                    description = "",
                    authors = emptyList(),
                    status = "",
                    genres = emptyList(),
                    chapters = listOf(orphanChapter),
                ),
            )
            cacheManager.syncChapterManifest(
                sourceId = "src1",
                mangaId = "mOrphan",
                chapterId = "chOrphan",
                chapterTitle = orphanChapter.title,
                chapterNumber = orphanChapter.number,
                pageUrls = listOf("https://img.example/orphan-0.png"),
            )

            val legacyCacheIndex = File(dataDir, "cache-index.json").apply {
                writeText("""{"legacy":true}""")
            }
            val orphanTmp = File(dataDir, "local-chapters/src1/mOrphan/orphan.tmp").apply {
                parentFile?.mkdirs()
                writeText("stale-tmp")
            }

            cacheManager.clearAutoCachesOnly()

            assertEquals(histDetails, cacheManager.readOfflineSeriesDetails("src1", "mHist"))
            assertNotNull(historyStore.getChapterManifest("src1", "chHist"))
            assertTrue(legacyCacheIndex.exists())
            assertTrue(orphanTmp.exists())

            cacheManager.pruneDanglingData()

            assertNull(cacheManager.readOfflineSeriesDetails("src1", "mOrphan"))
            assertNull(historyStore.getChapterManifest("src1", "chOrphan"))
            assertFalse(legacyCacheIndex.exists())
            assertFalse(orphanTmp.exists())
            assertNotNull(cacheManager.readOfflineSeriesDetails("src1", "mHist"))
            assertNotNull(historyStore.getChapterManifest("src1", "chHist"))

            historyStore.deleteManga("src1", "mHist")
            assertNull(cacheManager.readOfflineSeriesDetails("src1", "mHist"))
            assertNull(historyStore.getChapterManifest("src1", "chHist"))
        } finally {
            historyStore.close()
            scope.cancel()
            httpClient.close()
            imageDiskCache.shutdown()
            metadataDiskCache.shutdown()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `enforceAutoCacheBudget evicts auto images least-recently-cached first before older API metadata`() = runBlocking<Unit> {
        ImageUrls.install { it }
        val tempDir = Files.createTempDirectory("fana-cache-mgr-tiers")
        val dataDir = tempDir.resolve("data").toFile().apply { mkdirs() }
        val cacheDir = tempDir.resolve("cache").toFile().apply { mkdirs() }
        val nowMs = AtomicLong(1_000L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val httpClient = createClient()
        val imageDiskCache = DiskCache.Builder()
            .directory(File(cacheDir, "images-v1").absolutePath.toPath())
            .maxSizeBytes(8L * 1024L * 1024L)
            .build()
        val metadataDiskCache = DiskCache.Builder()
            .directory(File(cacheDir, "metadata-v1").absolutePath.toPath())
            .maxSizeBytes(4L * 1024L * 1024L)
            .build()
        val historyStore = ReadingHistory(tempDir.resolve("test-history.db").toString())
        try {
            lateinit var repository: MangaRepository
            val cacheManager = CacheManager(
                bridge = createLocalStorageBridge(dataDir.absolutePath, cacheDir.absolutePath),
                manifestStore = historyStore,
                scope = scope,
                imageDiskCacheProvider = { imageDiskCache },
                memoryCacheProvider = { null },
                metadataDiskCacheProvider = { metadataDiskCache },
                repositoryProvider = { repository },
                httpClient = httpClient,
                clockMs = { nowMs.get() },
            )
            val api = MangaApi(httpClient, Url("http://127.0.0.1:1/"))
            repository = MangaRepository(
                api = api,
                metadataDiskCache = metadataDiskCache,
                scope = scope,
                clockMs = { nowMs.get() },
            )

            val metaKey = "http://127.0.0.1:1/sources/src1/manga/m1"
            val metaBytes = ByteArray(1024) { 7 }
            val metaHeader = "{\"storedAtMs\":500}"
            writeMetadataDiskEntry(metadataDiskCache, metaKey, metaBytes, metaHeader)
            val metaSize = metaBytes.size.toLong() + metaHeader.encodeToByteArray().size.toLong()
            nowMs.set(500L)
            cacheManager.recordMetadataCached(key = metaKey, bytes = metaSize, label = "Manga Details")

            val pageSize = 4096L
            val img0Key = "https://img.example/tier-0.png"
            val img1Key = "https://img.example/tier-1.png"
            writeImageDiskEntry(imageDiskCache, img0Key, ByteArray(pageSize.toInt()) { 1 })
            writeImageDiskEntry(imageDiskCache, img1Key, ByteArray(pageSize.toInt()) { 2 })

            nowMs.set(1_000L)
            cacheManager.recordReaderPageCached(
                sourceId = "src1",
                mangaId = "m1",
                mangaTitle = "Tier Manga",
                coverUrl = "",
                chapterId = "ch1",
                chapterTitle = "Ch 1",
                chapterNumber = 1.0,
                totalPages = 2,
                pageIndex = 0,
                url = img0Key,
                diskKey = img0Key,
                bytes = pageSize,
                widthPx = 600,
                heightPx = 900,
            )
            nowMs.set(2_000L)
            cacheManager.recordReaderPageCached(
                sourceId = "src1",
                mangaId = "m1",
                mangaTitle = "Tier Manga",
                coverUrl = "",
                chapterId = "ch1",
                chapterTitle = "Ch 1",
                chapterNumber = 1.0,
                totalPages = 2,
                pageIndex = 1,
                url = img1Key,
                diskKey = img1Key,
                bytes = pageSize,
                widthPx = 600,
                heightPx = 900,
            )

            // Page 0 is read again at t = 3000, refreshing its last-access time: LRU order becomes
            // img1 (t=2000) then img0 (t=3000), even though img0 was first cached before img1.
            nowMs.set(3_000L)
            cacheManager.recordReaderPageCached(
                sourceId = "src1",
                mangaId = "m1",
                mangaTitle = "Tier Manga",
                coverUrl = "",
                chapterId = "ch1",
                chapterTitle = "Ch 1",
                chapterNumber = 1.0,
                totalPages = 2,
                pageIndex = 0,
                url = img0Key,
                diskKey = img0Key,
                bytes = pageSize,
                widthPx = 600,
                heightPx = 900,
            )

            // Budget fits 1 image + the older API metadata entry: the least-recently-cached image
            // (img1, t=2000) evicts before the older metadata record (t=500) and before re-read img0.
            cacheManager.enforceAutoCacheBudget(maxBytes = pageSize + metaSize)
            assertFalse(hasDiskEntry(imageDiskCache, img1Key))
            assertTrue(hasDiskEntry(imageDiskCache, img0Key))
            assertTrue(hasDiskEntry(metadataDiskCache, metaKey))

            // Budget guarantee: surviving auto images plus metadata still fit maxBytes.
            val afterFirstPass = cacheManager.inspectSnapshot(Long.MAX_VALUE)
            assertEquals(pageSize + metaSize, afterFirstPass.autoImageBytes + afterFirstPass.metadataBytes)

            // Tightening budget below metadata size forces img0 out first, then metadata.
            cacheManager.enforceAutoCacheBudget(maxBytes = 512L)
            assertFalse(hasDiskEntry(imageDiskCache, img0Key))
            assertFalse(hasDiskEntry(metadataDiskCache, metaKey))
        } finally {
            historyStore.close()
            scope.cancel()
            httpClient.close()
            imageDiskCache.shutdown()
            metadataDiskCache.shutdown()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `local file sink commits the whole stream and abort leaves no file or tmp`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-cache-mgr-sink")
        val root = tempDir.toFile()
        val bridge = createLocalStorageBridge(root.absolutePath, root.absolutePath)
        val relPath = "src1/manga1/ch1/0001.img"
        val head = byteArrayOf(1, 2, 3)
        val bulk = ByteArray(5000) { (it % 97).toByte() }
        val dir = File(root, "local-chapters/src1/manga1/ch1")

        try {
            val sink = assertNotNull(bridge.openLocalFileSink(relPath))
            sink.write(head, 0, head.size)
            sink.write(bulk, 0, bulk.size)
            assertEquals((head.size + bulk.size).toLong(), sink.commit())
            assertContentEquals(head + bulk, assertNotNull(bridge.readLocalBytes(relPath)))
            assertFalse(File(dir, "0001.img.tmp").exists())

            val aborted = assertNotNull(bridge.openLocalFileSink("src1/manga1/ch1/0002.img"))
            aborted.write(head, 0, head.size)
            aborted.abort()
            assertNull(bridge.readLocalBytes("src1/manga1/ch1/0002.img"))
            assertFalse(File(dir, "0002.img.tmp").exists())
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `deleteLocalPath of dot cannot wipe the local store`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-cache-mgr-dot")
        val root = tempDir.toFile()
        val bridge = createLocalStorageBridge(root.absolutePath, root.absolutePath)
        val relPath = "src1/manga1/ch1/0001.img"
        try {
            assertTrue(bridge.writeLocalFile(relPath, byteArrayOf(1, 2, 3)))
            bridge.deleteLocalPath(".")
            assertNotNull(bridge.readLocalBytes(relPath))
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
