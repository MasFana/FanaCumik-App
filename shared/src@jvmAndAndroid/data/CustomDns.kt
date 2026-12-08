package com.masfana.fanacumik.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Longer than one DoH endpoint budget (3s connect + 3s read), short enough to never hang. */
private const val SINGLE_FLIGHT_WAIT_SECONDS = 15L

/**
 * DNS over HTTPS resolver for the shared OkHttp engine, driven by [DnsConfig] (Settings → DNS).
 * Every hostname the app connects to — the API origin, the image CDNs, every Coil fetch — is
 * resolved through the chosen provider, bypassing ISP and captive-portal DNS hijacking. A failure
 * falls back to [Dns.SYSTEM] and pauses DoH for a minute, so blocked or offline networks keep
 * working instead of stalling.
 *
 * [lookup] runs only when OkHttp opens a *new* connection (pooled reuse costs nothing) and answers
 * are cached in memory for the record TTL, so toggling DNS or switching provider applies to the next
 * connection without rebuilding any client. Only A records are queried: no AAAA round trip, no
 * IPv6 black-hole stalls.
 */
internal object CustomDns : Dns {
    private val cache = ConcurrentHashMap<String, CachedAddresses>()
    private val inFlight = ConcurrentHashMap<String, CompletableFuture<CachedAddresses>>()
    private val maxTtlNanos = TimeUnit.MINUTES.toNanos(10)
    private val minTtlNanos = TimeUnit.SECONDS.toNanos(30)
    private val pauseAfterFailureNanos = TimeUnit.MINUTES.toNanos(1)

    // Own small client: lookups reuse one TLS session instead of the app's HttpClient (cycle).
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var dohPausedUntilNanos: Long = 0L

    @Volatile
    private var cachedRevision: Long = -1L

    private class CachedAddresses(val addresses: List<InetAddress>, val expiresAtNanos: Long)

    override fun lookup(hostname: String): List<InetAddress> {
        if (isIpLiteral(hostname)) return listOf(InetAddress.getByName(hostname))
        val settings = DnsConfig.settings
        if (!settings.enabled) return Dns.SYSTEM.lookup(hostname)
        val endpoints = settings.endpoints
        if (endpoints.isEmpty()) return Dns.SYSTEM.lookup(hostname)
        val revision = DnsConfig.revision
        if (revision != cachedRevision) {
            cache.clear()
            dohPausedUntilNanos = 0L
            cachedRevision = revision
        }
        cache[hostname]?.let { entry ->
            if (entry.expiresAtNanos - System.nanoTime() > 0L) return entry.addresses
        }
        if (System.nanoTime() < dohPausedUntilNanos) return Dns.SYSTEM.lookup(hostname)
        // Single flight: cold starts resolve a host from several image fetches at once; one DoH query
        // answers all of them. Followers never stall for longer than the leader could have taken.
        val mine = CompletableFuture<CachedAddresses>()
        val leader = inFlight.putIfAbsent(hostname, mine)
        if (leader != null) {
            return try {
                leader.get(SINGLE_FLIGHT_WAIT_SECONDS, TimeUnit.SECONDS).addresses
            } catch (_: Exception) {
                Dns.SYSTEM.lookup(hostname)
            }
        }
        try {
            val entry = resolve(endpoints, hostname)
            if (DnsConfig.revision == revision) cache[hostname] = entry
            mine.complete(entry)
            return entry.addresses
        } catch (e: Exception) {
            dohPausedUntilNanos = System.nanoTime() + pauseAfterFailureNanos
            mine.completeExceptionally(e)
            return Dns.SYSTEM.lookup(hostname)
        } finally {
            inFlight.remove(hostname, mine)
        }
    }

    private fun resolve(endpoints: List<String>, hostname: String): CachedAddresses {
        var failure: Exception? = null
        for (endpoint in endpoints) {
            try {
                return query(endpoint, hostname)
            } catch (e: Exception) {
                failure = e
            }
        }
        throw UnknownHostException("DoH lookup failed for $hostname: $failure")
    }

    private fun query(endpoint: String, hostname: String): CachedAddresses {
        val separator = if (endpoint.contains('?')) '&' else '?'
        val request = Request.Builder()
            .url("$endpoint${separator}name=$hostname&type=A")
            .header("accept", "application/dns-json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("DoH HTTP ${response.code}")
            val (addresses, ttlSeconds) = parseDohAnswer(response.body.string())
            val ttlNanos = (ttlSeconds * 1_000_000_000L).coerceIn(minTtlNanos, maxTtlNanos)
            return CachedAddresses(addresses, System.nanoTime() + ttlNanos)
        }
    }
}

private val dohJson = Json { ignoreUnknownKeys = true }

@Serializable
private data class DohAnswer(val type: Int, val data: String, val TTL: Int = 0)

@Serializable
private data class DohResponse(val Status: Int = 0, val Answer: List<DohAnswer> = emptyList())

/** A records and the smallest TTL (seconds) of a Google/Cloudflare JSON DoH answer. */
internal fun parseDohAnswer(body: String): Pair<List<InetAddress>, Int> {
    val response = dohJson.decodeFromString<DohResponse>(body)
    val answers = response.Answer.filter { it.type == 1 }
    val addresses = answers.mapNotNull { answer ->
        if (!isIpLiteral(answer.data)) null else InetAddress.getByName(answer.data)
    }
    if (addresses.isEmpty()) throw UnknownHostException("No A record in DoH answer (status ${response.Status})")
    return addresses to answers.minOf { it.TTL }
}

private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

/** Guards against handing a plain name to [InetAddress.getByName], which would resolve it. */
internal fun isIpLiteral(host: String): Boolean =
    host.contains(':') || IPV4.matches(host)
