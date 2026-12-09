package com.masfana.fanacumik.platform

import com.masfana.fanacumik.data.CustomDns
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient

/** One shared OkHttp client: Ktor derives a client per timeout config, and without a preconfigured
 *  client each derived client would own a fresh dispatcher and connection pool that eviction never closes. */
internal fun buildAppOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .dns(CustomDns)
    // Default pool is 5 idle connections: a reader page opens two dozen image sockets at once
    // against one CDN host, so the surplus is discarded and re-handshakes on scroll.
    .connectionPool(ConnectionPool(24, 5, TimeUnit.MINUTES))
    .build()

internal fun createAppHttpClient(okHttpClient: OkHttpClient = buildAppOkHttpClient()): HttpClient = HttpClient(OkHttp) {
    engine { preconfigured = okHttpClient }
    install(HttpTimeout) {
        // Byte-gap stays short; the whole-request budget is the image path's (long webtoon strips on slow links).
        connectTimeoutMillis = 10_000L
        socketTimeoutMillis = 30_000L
        requestTimeoutMillis = 120_000L
    }
}