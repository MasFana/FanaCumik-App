package com.masfana.fanacumik.data

import coil3.disk.DiskCache
import com.masfana.fanacumik.domain.CatalogRepository
import com.masfana.fanacumik.platform.currentTimeMillis
import com.masfana.fanacumik.platform.ioDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class CachePolicy(
    val freshTtlMs: Long,
    val diskBacked: Boolean,
) {
    SOURCES(freshTtlMs = 24L * 60 * 60 * 1000L, diskBacked = true),
    LISTING(freshTtlMs = 5L * 60 * 1000L, diskBacked = true),
    DETAILS(freshTtlMs = 60L * 60 * 1000L, diskBacked = true),
    PAGES(freshTtlMs = 10L * 60 * 1000L, diskBacked = true),
}

@Serializable
private data class DiskMetadata(
    val storedAtMs: Long,
    val freshUntilMs: Long,
    val staleUntilMs: Long,
)

private data class RamEntry(
    val value: Any,
    val freshUntilMs: Long,
)

class MangaRepository(
    private val api: MangaApi,
    private val metadataDiskCache: DiskCache?,
    private val scope: CoroutineScope,
    private val shouldDiskCache: () -> Boolean = { true },
    private val localChapterPages: (suspend (source: String, mangaId: String, chapterId: String) -> ChapterPages?)? = null,
    private val onDiskEntryWritten: ((key: String, bytes: Long, label: String) -> Unit)? = null,
    private val onDiskEntryRemoved: ((key: String) -> Unit)? = null,
    private val onSeriesDetailsLoaded: (suspend (source: String, details: MangaDetails) -> Unit)? = null,
    private val onChapterPagesLoaded: (suspend (source: String, chapterId: String, pages: ChapterPages) -> Unit)? = null,
    private val clockMs: () -> Long = { currentTimeMillis() },
) : CatalogRepository {
    private val json = Json { ignoreUnknownKeys = true }
    private val stateMutex = Mutex()
    private val diskMutex = Mutex()

    private val ramCache = LruCache<String, RamEntry>(32)
    private var clearGeneration: Long = 0L

    private class InFlightEntry(
        val key: String,
        val isForced: Boolean,
        val generation: Long,
        val job: Job,
        val deferred: Deferred<RepoResult<Any>>,
        var consumers: Int = 0,
    )

    private val inFlight = HashMap<String, InFlightEntry>()

    /**
     * The source list is static configuration, so a saved copy is what the app opens on: neither a
     * fresh nor an expired one costs a request, and only [forceRefresh] asks the backend again.
     */
    override suspend fun sources(forceRefresh: Boolean): RepoResult<List<Source>> {
        val call = api.sources()
        if (!forceRefresh) {
            val key = call.url.toString()
            stateMutex.withLock { ramCache[key] }?.let { cached ->
                @Suppress("UNCHECKED_CAST")
                return RepoResult(cached.value as List<Source>, isStaleSavedData = true)
            }
            val diskRead = withContext(ioDispatcher) {
                readDiskEntry(key, call.decode, { false }, ignoreExpiry = true)
            }
            val saved = when (diskRead) {
                is DiskRead.Fresh -> diskRead.value
                is DiskRead.Stale -> diskRead.value
                DiskRead.Miss -> null
            }
            if (saved != null) return RepoResult(saved, isStaleSavedData = true)
        }
        return load(call, CachePolicy.SOURCES, forceRefresh) { false }
    }

    override suspend fun latest(source: String, page: Int, forceRefresh: Boolean): RepoResult<List<Manga>> =
        load(api.latest(source, page), CachePolicy.LISTING, forceRefresh) { false }

    override suspend fun search(source: String, query: String, page: Int, forceRefresh: Boolean): RepoResult<List<Manga>> =
        load(api.search(source, query, page), CachePolicy.LISTING, forceRefresh) { false }

    override suspend fun details(
        source: String,
        mangaId: String,
        forceRefresh: Boolean,
    ): RepoResult<MangaDetails> {
        val result = load(api.details(source, mangaId), CachePolicy.DETAILS, forceRefresh) { false }
        if (!result.isStaleSavedData) {
            onSeriesDetailsLoaded?.invoke(source, result.value)
        }
        return result
    }

    /**
     * Cache-only counterpart of [details]: a RAM entry inside its TTL, else a fresh disk entry, never
     * a request. Screens use it to enrich what they already show without generating traffic the user
     * did not ask for; a stale disk entry counts as a miss and waits for an explicit refresh.
     */
    override suspend fun cachedDetails(source: String, mangaId: String): MangaDetails? {
        val call = api.details(source, mangaId)
        val key = call.url.toString()
        val now = clockMs()
        stateMutex.withLock {
            val cached = ramCache[key]
            if (cached != null) {
                if (now < cached.freshUntilMs) return cached.value as MangaDetails
                ramCache.remove(key)
            }
        }
        val diskRead = withContext(ioDispatcher) { readDiskEntry(key, call.decode, { false }) }
        return when (diskRead) {
            is DiskRead.Fresh -> diskRead.value
            else -> null
        }
    }

    override suspend fun pages(
        source: String,
        mangaId: String,
        chapterId: String,
        forceRefresh: Boolean,
    ): RepoResult<ChapterPages> {
        if (!forceRefresh && localChapterPages != null) {
            val local = localChapterPages.invoke(source, mangaId, chapterId)
            if (local != null && local.pages.isNotEmpty()) {
                return RepoResult(local, isStaleSavedData = false)
            }
        }
        val result = load(api.pages(source, chapterId), CachePolicy.PAGES, forceRefresh) { it.pages.isEmpty() }
        if (!result.isStaleSavedData && result.value.pages.isNotEmpty()) {
            onChapterPagesLoaded?.invoke(source, chapterId, result.value)
        }
        return result
    }

    override suspend fun clearAll() {
        val entriesToCancel: List<InFlightEntry>
        stateMutex.withLock {
            clearGeneration += 1L
            ramCache.clear()
            entriesToCancel = inFlight.values.toList()
            inFlight.clear()
        }
        entriesToCancel.forEach { it.job.cancel() }
        diskMutex.withLock {
            runCatching { metadataDiskCache?.clear() }
        }
    }

    override suspend fun diskCacheSizeBytes(): Long = diskMutex.withLock {
        runCatching { metadataDiskCache?.size ?: 0L }.getOrDefault(0L)
    }

    override suspend fun removeDiskEntryByKey(key: String) = removeDiskEntry(key)

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T : Any> load(
        call: ApiCall<T>,
        policy: CachePolicy,
        forceRefresh: Boolean,
        isEmptyValue: (T) -> Boolean,
    ): RepoResult<T> {
        val key = call.url.toString()

        if (!forceRefresh) {
            val now = clockMs()
            stateMutex.withLock {
                val cached = ramCache[key]
                if (cached != null) {
                    if (now < cached.freshUntilMs) {
                        return RepoResult(cached.value as T, isStaleSavedData = false)
                    } else {
                        ramCache.remove(key)
                    }
                }
            }
        }

        val entry = stateMutex.withLock {
            val existing = inFlight[key]
            if (existing != null && (!forceRefresh || existing.isForced) && existing.job.isActive) {
                existing.consumers += 1
                existing
            } else {
                if (existing != null && forceRefresh && !existing.isForced) {
                    inFlight.remove(key)
                    if (existing.consumers == 0) existing.job.cancel()
                }
                val startGen = clearGeneration
                val job = Job(scope.coroutineContext[Job])
                lateinit var created: InFlightEntry
                val deferred = scope.async(ioDispatcher + job) {
                    executeLoad(
                        key = key,
                        call = call,
                        policy = policy,
                        forceRefresh = forceRefresh,
                        startGeneration = startGen,
                        isEmptyValue = isEmptyValue,
                    ) as RepoResult<Any>
                }
                created = InFlightEntry(
                    key = key,
                    isForced = forceRefresh,
                    generation = startGen,
                    job = job,
                    deferred = deferred,
                    consumers = 1,
                )
                inFlight[key] = created
                deferred.invokeOnCompletion {
                    scope.launch {
                        stateMutex.withLock {
                            if (inFlight[key] === created) {
                                inFlight.remove(key)
                            }
                        }
                    }
                }
                created
            }
        }

        return try {
            entry.deferred.await() as RepoResult<T>
        } finally {
            withContext(NonCancellable) {
                val shouldCancel = stateMutex.withLock {
                    entry.consumers = (entry.consumers - 1).coerceAtLeast(0)
                    if (entry.consumers == 0 && entry.job.isActive) {
                        if (inFlight[key] === entry) {
                            inFlight.remove(key)
                        }
                        true
                    } else {
                        false
                    }
                }
                if (shouldCancel) {
                    entry.job.cancel()
                }
            }
        }
    }

    private suspend fun <T : Any> executeLoad(
        key: String,
        call: ApiCall<T>,
        policy: CachePolicy,
        forceRefresh: Boolean,
        startGeneration: Long,
        isEmptyValue: (T) -> Boolean,
    ): RepoResult<T> {
        var staleFallback: T? = null
        if (policy.diskBacked && !forceRefresh) {
            val diskRead = readDiskEntry(key, call.decode, isEmptyValue)
            when (diskRead) {
                is DiskRead.Fresh -> {
                    stateMutex.withLock {
                        if (clearGeneration == startGeneration) {
                            ramCache[key] = RamEntry(diskRead.value, diskRead.freshUntilMs)
                        }
                    }
                    return RepoResult(diskRead.value, isStaleSavedData = false)
                }
                is DiskRead.Stale -> staleFallback = diskRead.value
                DiskRead.Miss -> Unit
            }
        }

        return try {
            val response = api.fetch(call, forceRefresh = forceRefresh)
            val now = clockMs()
            val directives = parseCacheDirectives(response.cacheControl, response.ageSeconds)
            val empty = isEmptyValue(response.value)

            val genMatches = stateMutex.withLock { clearGeneration == startGeneration }
            if (genMatches) {
                if (directives.noStore || empty) {
                    stateMutex.withLock { ramCache.remove(key) }
                    if (policy.diskBacked) {
                        removeDiskEntry(key)
                    }
                } else {
                    val freshTtl = directives.effectiveMaxAgeMs
                        ?.let { minOf(policy.freshTtlMs, it) }
                        ?: policy.freshTtlMs
                    val freshUntilMs = if (directives.noCache) now else now + freshTtl
                    if (freshUntilMs > now) {
                        stateMutex.withLock {
                            if (clearGeneration == startGeneration) {
                                ramCache[key] = RamEntry(response.value, freshUntilMs)
                            }
                        }
                    }
                    // The source list stays on disk even with auto-cache off: it is configuration the
                    // app cannot start without, not content the reader chose to cache.
                    if (policy.diskBacked && (shouldDiskCache() || policy == CachePolicy.SOURCES)) {
                        val staleUntilMs = if (directives.allowStaleFallback) {
                            now + STALE_FALLBACK_WINDOW_MS
                        } else {
                            0L
                        }
                        val written = writeDiskEntry(
                            key = key,
                            bytes = response.bytes,
                            metadata = DiskMetadata(
                                storedAtMs = now,
                                freshUntilMs = freshUntilMs,
                                staleUntilMs = staleUntilMs,
                            ),
                            expectedGeneration = startGeneration,
                        )
                        if (written) {
                            onDiskEntryWritten?.invoke(key, response.bytes.size.toLong(), call.url.encodedPath)
                        }
                    }
                }
            }
            RepoResult(response.value, isStaleSavedData = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException.Unavailable) {
            stateMutex.withLock { ramCache.remove(key) }
            if (policy.diskBacked) {
                removeDiskEntry(key)
            }
            throw e
        } catch (e: ApiException) {
            val offline = e is ApiException.ConnectionError || e is ApiException.TemporarySourceFailure
            // A forced refresh skips the disk read above, so a reload while offline still answers
            // from the last saved copy instead of blanking the screen.
            if (offline && staleFallback == null && policy.diskBacked) {
                staleFallback = when (val diskRead = readDiskEntry(key, call.decode, isEmptyValue)) {
                    is DiskRead.Fresh -> diskRead.value
                    is DiskRead.Stale -> diskRead.value
                    DiskRead.Miss -> null
                }
            }
            val fallback = staleFallback
            if (offline && fallback != null) {
                RepoResult(fallback, isStaleSavedData = true)
            } else {
                throw e
            }
        }
    }

    private sealed interface DiskRead<out T> {
        data class Fresh<T>(val value: T, val freshUntilMs: Long) : DiskRead<T>
        data class Stale<T>(val value: T) : DiskRead<T>
        data object Miss : DiskRead<Nothing>
    }

    private suspend fun <T : Any> readDiskEntry(
        key: String,
        decode: (ByteArray) -> T,
        isEmptyValue: (T) -> Boolean,
        ignoreExpiry: Boolean = false,
    ): DiskRead<T> {
        val cache = metadataDiskCache ?: return DiskRead.Miss
        var readFailure = false
        val rawPair: Pair<String, ByteArray>? = diskMutex.withLock {
            val snapshot = runCatching { cache.openSnapshot(key) }.getOrNull() ?: return@withLock null
            try {
                snapshot.use { snap ->
                    val fs = cache.fileSystem
                    val metaText = fs.read(snap.metadata) { readUtf8() }
                    val dataBytes = fs.read(snap.data) { readByteArray() }
                    metaText to dataBytes
                }
            } catch (_: Throwable) {
                readFailure = true
                runCatching { cache.remove(key) }
                null
            }
        }
        if (readFailure || rawPair == null) return DiskRead.Miss

        val (metaText, dataBytes) = rawPair
        var deleteCorrupt = false
        val result: DiskRead<T> = try {
            val meta = json.decodeFromString<DiskMetadata>(metaText)
            val value = decode(dataBytes)
            if (isEmptyValue(value)) {
                deleteCorrupt = true
                DiskRead.Miss
            } else {
                val now = clockMs()
                when {
                    ignoreExpiry -> DiskRead.Fresh(value, meta.freshUntilMs)
                    now < meta.freshUntilMs -> DiskRead.Fresh(value, meta.freshUntilMs)
                    meta.staleUntilMs > 0L && now < meta.staleUntilMs -> DiskRead.Stale(value)
                    else -> DiskRead.Miss
                }
            }
        } catch (_: Throwable) {
            deleteCorrupt = true
            DiskRead.Miss
        }
        if (deleteCorrupt) {
            diskMutex.withLock {
                runCatching { cache.remove(key) }
            }
        }
        return result
    }

    private suspend fun writeDiskEntry(
        key: String,
        bytes: ByteArray,
        metadata: DiskMetadata,
        expectedGeneration: Long,
    ): Boolean {
        val cache = metadataDiskCache ?: return false
        val metaJson = json.encodeToString(DiskMetadata.serializer(), metadata)
        return diskMutex.withLock {
            val stillValid = stateMutex.withLock { clearGeneration == expectedGeneration }
            if (!stillValid) return@withLock false
            val editor = runCatching { cache.openEditor(key) }.getOrNull() ?: return@withLock false
            try {
                val fs = cache.fileSystem
                fs.write(editor.metadata) {
                    writeUtf8(metaJson)
                }
                fs.write(editor.data) {
                    write(bytes)
                }
                val commitValid = stateMutex.withLock { clearGeneration == expectedGeneration }
                if (commitValid) {
                    editor.commit()
                    true
                } else {
                    editor.abort()
                    false
                }
            } catch (_: Throwable) {
                runCatching { editor.abort() }
                false
            }
        }
    }

    private suspend fun removeDiskEntry(key: String) {
        diskMutex.withLock {
            runCatching { metadataDiskCache?.remove(key) }
        }
        onDiskEntryRemoved?.invoke(key)
    }

    private data class CacheDirectives(
        val noStore: Boolean,
        val noCache: Boolean,
        val effectiveMaxAgeMs: Long?,
        val allowStaleFallback: Boolean,
    )

    private fun parseCacheDirectives(cacheControl: String?, ageSeconds: Long?): CacheDirectives {
        if (cacheControl.isNullOrBlank()) {
            return CacheDirectives(
                noStore = false,
                noCache = false,
                effectiveMaxAgeMs = null,
                allowStaleFallback = true,
            )
        }
        var noStore = false
        var noCache = false
        var mustRevalidate = false
        var maxAgeSec: Long? = null

        for (rawPart in cacheControl.split(',')) {
            val part = rawPart.trim().lowercase()
            when {
                part == "no-store" -> noStore = true
                part == "no-cache" || part.startsWith("no-cache=") -> noCache = true
                part == "must-revalidate" -> mustRevalidate = true
                part.startsWith("max-age=") -> {
                    val value = part.removePrefix("max-age=").trim().trim('"').toLongOrNull()
                    if (value != null) {
                        maxAgeSec = value.coerceAtLeast(0L)
                    }
                }
            }
        }

        val effectiveMaxAgeMs = maxAgeSec?.let { maxSec ->
            val age = (ageSeconds ?: 0L).coerceAtLeast(0L)
            (maxSec - age).coerceAtLeast(0L) * 1000L
        }

        val allowStale = !noStore && !noCache && !mustRevalidate && (maxAgeSec == null || maxAgeSec > 0L)
        return CacheDirectives(
            noStore = noStore,
            noCache = noCache,
            effectiveMaxAgeMs = effectiveMaxAgeMs,
            allowStaleFallback = allowStale,
        )
    }

    companion object {
        const val METADATA_CACHE_MAX_BYTES: Long = 16L * 1024L * 1024L
        const val STALE_FALLBACK_WINDOW_MS: Long = 7L * 24L * 60L * 60L * 1000L
    }
}

/** Access-order LRU; LinkedHashMap's accessOrder constructor is JVM-only. */
class LruCache<K, V>(private val capacity: Int) {
    private val map = LinkedHashMap<K, V>(capacity)

    operator fun get(key: K): V? {
        val value = map.remove(key) ?: return null
        map[key] = value
        return value
    }

    operator fun set(key: K, value: V) {
        map.remove(key)
        map[key] = value
        while (map.size > capacity) {
            val oldest = map.keys.firstOrNull() ?: break
            map.remove(oldest)
        }
    }

    fun remove(key: K) {
        map.remove(key)
    }

    fun clear() = map.clear()
}
