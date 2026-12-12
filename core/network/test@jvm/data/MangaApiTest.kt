package com.masfana.fanacumik.data

import coil3.disk.DiskCache
import com.masfana.fanacumik.platform.buildAppOkHttpClient
import com.masfana.fanacumik.platform.createAppHttpClient
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Protocol
import okio.Path.Companion.toPath
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MangaApiTest {

    private fun createClient(): HttpClient = HttpClient(OkHttp) {
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000L
            socketTimeoutMillis = 30_000L
        }
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery.split('&').mapNotNull { pair ->
            val idx = pair.indexOf('=')
            if (idx < 0) null
            else URLDecoder.decode(pair.substring(0, idx), Charsets.UTF_8) to
                URLDecoder.decode(pair.substring(idx + 1), Charsets.UTF_8)
        }.toMap()
    }

    @Test
    fun `search encodes query and id verbatim and status errors map cleanly`() = runBlocking<Unit> {
        val seenQueries = mutableListOf<String>()
        val seenMangaIds = mutableListOf<String>()
        val seenPages = mutableListOf<String>()

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val path = ex.requestURI.rawPath
            val params = parseQuery(ex.requestURI.rawQuery)
            when {
                path == "/sources/mangadex/search" -> {
                    seenQueries += params["q"].orEmpty()
                    seenPages += params["page"].orEmpty()
                    val body = """[{"id":"/series/a?b=1%20c/","title":"Rock","cover":"https://img.example/c.png","sourceId":"mangadex"}]""".toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                path == "/sources/mangadex/manga" -> {
                    seenMangaIds += params["id"].orEmpty()
                    val id = params["id"].orEmpty()
                    val body = """
                        {
                          "id": ${kotlinx.serialization.json.JsonPrimitive(id)},
                          "title": "Rock",
                          "cover": "https://img.example/c.png",
                          "sourceId": "mangadex",
                          "description": "Plain text",
                          "authors": ["Author"],
                          "status": "ongoing",
                          "genres": ["Action"],
                          "chapters": []
                        }
                    """.trimIndent().toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                path == "/sources/err400/latest" -> {
                    val body = """{"error":"bad page"}""".toByteArray()
                    ex.sendResponseHeaders(400, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                path == "/sources/err404/manga" -> ex.sendResponseHeaders(404, -1)
                path == "/sources/err429/latest" -> ex.sendResponseHeaders(429, -1)
                path == "/sources/err502/latest" -> ex.sendResponseHeaders(502, -1)
                path == "/sources/badjson/latest" -> {
                    val body = """{not json""".toByteArray()
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                path == "/sources/mismatch/pages" -> {
                    val body = """{"id":"other-ch","pages":["https://img.example/1.jpg"]}""".toByteArray()
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                else -> ex.sendResponseHeaders(404, -1)
            }
            ex.close()
        }
        server.start()

        val client = createClient()
        try {
            val api = MangaApi(client, Url("http://127.0.0.1:${server.address.port}/"))

            val searchRes = api.fetch(api.search("mangadex", "rock & roll+", 1), forceRefresh = false).value
            assertEquals(listOf("rock & roll+"), seenQueries)
            assertEquals(listOf("1"), seenPages)
            assertEquals("/series/a?b=1%20c/", searchRes.single().id)

            val detailsRes = api.fetch(api.details("mangadex", "/series/a?b=1%20c/"), forceRefresh = false).value
            assertEquals(listOf("/series/a?b=1%20c/"), seenMangaIds)
            assertEquals("/series/a?b=1%20c/", detailsRes.id)

            assertFailsWith<ApiException.RejectedRequest> { api.fetch(api.latest("err400", 1), false) }
            assertFailsWith<ApiException.Unavailable> { api.fetch(api.details("err404", "m1"), false) }
            assertFailsWith<ApiException.RateLimited> { api.fetch(api.latest("err429", 1), false) }
            assertFailsWith<ApiException.TemporarySourceFailure> { api.fetch(api.latest("err502", 1), false) }
            assertFailsWith<ApiException.InvalidSourceResponse> { api.fetch(api.latest("badjson", 1), false) }
            assertFailsWith<ApiException.InvalidSourceResponse> { api.fetch(api.pages("mismatch", "ch1"), false) }

            assertTrue(isValidHttpsImageUrl("https://cdn.example/page.jpg"))
            assertFalse(isValidHttpsImageUrl("http://cdn.example/page.jpg"))
            assertFalse(isValidHttpsImageUrl("not-a-url"))
        } finally {
            client.close()
            server.stop(0)
        }
    }

    @Test
    fun `metadata cache handles ttl stale fallback empty 404 malformed no-store and cache clear`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-meta-test")
        val nowMs = AtomicLong(1_000_000L)
        val mode = AtomicReference("ok")
        val serverOnline = AtomicInteger(1)
        val serverHits = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/sources/mangadex/pages") { ex ->
            serverHits.incrementAndGet()
            when (mode.get()) {
                "ok" -> {
                    val body = """{"id":"ch1","pages":["https://cdn.example/1.jpg"]}""".toByteArray()
                    ex.responseHeaders.add("Cache-Control", "max-age=60")
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                "no_store" -> {
                    val body = """{"id":"ch_nostore","pages":["https://cdn.example/ns.jpg"]}""".toByteArray()
                    ex.responseHeaders.add("Cache-Control", "no-store")
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                "empty" -> {
                    val body = """{"id":"ch1","pages":[]}""".toByteArray()
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
                "404" -> ex.sendResponseHeaders(404, -1)
                "502" -> ex.sendResponseHeaders(502, -1)
                "malformed" -> {
                    val body = """{"id":"ch1","pages":bad""".toByteArray()
                    ex.sendResponseHeaders(200, body.size.toLong())
                    ex.responseBody.use { it.write(body) }
                }
            }
            ex.close()
        }
        server.start()
        val port = server.address.port

        val client = createClient()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val diskCache = DiskCache.Builder()
            .directory(tempDir.toString().toPath())
            .maxSizeBytes(4L * 1024L * 1024L)
            .build()

        try {
            val api = MangaApi(client, Url("http://127.0.0.1:$port/"))
            val repo = MangaRepository(api, diskCache, scope) { nowMs.get() }

            // 1. Cache a non-empty manifest
            val initial = repo.pages("mangadex", "manga1", "ch1")
            assertFalse(initial.isStaleSavedData)
            assertEquals(listOf("https://cdn.example/1.jpg"), initial.value.pages)
            assertEquals(1, serverHits.get())

            // Within TTL -> no HTTP
            nowMs.addAndGet(30_000L)
            val cached = repo.pages("mangadex", "manga1", "ch1")
            assertFalse(cached.isStaleSavedData)
            assertEquals(1, serverHits.get())

            // 2. Advance past TTL, trigger 502 -> stale saved data returned
            nowMs.addAndGet(120_000L)
            mode.set("502")
            val staleOn502 = repo.pages("mangadex", "manga1", "ch1")
            assertTrue(staleOn502.isStaleSavedData)
            assertEquals(listOf("https://cdn.example/1.jpg"), staleOn502.value.pages)

            // 3. Reconnect with empty manifest -> removes prior cache so subsequent 502 cannot resurrect stale
            mode.set("empty")
            val emptyRes = repo.pages("mangadex", "manga1", "ch1")
            assertTrue(emptyRes.value.pages.isEmpty())
            mode.set("502")
            assertFailsWith<ApiException.TemporarySourceFailure> { repo.pages("mangadex", "manga1", "ch1") }

            // Re-seed ch1, then test authoritative 404 clears prior entry
            mode.set("ok")
            assertEquals(1, repo.pages("mangadex", "manga1", "ch1").value.pages.size)
            nowMs.addAndGet(120_000L)
            mode.set("404")
            assertFailsWith<ApiException.Unavailable> { repo.pages("mangadex", "manga1", "ch1") }
            mode.set("502")
            assertFailsWith<ApiException.TemporarySourceFailure> { repo.pages("mangadex", "manga1", "ch1") }

            // Re-seed ch1, then test malformed JSON does NOT mask with stale
            mode.set("ok")
            assertEquals(1, repo.pages("mangadex", "manga1", "ch1").value.pages.size)
            // L1 RAM cache serves fresh disk-backed pages while within TTL
            assertEquals(1, repo.pages("mangadex", "manga1", "ch1").value.pages.size)
            nowMs.addAndGet(120_000L)
            mode.set("malformed")
            assertFailsWith<ApiException.InvalidSourceResponse> { repo.pages("mangadex", "manga1", "ch1") }

            // 4. no-store never survives reopening / offline
            mode.set("no_store")
            val noStore = repo.pages("mangadex", "manga1", "ch_nostore")
            assertEquals(listOf("https://cdn.example/ns.jpg"), noStore.value.pages)
            mode.set("502")
            assertFailsWith<ApiException.TemporarySourceFailure> { repo.pages("mangadex", "manga1", "ch_nostore") }

            // 5. Connection error fallback after server stops
            mode.set("ok")
            repo.pages("mangadex", "manga1", "ch1", forceRefresh = true)
            nowMs.addAndGet(120_000L)
            server.stop(0)
            serverOnline.set(0)
            val staleOffline = repo.pages("mangadex", "manga1", "ch1")
            assertTrue(staleOffline.isStaleSavedData)
            assertEquals(listOf("https://cdn.example/1.jpg"), staleOffline.value.pages)

            // Cache clear wipes both L1 RAM and metadata disk cache
            repo.clearAll()
            assertFailsWith<ApiException.ConnectionError> { repo.pages("mangadex", "manga1", "ch1") }
        } finally {
            if (serverOnline.get() == 1) server.stop(0)
            scope.cancel()
            client.close()
            diskCache.shutdown()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `clearAll does not repopulate cache from in-flight request`() = runBlocking<Unit> {
        val gate = CompletableDeferred<Unit>()
        val tempDir = Files.createTempDirectory("fana-clear-race")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/sources/mangadex/pages") { ex ->
            runBlocking { gate.await() }
            val body = """{"id":"race","pages":["https://cdn.example/r.jpg"]}""".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        server.start()

        val client = createClient()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val diskCache = DiskCache.Builder()
            .directory(tempDir.toString().toPath())
            .maxSizeBytes(4L * 1024L * 1024L)
            .build()

        try {
            val api = MangaApi(client, Url("http://127.0.0.1:${server.address.port}/"))
            val repo = MangaRepository(api, diskCache, scope)

            val job = async {
                runCatching { repo.pages("mangadex", "manga1", "race") }
            }
            kotlinx.coroutines.delay(50)
            repo.clearAll()
            gate.complete(Unit)
            job.await()

            assertEquals(0L, repo.diskCacheSizeBytes())
        } finally {
            server.stop(0)
            scope.cancel()
            client.close()
            diskCache.shutdown()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `repository respects shouldDiskCache false and localChapterPages offline shortcut`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-disk-toggle-test")
        val serverHits = AtomicInteger(0)
        val allowDiskCache = AtomicBoolean(false)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/sources/mangadex/pages") { ex ->
            serverHits.incrementAndGet()
            val body = """{"id":"net_ch","pages":["https://cdn.example/net1.jpg"]}""".toByteArray()
            ex.responseHeaders.add("Cache-Control", "max-age=60")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        server.start()

        val client = createClient()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val diskCache = DiskCache.Builder()
            .directory(tempDir.toString().toPath())
            .maxSizeBytes(4L * 1024L * 1024L)
            .build()

        try {
            val api = MangaApi(client, Url("http://127.0.0.1:${server.address.port}/"))
            val repo = MangaRepository(
                api = api,
                metadataDiskCache = diskCache,
                scope = scope,
                shouldDiskCache = { allowDiskCache.get() },
                localChapterPages = { _, _, ch ->
                    if (ch == "local_ch") ChapterPages("local_ch", listOf("https://cdn.example/local1.jpg")) else null
                },
            )

            val localRes = repo.pages("mangadex", "manga1", "local_ch")
            assertEquals(0, serverHits.get())
            assertFalse(localRes.isStaleSavedData)
            assertEquals(listOf("https://cdn.example/local1.jpg"), localRes.value.pages)

            val netRes = repo.pages("mangadex", "manga1", "net_ch")
            assertEquals(1, serverHits.get())
            assertEquals(listOf("https://cdn.example/net1.jpg"), netRes.value.pages)
            assertEquals(0L, repo.diskCacheSizeBytes())
        } finally {
            server.stop(0)
            scope.cancel()
            client.close()
            diskCache.shutdown()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `cachedDetails serves warm cache across instances and never issues a request`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-cached-details-test")
        val nowMs = AtomicLong(1_000_000L)
        val serverHits = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/sources/mangadex/manga") { ex ->
            serverHits.incrementAndGet()
            val body = """
                {"id":"m1","title":"Warm","cover":"https://cdn.example/c.jpg","sourceId":"mangadex",
                 "description":"","authors":[],"status":"ongoing","genres":[],
                 "chapters":[{"id":"c1","title":"Ch. 1","number":1.0,"date":"","ago":""}]}
            """.trimIndent().toByteArray()
            ex.responseHeaders.add("Cache-Control", "max-age=3600")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        server.start()
        val port = server.address.port

        val client = createClient()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val diskCache = DiskCache.Builder()
            .directory(tempDir.toString().toPath())
            .maxSizeBytes(4L * 1024L * 1024L)
            .build()

        try {
            val api = MangaApi(client, Url("http://127.0.0.1:$port/"))
            val repo = MangaRepository(api, diskCache, scope) { nowMs.get() }

            // Cold cache: a passive read reports nothing and stays off the wire.
            assertNull(repo.cachedDetails("mangadex", "m1"))
            assertEquals(0, serverHits.get())

            val fetched = repo.details("mangadex", "m1")
            assertEquals("Warm", fetched.value.title)
            assertEquals(1, serverHits.get())

            // Warm RAM entry.
            assertEquals("Warm", repo.cachedDetails("mangadex", "m1")?.title)
            assertEquals(1, serverHits.get())

            // Fresh disk entry, e.g. a later screen or a reopened app.
            val reopened = MangaRepository(api, diskCache, scope) { nowMs.get() }
            assertEquals("Warm", reopened.cachedDetails("mangadex", "m1")?.title)
            assertEquals(1, serverHits.get())

            // A stale disk entry is a miss, not a request: refreshing stays the caller's decision.
            nowMs.addAndGet(2L * 3_600_000L)
            assertNull(reopened.cachedDetails("mangadex", "m1"))
            assertEquals(1, serverHits.get())
            assertEquals("Warm", reopened.details("mangadex", "m1").value.title)
            assertEquals(2, serverHits.get())
        } finally {
            server.stop(0)
            scope.cancel()
            client.close()
            diskCache.shutdown()
            tempDir.toFile().deleteRecursively()
        }
    }
    @Test
    fun `chapter retry replaces a stalled pooled HTTP2 connection`() = runBlocking<Unit> {
        val protocols = listOf(Protocol.H2_PRIOR_KNOWLEDGE)
        val page = "https://images.example/page.jpg"
        val healthy = MockResponse.Builder().body("""{"id":"chapter","pages":["$page"]}""").build()
        val stalled = MockResponse.Builder().headersDelay(3, TimeUnit.SECONDS).build()
        MockWebServer().use { server ->
            server.protocols = protocols
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.connectionIndex == 0 && request.exchangeIndex > 0) stalled else healthy
            }
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val okHttp = buildAppOkHttpClient().newBuilder().protocols(protocols).build()
            createAppHttpClient(okHttp).use { client ->
                val api = MangaApi(
                    client,
                    Url("http://127.0.0.1:${server.port}/"),
                    requestBudgetMs = 5_000L,
                    requestSocketTimeoutMs = 1_000L,
                )
                val call = api.pages("test", "chapter")
                api.fetch(call, false)
                assertEquals(listOf(page), api.fetch(call, false).value.pages)

                assertEquals(3, server.requestCount)
                val (warm, timedOut, retry) = List(3) {
                    assertNotNull(server.takeRequest(0, TimeUnit.SECONDS))
                }
                assertEquals(warm.connectionIndex, timedOut.connectionIndex)
                assertNotEquals(timedOut.connectionIndex, retry.connectionIndex)
            }
        }
    }

    @Test
    fun `request budget cuts a stalled response and maps to ConnectionError`() = runBlocking<Unit> {
        val release = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/sources/stall/latest") { ex ->
            release.await()
            ex.sendResponseHeaders(200, -1)
            ex.close()
        }
        server.start()
        val client = createClient()
        try {
            val api = MangaApi(client, Url("http://127.0.0.1:${server.address.port}/"), requestBudgetMs = 300L)
            val startedNs = System.nanoTime()
            assertFailsWith<ApiException.ConnectionError> { api.fetch(api.latest("stall", 1), false) }
            val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
            assertTrue(elapsedMs < 2_000L, "budget should cut the stalled request, took ${elapsedMs}ms")
        } finally {
            release.countDown()
            client.close()
            server.stop(0)
        }
    }
    @Test
    fun `caller cancellation propagates as CancellationException`() = runBlocking<Unit> {
        val release = CountDownLatch(1)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/sources/stall/latest") { ex ->
            release.await()
            ex.sendResponseHeaders(200, -1)
            ex.close()
        }
        server.start()
        val client = createClient()
        val failure = CompletableDeferred<Throwable?>()
        val started = CompletableDeferred<Unit>()
        try {
            val api = MangaApi(client, Url("http://127.0.0.1:${server.address.port}/"), requestBudgetMs = 2_000L)
            val job = launch(Dispatchers.Default) {
                started.complete(Unit)
                try {
                    api.fetch(api.latest("stall", 1), false)
                    failure.complete(null)
                } catch (e: Throwable) {
                    failure.complete(e)
                }
            }
            started.await()
            delay(100L)
            job.cancel()
            job.join()
            val thrown = failure.await()
            assertTrue(thrown is CancellationException, "caller cancellation should propagate, got $thrown")
        } finally {
            release.countDown()
            client.close()
            server.stop(0)
        }
    }

    @Test
    fun `sources and listings fall back to the disk cache offline`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-listing-offline")
        val nowMs = AtomicLong(1_000_000L)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val body = when (ex.requestURI.rawPath) {
                "/sources" -> """{"sources":[{"id":"mangadex","name":"MangaDex"}]}"""
                "/sources/mangadex/latest" ->
                    """[{"id":"m1","title":"Rock","cover":"https://img.example/c.png","sourceId":"mangadex"}]"""
                else -> null
            }
            if (body == null) {
                ex.sendResponseHeaders(404, -1)
            } else {
                val bytes = body.toByteArray()
                ex.responseHeaders.add("Cache-Control", "public, max-age=60")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            ex.close()
        }
        server.start()
        val client = createClient()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val diskCache = DiskCache.Builder()
            .directory(tempDir.toString().toPath())
            .maxSizeBytes(4L * 1024L * 1024L)
            .build()
        try {
            val api = MangaApi(client, Url("http://127.0.0.1:${server.address.port}/"))
            val repo = MangaRepository(api, diskCache, scope) { nowMs.get() }
            assertEquals("MangaDex", repo.sources().value.single().name)
            assertEquals("m1", repo.latest("mangadex", 1).value.single().id)
            server.stop(0)
            nowMs.addAndGet(120_000L)

            val cachedSources = repo.sources()
            assertTrue(cachedSources.isStaleSavedData)
            assertEquals("MangaDex", cachedSources.value.single().name)
            val forcedSources = repo.sources(forceRefresh = true)
            assertTrue(forcedSources.isStaleSavedData)
            assertEquals("MangaDex", forcedSources.value.single().name)

            val cachedListing = repo.latest("mangadex", 1)
            assertTrue(cachedListing.isStaleSavedData)
            assertEquals("m1", cachedListing.value.single().id)
            val forcedListing = repo.latest("mangadex", 1, forceRefresh = true)
            assertTrue(forcedListing.isStaleSavedData)
            assertEquals("m1", forcedListing.value.single().id)
        } finally {
            scope.cancel()
            client.close()
            diskCache.shutdown()
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun `a saved source list opens the app without a request`() = runBlocking<Unit> {
        val tempDir = Files.createTempDirectory("fana-sources-cache")
        val nowMs = AtomicLong(1_000_000L)
        val hits = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/sources") { ex ->
            hits.incrementAndGet()
            val body = """{"sources":[{"id":"mangadex","name":"MangaDex"}]}""".toByteArray()
            ex.responseHeaders.add("Cache-Control", "public, max-age=60")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }
        server.start()
        val client = createClient()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val diskCache = DiskCache.Builder()
            .directory(tempDir.toString().toPath())
            .maxSizeBytes(4L * 1024L * 1024L)
            .build()
        try {
            val api = MangaApi(client, Url("http://127.0.0.1:${server.address.port}/"))
            val repo = MangaRepository(api, diskCache, scope) { nowMs.get() }

            assertEquals("MangaDex", repo.sources().value.single().name)
            assertEquals(1, hits.get(), "the first open fills the cache")
            // Past max-age and again past it: an open reads the saved list instead of asking.
            nowMs.addAndGet(120_000L)
            assertEquals("MangaDex", repo.sources().value.single().name)
            nowMs.addAndGet(7L * 24 * 60 * 60 * 1000L)
            assertEquals("MangaDex", repo.sources().value.single().name)
            assertEquals(1, hits.get(), "only a refresh costs a request")

            repo.sources(forceRefresh = true)
            assertEquals(2, hits.get())
        } finally {
            scope.cancel()
            client.close()
            diskCache.shutdown()
            server.stop(0)
            tempDir.toFile().deleteRecursively()
        }
    }
}
