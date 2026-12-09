package com.masfana.fanacumik.data

import androidx.compose.runtime.Immutable
import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.encodeURLPathPart
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
internal data class Source(
    val id: String,
    val name: String,
)

@Serializable
internal data class SourcesPayload(
    val sources: List<Source>,
)

@Immutable
@Serializable
internal data class Manga(
    val id: String,
    val title: String,
    val cover: String,
    val sourceId: String,
)

@Immutable
@Serializable
internal data class Chapter(
    val id: String,
    val title: String,
    val number: Double,
    val date: String,
    val ago: String,
)

@Immutable
@Serializable
internal data class MangaDetails(
    val id: String,
    val title: String,
    val cover: String,
    val sourceId: String,
    val description: String,
    val authors: List<String>,
    val status: String,
    val genres: List<String>,
    val chapters: List<Chapter>,
)

@Serializable
internal data class ChapterPages(
    val id: String,
    val pages: List<String>,
)

@Serializable
internal data class ApiErrorBody(
    val error: String? = null,
    val status: Int? = null,
)

internal class ApiCall<T>(
    val url: Url,
    val decode: (ByteArray) -> T,
)

internal class ApiResponse<T>(
    val value: T,
    val bytes: ByteArray,
    val cacheControl: String?,
    val ageSeconds: Long?,
)

internal sealed class ApiException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    class RejectedRequest(val status: Int, detail: String? = null) :
        ApiException(detail?.takeIf { it.isNotBlank() } ?: "Request was rejected ($status).")

    class Unavailable(val status: Int, detail: String? = null) :
        ApiException(detail?.takeIf { it.isNotBlank() } ?: "Request failed (404). The API endpoint or source is unavailable.")

    class RateLimited(detail: String? = null) :
        ApiException(detail?.takeIf { it.isNotBlank() } ?: "Rate limit reached. Try again shortly.")

    class TemporarySourceFailure(val status: Int, detail: String? = null) :
        ApiException(detail?.takeIf { it.isNotBlank() } ?: "Source temporarily unavailable ($status).")

    class ConnectionError(cause: Throwable) :
        ApiException("Could not connect to source.", cause)

    class InvalidSourceResponse(reason: String, cause: Throwable? = null) :
        ApiException("Invalid response from source: $reason", cause)
}

internal fun isValidHttpsImageUrl(raw: String): Boolean {
    if (raw.isBlank()) return false
    return try {
        val parsed = Url(raw)
        parsed.protocol == URLProtocol.HTTPS && parsed.host.isNotBlank()
    } catch (_: Throwable) {
        false
    }
}

private const val RETRY_BACKOFF_MS = 300L

/** Whole budget for one logical GET: the first attempt and its single retry share it. */
private const val REQUEST_BUDGET_MS = 20_000L
private const val REQUEST_SOCKET_TIMEOUT_MS = 10_000L

/** Below this, a retry is not worth starting; the first failure is reported instead. */
private const val RETRY_MIN_REMAINING_MS = 2_000L

internal class MangaApi(
    private val client: HttpClient,
    private val origin: Url = Url("https://api.fmo.qzz.io/"),
    private val requestBudgetMs: Long = REQUEST_BUDGET_MS,
    private val requestSocketTimeoutMs: Long = REQUEST_SOCKET_TIMEOUT_MS,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun sources(): ApiCall<List<Source>> {
        val url = buildUrl(segments = listOf("sources"))
        return ApiCall(url) { bytes ->
            json.decodeFromString<SourcesPayload>(bytes.decodeToString()).sources
        }
    }

    fun latest(source: String, page: Int): ApiCall<List<Manga>> {
        val url = buildUrl(
            segments = listOf("sources", source, "latest"),
            query = listOf("page" to page.toString()),
        )
        return ApiCall(url) { bytes ->
            json.decodeFromString<List<Manga>>(bytes.decodeToString())
        }
    }

    fun search(source: String, query: String, page: Int): ApiCall<List<Manga>> {
        val url = buildUrl(
            segments = listOf("sources", source, "search"),
            query = listOf("q" to query, "page" to page.toString()),
        )
        return ApiCall(url) { bytes ->
            json.decodeFromString<List<Manga>>(bytes.decodeToString())
        }
    }

    fun details(source: String, mangaId: String): ApiCall<MangaDetails> {
        val url = buildUrl(
            segments = listOf("sources", source, "manga"),
            query = listOf("id" to mangaId),
        )
        return ApiCall(url) { bytes ->
            val details = json.decodeFromString<MangaDetails>(bytes.decodeToString())
            if (details.sourceId != source || details.id != mangaId) {
                throw ApiException.InvalidSourceResponse("Details source or manga id mismatch")
            }
            details
        }
    }

    fun pages(source: String, chapterId: String): ApiCall<ChapterPages> {
        val url = buildUrl(
            segments = listOf("sources", source, "pages"),
            query = listOf("id" to chapterId),
        )
        return ApiCall(url) { bytes ->
            val payload = json.decodeFromString<ChapterPages>(bytes.decodeToString())
            if (payload.id != chapterId) {
                throw ApiException.InvalidSourceResponse("Chapter pages id mismatch")
            }
            payload
        }
    }

    suspend fun <T> fetch(call: ApiCall<T>, forceRefresh: Boolean): ApiResponse<T> {
        val start = TimeSource.Monotonic.markNow()
        return try {
            fetchBudgeted(call, forceRefresh, start)
        } catch (e: ApiException) {
            if (!isRetryableFailure(e)) throw e
            if (remainingBudgetMs(start) <= RETRY_MIN_REMAINING_MS) throw e
            delay(RETRY_BACKOFF_MS)
            fetchBudgeted(call, forceRefresh, start)
        }
    }

    /** Budget as a coroutine cap, not a per-request engine timeout: Ktor keys its cached
     *  OkHttpClient on the timeout config, so a varying value abandons a client (pool+dispatcher) per call. */
    private suspend fun <T> fetchBudgeted(
        call: ApiCall<T>,
        forceRefresh: Boolean,
        start: TimeMark,
    ): ApiResponse<T> =
        try {
            withTimeout(remainingBudgetMs(start)) { fetchOnce(call, forceRefresh) }
        } catch (e: TimeoutCancellationException) {
            throw ApiException.ConnectionError(e)
        }

    /** Time left of the shared budget, floored at 1 ms so the last attempt still gets a deadline. */
    private fun remainingBudgetMs(start: TimeMark): Long =
        (requestBudgetMs - start.elapsedNow().inWholeMilliseconds).coerceAtLeast(1L)

    // A socket read can time out while enough of the GET budget remains for a retry.
    private fun isRetryableFailure(e: ApiException): Boolean = when (e) {
        is ApiException.TemporarySourceFailure -> true
        is ApiException.ConnectionError -> !isNonRetryableTimeout(e.cause)
        else -> false
    }

    private fun isNonRetryableTimeout(cause: Throwable?): Boolean {
        var current = cause
        var depth = 0
        while (current != null && depth < 8) {
            if (
                current is HttpRequestTimeoutException ||
                current is ConnectTimeoutException ||
                current is TimeoutCancellationException
            ) {
                return true
            }
            current = current.cause
            depth++
        }
        return false
    }

    private suspend fun <T> fetchOnce(
        call: ApiCall<T>,
        forceRefresh: Boolean,
    ): ApiResponse<T> {
        val response = try {
            client.get(call.url) {
                timeout { socketTimeoutMillis = requestSocketTimeoutMs }
                if (forceRefresh) {
                    header(HttpHeaders.CacheControl, "no-cache")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw ApiException.ConnectionError(e)
        }

        val status = response.status.value
        val bytes = try {
            response.bodyAsBytes()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            throw ApiException.ConnectionError(e)
        }

        if (status in 200..299) {
            val value = try {
                call.decode(bytes)
            } catch (e: ApiException) {
                throw e
            } catch (e: SerializationException) {
                throw ApiException.InvalidSourceResponse(e.message ?: "Malformed JSON", e)
            } catch (e: IllegalArgumentException) {
                throw ApiException.InvalidSourceResponse(e.message ?: "Invalid payload", e)
            }
            val cacheControl = response.headers[HttpHeaders.CacheControl]
            val ageSeconds = response.headers[HttpHeaders.Age]
                ?.trim()
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
            return ApiResponse(
                value = value,
                bytes = bytes,
                cacheControl = cacheControl,
                ageSeconds = ageSeconds,
            )
        }

        val errorDetail = runCatching {
            json.decodeFromString<ApiErrorBody>(bytes.decodeToString()).error
        }.getOrNull()

        throw when (status) {
            400 -> ApiException.RejectedRequest(status, errorDetail)
            404 -> ApiException.Unavailable(status, errorDetail)
            429 -> ApiException.RateLimited(errorDetail)
            in 500..599 -> ApiException.TemporarySourceFailure(status, errorDetail)
            else -> ApiException.RejectedRequest(status, errorDetail)
        }
    }

    private fun buildUrl(
        segments: List<String>,
        query: List<Pair<String, String>> = emptyList(),
    ): Url {
        val baseSegments = origin.encodedPath.split('/').filter { it.isNotEmpty() }
        val encodedSegments = segments.map { it.encodeURLPathPart() }
        return URLBuilder(origin).apply {
            encodedPathSegments = baseSegments + encodedSegments
            parameters.clear()
            for ((k, v) in query) {
                parameters.append(k, v)
            }
        }.build()
    }
}
