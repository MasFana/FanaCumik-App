package com.masfana.fanacumik.data

import com.masfana.fanacumik.platform.createAppHttpClient
import com.sun.net.httpserver.HttpServer
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class HttpConnectionReuseTest {
    @Test
    fun `distinct request timeout configs reuse one connection`() = runBlocking<Unit> {
        val sourcePorts = ConcurrentHashMap.newKeySet<Int>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            sourcePorts += ex.remoteAddress.port
            val body = "ok".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        val client = createAppHttpClient()
        try {
            val url = "http://127.0.0.1:${server.address.port}/"
            listOf(5_000L, 6_000L, 7_000L).forEach { timeoutMillis ->
                client.get(url) { timeout { requestTimeoutMillis = timeoutMillis } }.bodyAsText()
            }
            assertEquals(1, sourcePorts.size)
        } finally {
            client.close()
            server.stop(0)
        }
    }
}