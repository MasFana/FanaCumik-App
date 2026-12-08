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
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** One racing sweep plus the system-resolver fallback the leader may still run; never hangs. */
private const val SINGLE_FLIGHT_WAIT_SECONDS = 20L

/**
 * DNS over HTTPS resolver for the shared OkHttp engine, driven by [DnsConfig] (Settings → DNS).
 * Every hostname the app connects to — the API origin, the image CDNs, every Coil fetch — is
 * resolved through the chosen provider, bypassing ISP and captive-portal DNS hijacking. A failure
 * falls back to [Dns.SYSTEM] and pauses DoH for a minute, so blocked or offline networks keep
 * working instead of stalling.
 *
 * [lookup] runs only when OkHttp opens a *new* connection (pooled reuse costs nothing) and answers
 * are cached in memory for the record TTL, so toggling DNS or switching provider applies to the next
 * connection without rebuilding any client. All configured endpoints are raced and the first answer
 * wins, so one blocked resolver costs nothing. Only A records are queried: no AAAA round trip, no
 * IPv6 black-hole stalls.
 */
internal object CustomDns : Dns {
    private val cache = ConcurrentHashMap<String, CachedAddresses>()
    private val inFlight = ConcurrentHashMap<String, CompletableFuture<CachedAddresses>>()
    private val maxTtlNanos = TimeUnit.MINUTES.toNanos(10)
    private val minTtlNanos = TimeUnit.SECONDS.toNanos(30)
    private val pauseAfterFailureNanos = TimeUnit.MINUTES.toNanos(1)

    // Queries block on sockets, so they never borrow the shared pool: cached daemon threads that
    // die after a minute idle, reused across lookups.
    private val racers: ExecutorService by lazy {
        Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "doh-race").apply { isDaemon = true }
        }
    }

    // Own small client: lookups reuse one TLS session instead of the app's HttpClient (cycle).
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            // connectTimeout covers only the TCP handshake: a stalled resolver would block the
            // app's own connect phase for 3s+3s per endpoint with no ceiling. callTimeout caps
            // the whole query (TLS + request + body + redirects) at one endpoint budget.
            .callTimeout(4, TimeUnit.SECONDS)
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
        if (endpoints.size == 1) return query(endpoints.single(), hostname)
        // Race every endpoint and keep the first answer: a blocked or dead resolver then costs
        // nothing, where serial failover burned one full query budget on it per lookup.
        val winner = CompletableFuture<CachedAddresses>()
        val pending = AtomicInteger(endpoints.size)
        val lastFailure = AtomicReference<Exception>()
        for (endpoint in endpoints) {
            racers.execute {
                if (!winner.isDone) {
                    try {
                        winner.complete(query(endpoint, hostname))
                    } catch (e: Exception) {
                        lastFailure.set(e)
                    }
                }
                if (pending.decrementAndGet() == 0 && !winner.isDone) {
                    winner.completeExceptionally(
                        UnknownHostException("DoH lookup failed for $hostname: ${lastFailure.get()}"),
                    )
                }
            }
        }
        return try {
            winner.get(SINGLE_FLIGHT_WAIT_SECONDS, TimeUnit.SECONDS)
        } catch (e: ExecutionException) {
            throw (e.cause as? Exception) ?: e
        } catch (e: TimeoutException) {
            throw UnknownHostException("DoH lookup timed out for $hostname")
        } finally {
            winner.cancel(true)
        }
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
