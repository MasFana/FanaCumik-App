package com.masfana.fanacumik.data

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.UnknownHostException
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CustomDnsTest {
    @Test
    fun parsesARecordsAndUsesSmallestTtl() {
        val (addresses, ttl) = parseDohAnswer(
            """{"Status":0,"Answer":[
                {"name":"cdn.example","type":5,"TTL":300,"data":"cdn.example."},
                {"name":"cdn.example","type":1,"TTL":120,"data":"203.0.113.7"},
                {"name":"cdn.example","type":1,"TTL":60,"data":"203.0.113.8"}]}""",
        )
        assertEquals(listOf("203.0.113.7", "203.0.113.8"), addresses.map { it.hostAddress })
        assertEquals(60, ttl)
    }

    @Test
    fun nonLiteralARecordIsRejectedWithoutResolvingIt() {
        assertFailsWith<UnknownHostException> {
            parseDohAnswer("""{"Status":0,"Answer":[{"name":"x","type":1,"TTL":30,"data":"cdn.example."}]}""")
        }
    }

    @Test
    fun emptyAnswerIsRejected() {
        assertFailsWith<UnknownHostException> { parseDohAnswer("""{"Status":3}""") }
    }

    @Test
    fun literalsAreNotLookedUp() {
        assertTrue(isIpLiteral("1.1.1.1"))
        assertTrue(isIpLiteral("2606:4700:4700::1111"))
        assertFalse(isIpLiteral("cdn.example"))
        assertFalse(isIpLiteral(""))
    }

    @Test
    fun customEndpointsAreHttpsOnlyDeduplicatedAndClamped() {
        val parsed = parseDnsEndpoints(
            """
            https://a.example/dns-query
            http://insecure.example/dns-query
            https://a.example/dns-query

            https://b.example/resolve
            https://c.example/resolve
            https://d.example/resolve
            """,
        )
        assertEquals(
            listOf(
                "https://a.example/dns-query",
                "https://b.example/resolve",
                "https://c.example/resolve",
                "https://d.example/resolve",
            ),
            parsed,
        )
        assertEquals(emptyList(), parseDnsEndpoints(null))
    }

    @Test
    fun customProviderUsesUserEndpoints() {
        assertEquals(DnsProvider.CLOUDFLARE.endpoints, DnsSettings(enabled = true).endpoints)
        assertEquals(
            listOf("https://mine.example/dns-query"),
            DnsSettings(
                enabled = true,
                provider = DnsProvider.CUSTOM,
                customEndpoints = listOf("https://mine.example/dns-query"),
            ).endpoints,
        )
    }

    @Test
    fun concurrentLookupsShareOneDohQuery() {
        val requests = AtomicInteger()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/dns-query") { exchange ->
            requests.incrementAndGet()
            Thread.sleep(300) // hold the leader so followers pile up behind it
            val body = """{"Status":0,"Answer":[{"name":"x","type":1,"TTL":60,"data":"203.0.113.9"}]}"""
                .toByteArray()
            exchange.responseHeaders.add("content-type", "application/dns-json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val pool = Executors.newFixedThreadPool(8)
        try {
            DnsConfig.update(
                DnsSettings(
                    enabled = true,
                    provider = DnsProvider.CUSTOM,
                    customEndpoints = listOf("http://127.0.0.1:${server.address.port}/dns-query"),
                ),
            )
            val start = CountDownLatch(1)
            val results = (1..8)
                .map { pool.submit(Callable { start.await(); CustomDns.lookup("single-flight.example") }) }
                .also { start.countDown() }
                .map { it.get(20, TimeUnit.SECONDS) }
            assertEquals(1, requests.get())
            assertTrue(results.all { it.single().hostAddress == "203.0.113.9" })
        } finally {
            pool.shutdownNow()
            server.stop(0)
            DnsConfig.update(DnsSettings())
        }
    }

    @Test
    fun configRevisionChangesOnlyOnRealSettingsChange() {
        val start = DnsConfig.revision
        try {
            DnsConfig.update(DnsConfig.settings)
            assertEquals(start, DnsConfig.revision)
            val next = DnsSettings(enabled = true, provider = DnsProvider.GOOGLE)
            DnsConfig.update(next)
            assertEquals(start + 1, DnsConfig.revision)
            DnsConfig.update(next.copy(customEndpoints = emptyList()))
            assertEquals(start + 1, DnsConfig.revision)
            DnsConfig.update(next.copy(provider = DnsProvider.ADGUARD))
            assertEquals(start + 2, DnsConfig.revision)
        } finally {
            DnsConfig.update(DnsSettings())
        }
    }

    @Test
    fun stalledEndpointDoesNotDelayTheHealthyOne() {
        val release = CountDownLatch(1)
        val stalledPoll = Executors.newCachedThreadPool()
        val stalled = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        stalled.executor = stalledPoll
        stalled.createContext("/hang") { release.await(10, TimeUnit.SECONDS) }
        stalled.start()
        val healthy = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        healthy.createContext("/ok") { exchange ->
            val body = """{"Status":0,"Answer":[{"name":"x","type":1,"TTL":60,"data":"203.0.113.11"}]}"""
                .toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        healthy.start()
        try {
            DnsConfig.update(
                DnsSettings(
                    enabled = true,
                    provider = DnsProvider.CUSTOM,
                    customEndpoints = listOf(
                        "http://127.0.0.1:${stalled.address.port}/hang",
                        "http://127.0.0.1:${healthy.address.port}/ok",
                    ),
                ),
            )
            val start = System.nanoTime()
            val addresses = CustomDns.lookup("raced.example")
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
            assertEquals("203.0.113.11", addresses.single().hostAddress)
            assertTrue(elapsedMs < 2_000, "endpoints race, so the stalled one must not be awaited: ${elapsedMs}ms")
        } finally {
            release.countDown()
            stalled.stop(0)
            stalledPoll.shutdownNow()
            healthy.stop(0)
            DnsConfig.update(DnsSettings())
        }
    }
}
