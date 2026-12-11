package com.masfana.fanacumik.cache

import androidx.compose.runtime.Immutable
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import com.masfana.fanacumik.data.CachedImageCategory
import com.masfana.fanacumik.data.CachedImageRecord
import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.ChapterManifestRecord
import com.masfana.fanacumik.data.ChapterPages
import com.masfana.fanacumik.data.DanglingPruneResult
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.ImageUrls
import com.masfana.fanacumik.data.MangaDetails
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.data.MangaManifestRecord
import com.masfana.fanacumik.data.MangaRepository
import com.masfana.fanacumik.data.ManifestCacheStore
import com.masfana.fanacumik.platform.currentTimeMillis
import com.masfana.fanacumik.platform.ioDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
import kotlin.concurrent.Volatile
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal data class LocalChapterDiskRecord(
    val relDir: String,
    val manifestText: String?,
    val isComplete: Boolean,
    val totalBytes: Long,
    val fileSizesByName: Map<String, Long>,
    val updatedAtMs: Long,
)

/** Append-only local file writer; [commit] publishes it atomically, [abort] discards it. */
internal interface LocalFileSink {
    suspend fun write(bytes: ByteArray, offset: Int, length: Int)
    suspend fun commit(): Long
    suspend fun abort()
}

internal interface LocalStorageBridge {
    val supportsDisk: Boolean
    fun localChapterRelDir(sourceId: String, mangaId: String, chapterId: String): String
    fun localMangaRelDir(sourceId: String, mangaId: String): String
    suspend fun pruneDanglingLocalFiles(
        activeChapterRelDirs: Set<String>,
        expectedFilesByRelDir: Map<String, Set<String>>,
        protectedRelDirs: Set<String>,
    ): Int
    suspend fun writeLocalFile(relativePath: String, bytes: ByteArray): Boolean
    suspend fun openLocalFileSink(relativePath: String): LocalFileSink?
    suspend fun readLocalText(relativePath: String): String?
    suspend fun readLocalBytes(relativePath: String): ByteArray?
    suspend fun localFileSize(relativePath: String): Long?
    suspend fun listLocalDir(relativeDir: String): List<Pair<String, Long>>
    suspend fun copyFileToLocal(sourceAbsPath: String, destRelativePath: String): Long
    suspend fun deleteLocalPath(relativePath: String): Boolean
    suspend fun clearAllLocalFiles()
    fun resolveLocalFileUri(relativePath: String): String?
    fun resolveLocalFilePath(relativePath: String): String?
    suspend fun scanLocalChapters(): List<LocalChapterDiskRecord>
}

internal expect fun createLocalStorageBridge(
    dataDirPath: String,
    cacheDirPath: String,
): LocalStorageBridge

internal fun safePathSegment(raw: String): String {
    val cleaned = buildString(raw.length.coerceAtMost(48)) {
        var lastWasUnderscore = false
        for (ch in raw) {
            val ok = ch in 'A'..'Z' ||
                ch in 'a'..'z' ||
                ch in '0'..'9' ||
                ch == '.' ||
                ch == '_' ||
                ch == '-'
            val mapped = if (ok) ch else '_'
            if (mapped == '_') {
                if (!lastWasUnderscore && isNotEmpty()) {
                    append('_')
                    lastWasUnderscore = true
                }
            } else {
                append(mapped)
                lastWasUnderscore = false
            }
            if (length >= 48) break
        }
    }.trim('.', '_')
    val prefix = if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "item" else cleaned
    return "${prefix}_${fnv1a32Hex(raw)}"
}

private fun fnv1a32Hex(input: String): String {
    var hash = 0x811c9dc5.toInt()
    for (byte in input.encodeToByteArray()) {
        hash = hash xor (byte.toInt() and 0xff)
        hash *= 0x01000193
    }
    return hash.toUInt().toString(16).padStart(8, '0')
}

@Serializable
internal data class LocalPageEntry(
    val index: Int,
    val url: String,
    val relPath: String,
    val bytes: Long,
    val widthPx: Int = 0,
    val heightPx: Int = 0,
)

@Serializable
internal data class LocalChapterManifest(
    val sourceId: String,
    val mangaId: String,
    val mangaTitle: String,
    val coverUrl: String,
    val chapterId: String,
    val chapterTitle: String,
    val chapterNumber: Double,
    val totalPages: Int,
    val pages: List<LocalPageEntry>,
    val updatedAtMs: Long = 0L,
)

internal enum class OtherCacheCategory {
    COVER,
    METADATA,
    SYSTEM,
}

internal data class CachedImageEntry(
    val pageIndex: Int,
    val url: String,
    val diskKey: String?,
    val localRelPath: String?,
    val localUri: String?,
    val bytes: Long,
    val widthPx: Int,
    val heightPx: Int,
    val cachedAtMs: Long,
    val isLocal: Boolean,
)

internal data class CachedChapterGroup(
    val sourceId: String,
    val mangaId: String,
    val chapterId: String,
    val chapterTitle: String,
    val chapterNumber: Double,
    val totalPages: Int,
    val cachedPages: Int,
    val totalBytes: Long,
    val isLocalComplete: Boolean,
    val updatedAtMs: Long,
    val images: List<CachedImageEntry>,
    val historyProgress: HistoryCheckpoint? = null,
)

internal data class CachedSeriesGroup(
    val sourceId: String,
    val mangaId: String,
    val title: String,
    val coverUrl: String,
    val coverBytes: Long,
    val detailsMetadataBytes: Long,
    val totalBytes: Long,
    val localChapterCount: Int,
    val autoChapterCount: Int,
    val updatedAtMs: Long,
    val chapters: List<CachedChapterGroup>,
)

internal data class CachedOtherEntry(
    val key: String,
    val category: OtherCacheCategory,
    val label: String,
    val subtitle: String,
    val bytes: Long,
    val cachedAtMs: Long,
    val diskKey: String?,
)

@Immutable
internal data class CacheSnapshot(
    val seriesGroups: List<CachedSeriesGroup>,
    val otherEntries: List<CachedOtherEntry>,
    val localBytes: Long,
    val autoImageBytes: Long,
    val metadataBytes: Long,
    val otherSystemBytes: Long,
    val totalBytes: Long,
    val maxCacheBytes: Long,
    val supportsLocalDisk: Boolean,
)

/** One offline chapter download. Counters live with the state that owns them. */
internal sealed interface ChapterDownloadState {
    data class Running(val downloadedPages: Int, val totalPages: Int) : ChapterDownloadState
    data class Completed(val downloadedPages: Int, val totalPages: Int) : ChapterDownloadState
    data class Failed(
        val message: String,
        val downloadedPages: Int = 0,
        val totalPages: Int = 0,
    ) : ChapterDownloadState
}

internal data class ChapterDownloadProgress(
    val chapterId: String,
    val state: ChapterDownloadState,
) {
    val downloadedPages: Int
        get() = when (val s = state) {
            is ChapterDownloadState.Running -> s.downloadedPages
            is ChapterDownloadState.Completed -> s.downloadedPages
            is ChapterDownloadState.Failed -> s.downloadedPages
        }
    val totalPages: Int
        get() = when (val s = state) {
            is ChapterDownloadState.Running -> s.totalPages
            is ChapterDownloadState.Completed -> s.totalPages
            is ChapterDownloadState.Failed -> s.totalPages
        }
    val isRunning: Boolean get() = state is ChapterDownloadState.Running
    val isCompleted: Boolean get() = state is ChapterDownloadState.Completed
    val error: String? get() = (state as? ChapterDownloadState.Failed)?.message
}

internal data class ChapterDownloadKey(
    val mangaKey: MangaKey,
    val chapterId: String,
)

internal class CacheManager(
    private val bridge: LocalStorageBridge,
    private val manifestStore: ManifestCacheStore,
    private val scope: CoroutineScope,
    private val imageDiskCacheProvider: () -> DiskCache?,
    private val memoryCacheProvider: () -> MemoryCache?,
    private val metadataDiskCacheProvider: () -> DiskCache?,
    private val repositoryProvider: () -> MangaRepository,
    private val httpClient: HttpClient,
    private val clockMs: () -> Long = { currentTimeMillis() },
    /** Called after a chapter's pages are fully saved; lets history list a manga saved before it was read. */
    private val onChapterDownloaded: suspend (LocalChapterManifest) -> Unit = {},
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private sealed interface PendingOp {
        data class UpsertReaderPage(
            val record: CachedImageRecord,
            val mangaTitle: String,
            val coverUrl: String,
            val chapterTitle: String,
            val chapterNumber: Double,
        ) : PendingOp

        data class UpsertRecord(
            val record: CachedImageRecord,
        ) : PendingOp

        data class RemoveMetadata(
            val key: String,
        ) : PendingOp

        data class Flush(
            val ack: CompletableDeferred<Unit>,
        ) : PendingOp
    }

    val supportsLocalDisk: Boolean
        get() = bridge.supportsDisk

    private val localWarmMutex = Mutex()
    private val downloads = ChapterDownloadRegistry()
    private val chapterDownloadSemaphore = Semaphore(MAX_CONCURRENT_CHAPTER_DOWNLOADS)
    private val pendingOps = Channel<PendingOp>(Channel.UNLIMITED)

    @Volatile
    private var localPagePathByKey: Map<String, String> = emptyMap()

    @Volatile
    private var localChapterDirByKey: Map<String, String> = emptyMap()

    @Volatile
    private var localWarmed: Boolean = false

    val localCompletedChapters: StateFlow<Map<MangaKey, Map<String, ChapterDownloadProgress>>> =
        downloads.completed

    val downloadProgress: StateFlow<Map<ChapterDownloadKey, ChapterDownloadProgress>> =
        downloads.progress

    private val drainJob: Job = scope.launch(ioDispatcher) {
        drainPendingLoop()
    }.apply {
        invokeOnCompletion {
            while (true) {
                val op = pendingOps.tryReceive().getOrNull() ?: break
                if (op is PendingOp.Flush) {
                    op.ack.cancel()
                }
            }
        }
    }

    suspend fun warmLocalIndex() {
        if (localWarmed) return
        if (!bridge.supportsDisk) {
            localWarmed = true
            return
        }
        localWarmMutex.withLock {
            if (localWarmed) return
            withContext(ioDispatcher) {
                flushPendingRecords()
                val records = runCatching { bridge.scanLocalChapters() }.getOrDefault(emptyList())
                val existingMangas = manifestStore.listAllMangaManifests()
                    .associateBy { it.sourceId to it.mangaId }
                val existingChapters = manifestStore.listAllChapterManifests()
                    .associateBy { Triple(it.sourceId, it.mangaId, it.chapterId) }
                val existingLocalByKey = manifestStore.listAllCachedImages()
                    .filter { it.isLocal }
                    .associateBy { it.diskKey }
                val localRecordByRelDir = HashMap<String, CachedImageRecord>()
                for (rec in existingLocalByKey.values) {
                    val relDir = rec.localRelPath?.substringBeforeLast('/') ?: continue
                    if (relDir !in localRecordByRelDir) localRecordByRelDir[relDir] = rec
                }

                val parsedManifests = records.map { rec ->
                    val manifest = synthesizeWarmedManifest(
                        rec = rec,
                        localRecordByRelDir = localRecordByRelDir,
                        existingMangas = existingMangas,
                        existingChapters = existingChapters,
                        existingLocalByKey = existingLocalByKey,
                    ) ?: rec.manifestText?.let { text ->
                        runCatching { json.decodeFromString(LocalChapterManifest.serializer(), text) }.getOrNull()
                    }
                    rec to manifest
                }

                val newPagePaths = HashMap<String, String>()
                val newChapterDirs = HashMap<String, String>()
                val completedByManga = LinkedHashMap<MangaKey, LinkedHashMap<String, ChapterDownloadProgress>>()
                val recordsToUpsert = ArrayList<CachedImageRecord>()

                for ((rec, manifest) in parsedManifests) {
                    if (manifest == null) continue
                    newChapterDirs[chapterLookupKey(manifest.sourceId, manifest.mangaId, manifest.chapterId)] = rec.relDir

                    val sortedPages = manifest.pages.sortedBy { it.index }
                    var validPages = 0
                    val validEntries = ArrayList<Pair<LocalPageEntry, Long>>(sortedPages.size)
                    for (page in sortedPages) {
                        val absPath = bridge.resolveLocalFilePath(page.relPath)
                        if (absPath != null) {
                            newPagePaths[pageLookupKey(manifest.sourceId, manifest.mangaId, manifest.chapterId, page.index)] = absPath
                            val fileName = page.relPath.substringAfterLast('/')
                            val diskBytes = rec.fileSizesByName[fileName] ?: page.bytes
                            validEntries.add(page to diskBytes)
                            validPages += 1
                        }
                    }

                    val expectedPages = manifest.totalPages.coerceAtLeast(manifest.pages.size)
                    val allPresent = rec.isComplete && manifest.pages.isNotEmpty() && validPages >= manifest.pages.size
                    if (allPresent) {
                        val mangaKey = MangaKey(manifest.sourceId, manifest.mangaId)
                        val chapterMap = completedByManga.getOrPut(mangaKey) { LinkedHashMap() }
                        chapterMap[manifest.chapterId] = ChapterDownloadProgress(
                            chapterId = manifest.chapterId,
                            state = ChapterDownloadState.Completed(
                                downloadedPages = validPages,
                                totalPages = expectedPages,
                            ),
                        )

                        val updatedAt = rec.updatedAtMs.coerceAtLeast(manifest.updatedAtMs)
                        val existingManga = existingMangas[manifest.sourceId to manifest.mangaId]
                        if (existingManga == null) {
                            manifestStore.upsertMangaManifest(
                                MangaManifestRecord(
                                    sourceId = manifest.sourceId,
                                    mangaId = manifest.mangaId,
                                    title = manifest.mangaTitle.ifBlank { manifest.mangaId },
                                    coverUrl = manifest.coverUrl,
                                    description = "",
                                    updatedAtMs = updatedAt,
                                ),
                            )
                        }
                        val chapTriple = Triple(manifest.sourceId, manifest.mangaId, manifest.chapterId)
                        val existingChapter = existingChapters[chapTriple]
                        if (existingChapter == null || existingChapter.pageUrls.isEmpty()) {
                            manifestStore.syncChapterPages(
                                sourceId = manifest.sourceId,
                                mangaId = manifest.mangaId,
                                chapterId = manifest.chapterId,
                                chapterTitle = manifest.chapterTitle,
                                chapterNumber = manifest.chapterNumber,
                                pageUrls = sortedPages.map { it.url },
                                updatedAtMs = updatedAt,
                            )
                        }

                        for ((page, diskBytes) in validEntries) {
                            val dk = localPageDiskKey(manifest.sourceId, manifest.mangaId, manifest.chapterId, page.index)
                            val existingImg = existingLocalByKey[dk]
                            if (existingImg == null ||
                                existingImg.localRelPath != page.relPath ||
                                existingImg.bytes != diskBytes ||
                                existingImg.url != page.url
                            ) {
                                recordsToUpsert.add(
                                    CachedImageRecord(
                                        diskKey = dk,
                                        sourceId = manifest.sourceId,
                                        mangaId = manifest.mangaId,
                                        chapterId = manifest.chapterId,
                                        pageIndex = page.index,
                                        url = page.url,
                                        category = CachedImageCategory.PAGE,
                                        bytes = diskBytes,
                                        widthPx = if (page.widthPx > 0) page.widthPx else (existingImg?.widthPx ?: 0),
                                        heightPx = if (page.heightPx > 0) page.heightPx else (existingImg?.heightPx ?: 0),
                                        isLocal = true,
                                        localRelPath = page.relPath,
                                        cachedAtMs = existingImg?.cachedAtMs ?: updatedAt,
                                    ),
                                )
                            }
                        }
                    }
                }

                if (recordsToUpsert.isNotEmpty()) {
                    manifestStore.upsertCachedImages(recordsToUpsert)
                }

                localPagePathByKey = newPagePaths
                localChapterDirByKey = newChapterDirs
                downloads.mergeCompleted(completedByManga)
                localWarmed = true
            }
        }
    }

    suspend fun totalCacheBytes(): Long = withContext(ioDispatcher) {
        flushPendingRecords()
        val totals = manifestStore.cachedImageByteTotals()
        val accounted = totals.autoBytes + totals.metadataBytes
        val diskBytes = runCatching {
            (imageDiskCacheProvider()?.size ?: 0L) + (metadataDiskCacheProvider()?.size ?: 0L)
        }.getOrDefault(0L)
        totals.localBytes + maxOf(accounted, diskBytes)
    }

    private fun synthesizeWarmedManifest(
        rec: LocalChapterDiskRecord,
        localRecordByRelDir: Map<String, CachedImageRecord>,
        existingMangas: Map<Pair<String, String>, MangaManifestRecord>,
        existingChapters: Map<Triple<String, String, String>, ChapterManifestRecord>,
        existingLocalByKey: Map<String, CachedImageRecord>,
    ): LocalChapterManifest? {
        val anchor = localRecordByRelDir[rec.relDir] ?: return null
        val sourceId = anchor.sourceId
        val mangaId = anchor.mangaId
        val chapterId = anchor.chapterId
        val manga = existingMangas[sourceId to mangaId] ?: return null
        val chapter = existingChapters[Triple(sourceId, mangaId, chapterId)] ?: return null
        val pageUrls = chapter.pageUrls
        if (pageUrls.isEmpty()) return null
        if (chapter.pageCount != rec.fileSizesByName.size) return null
        if (chapter.updatedAtMs < rec.updatedAtMs) return null
        for (i in pageUrls.indices) {
            if (pageFileName(i) !in rec.fileSizesByName) return null
        }
        return LocalChapterManifest(
            sourceId = sourceId,
            mangaId = mangaId,
            mangaTitle = manga.title.ifBlank { mangaId },
            coverUrl = manga.coverUrl,
            chapterId = chapterId,
            chapterTitle = chapter.chapterTitle,
            chapterNumber = chapter.chapterNumber,
            totalPages = chapter.pageCount,
            pages = List(pageUrls.size) { i ->
                val fileName = pageFileName(i)
                val existing = existingLocalByKey[localPageDiskKey(sourceId, mangaId, chapterId, i)]
                LocalPageEntry(
                    index = i,
                    url = pageUrls[i],
                    relPath = "${rec.relDir}/$fileName",
                    bytes = rec.fileSizesByName.getValue(fileName),
                    widthPx = existing?.widthPx ?: 0,
                    heightPx = existing?.heightPx ?: 0,
                )
            },
            updatedAtMs = chapter.updatedAtMs,
        )
    }

    fun resolveLocalPagePath(sourceId: String, mangaId: String, chapterId: String, pageIndex: Int): String? =
        localPagePathByKey[pageLookupKey(sourceId, mangaId, chapterId, pageIndex)]

    suspend fun readLocalChapterPages(sourceId: String, mangaId: String, chapterId: String): ChapterPages? =
        withContext(ioDispatcher) {
            if (!bridge.supportsDisk) return@withContext null
            if (!localWarmed) {
                warmLocalIndex()
            }
            val relDir = localChapterDirByKey[chapterLookupKey(sourceId, mangaId, chapterId)] ?: return@withContext null
            if (bridge.readLocalText("$relDir/.complete") == null) return@withContext null

            val manifestText = bridge.readLocalText("$relDir/manifest.json")
            val diskManifest = manifestText?.let {
                runCatching { json.decodeFromString(LocalChapterManifest.serializer(), it) }.getOrNull()
            }
            if (diskManifest != null && diskManifest.pages.isNotEmpty()) {
                val sortedPages = diskManifest.pages.sortedBy { it.index }
                val updatedPaths = HashMap<String, String>(sortedPages.size)
                for (page in sortedPages) {
                    val absPath = bridge.resolveLocalFilePath(page.relPath) ?: return@withContext null
                    updatedPaths[pageLookupKey(diskManifest.sourceId, diskManifest.mangaId, diskManifest.chapterId, page.index)] = absPath
                }
                localPagePathByKey = localPagePathByKey + updatedPaths
                return@withContext ChapterPages(
                    id = diskManifest.chapterId,
                    pages = sortedPages.map { it.url },
                )
            }

            val storedChapter = manifestStore.getChapterManifest(sourceId, chapterId) ?: return@withContext null
            if (storedChapter.pageUrls.isEmpty()) return@withContext null
            val updatedPaths = HashMap<String, String>(storedChapter.pageUrls.size)
            for (index in storedChapter.pageUrls.indices) {
                val relPath = "$relDir/${pageFileName(index)}"
                val absPath = bridge.resolveLocalFilePath(relPath) ?: return@withContext null
                updatedPaths[pageLookupKey(sourceId, mangaId, chapterId, index)] = absPath
            }
            localPagePathByKey = localPagePathByKey + updatedPaths
            ChapterPages(id = storedChapter.chapterId, pages = storedChapter.pageUrls)
        }

    suspend fun readOfflineSeriesDetails(sourceId: String, mangaId: String): MangaDetails? {
        flushPendingRecords()
        if (bridge.supportsDisk && !localWarmed) {
            warmLocalIndex()
        }
        val manga = manifestStore.getMangaManifest(sourceId, mangaId) ?: return null
        val chapters = manifestStore.listChaptersForManga(sourceId, mangaId)
        return MangaDetails(
            id = manga.mangaId,
            title = manga.title,
            cover = manga.coverUrl,
            sourceId = manga.sourceId,
            description = manga.description,
            authors = manga.authors,
            status = manga.status,
            genres = manga.genres,
            chapters = chapters.map { ch ->
                Chapter(
                    id = ch.chapterId,
                    title = ch.chapterTitle,
                    number = ch.chapterNumber,
                    date = "",
                    ago = "",
                )
            },
        )
    }

    suspend fun syncSeriesManifest(sourceId: String, details: MangaDetails) {
        flushPendingRecords()
        val now = clockMs()
        val manga = MangaManifestRecord(
            sourceId = sourceId,
            mangaId = details.id,
            title = details.title,
            coverUrl = details.cover,
            description = details.description,
            authors = details.authors,
            status = details.status,
            genres = details.genres,
            updatedAtMs = now,
        )
        val chapters = details.chapters.mapIndexed { idx, ch ->
            ChapterManifestRecord(
                sourceId = sourceId,
                mangaId = details.id,
                chapterId = ch.id,
                chapterTitle = ch.title,
                chapterNumber = ch.number,
                sortOrder = idx,
                pageUrls = emptyList(),
                pageCount = 0,
                updatedAtMs = now,
            )
        }
        val result = manifestStore.syncSeriesChapters(manga, chapters)
        removeImageDiskKeys(result.removedDiskKeys)
        for (relPath in result.removedLocalRelPaths) {
            bridge.deleteLocalPath(relPath)
        }
        if (result.removedChapterIds.isNotEmpty()) {
            val mangaKey = MangaKey(sourceId, details.id)
            for (chapterId in result.removedChapterIds) {
                removeChapterProgress(mangaKey, chapterId)
            }
        }
    }

    suspend fun syncChapterManifest(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        chapterTitle: String,
        chapterNumber: Double,
        pageUrls: List<String>,
    ) {
        flushPendingRecords()
        val diff = manifestStore.syncChapterPages(
            sourceId = sourceId,
            mangaId = mangaId,
            chapterId = chapterId,
            chapterTitle = chapterTitle,
            chapterNumber = chapterNumber,
            pageUrls = pageUrls,
            updatedAtMs = clockMs(),
        )
        removeImageDiskKeys(diff.removedOrChangedDiskKeys)
        if (diff.removedLocalRelPaths.isNotEmpty()) {
            for (relPath in diff.removedLocalRelPaths) {
                bridge.deleteLocalPath(relPath)
            }
            val relDir = localChapterDirByKey[chapterLookupKey(sourceId, mangaId, chapterId)]
                ?: bridge.localChapterRelDir(sourceId, mangaId, chapterId)
            bridge.deleteLocalPath("$relDir/.complete")
            val prefix = "$sourceId|$mangaId|$chapterId|"
            localPagePathByKey = localPagePathByKey.filterKeys { !it.startsWith(prefix) }
            removeChapterProgress(MangaKey(sourceId, mangaId), chapterId)
        }
    }

    fun recordReaderPageCached(
        sourceId: String,
        mangaId: String,
        mangaTitle: String,
        coverUrl: String,
        chapterId: String,
        chapterTitle: String,
        chapterNumber: Double,
        totalPages: Int,
        pageIndex: Int,
        url: String,
        diskKey: String,
        bytes: Long,
        widthPx: Int,
        heightPx: Int,
    ) {
        val now = clockMs()
        pendingOps.trySend(
            PendingOp.UpsertReaderPage(
                record = CachedImageRecord(
                    diskKey = diskKey,
                    sourceId = sourceId,
                    mangaId = mangaId,
                    chapterId = chapterId,
                    pageIndex = pageIndex,
                    url = url,
                    category = CachedImageCategory.PAGE,
                    bytes = bytes.coerceAtLeast(0L),
                    widthPx = widthPx.coerceAtLeast(0),
                    heightPx = heightPx.coerceAtLeast(0),
                    isLocal = false,
                    localRelPath = null,
                    cachedAtMs = now,
                ),
                mangaTitle = mangaTitle,
                coverUrl = coverUrl,
                chapterTitle = chapterTitle,
                chapterNumber = chapterNumber,
            ),
        )
    }

    fun recordOtherImageCached(
        url: String,
        diskKey: String,
        bytes: Long,
        category: OtherCacheCategory = OtherCacheCategory.COVER,
        label: String = "",
    ) {
        val now = clockMs()
        val mappedCategory = when (category) {
            OtherCacheCategory.COVER -> CachedImageCategory.COVER
            OtherCacheCategory.METADATA -> CachedImageCategory.METADATA
            OtherCacheCategory.SYSTEM -> CachedImageCategory.OTHER
        }
        pendingOps.trySend(
            PendingOp.UpsertRecord(
                CachedImageRecord(
                    diskKey = diskKey,
                    sourceId = "",
                    mangaId = "",
                    chapterId = "",
                    pageIndex = -1,
                    url = url,
                    category = mappedCategory,
                    bytes = bytes.coerceAtLeast(0L),
                    widthPx = 0,
                    heightPx = 0,
                    isLocal = false,
                    localRelPath = null,
                    cachedAtMs = now,
                    label = label.ifBlank { url },
                    subtitle = url,
                ),
            ),
        )
    }

    fun recordMetadataCached(
        key: String,
        bytes: Long,
        label: String,
        sourceId: String? = null,
        mangaId: String? = null,
    ) {
        val now = clockMs()
        pendingOps.trySend(
            PendingOp.UpsertRecord(
                CachedImageRecord(
                    diskKey = key,
                    sourceId = sourceId.orEmpty(),
                    mangaId = mangaId.orEmpty(),
                    chapterId = "",
                    pageIndex = -1,
                    url = "",
                    category = CachedImageCategory.METADATA,
                    bytes = bytes.coerceAtLeast(0L),
                    widthPx = 0,
                    heightPx = 0,
                    isLocal = false,
                    localRelPath = null,
                    cachedAtMs = now,
                    label = label.ifBlank { key },
                    subtitle = key,
                ),
            ),
        )
    }

    fun removeMetadataRecord(key: String) {
        pendingOps.trySend(PendingOp.RemoveMetadata(key))
    }

    fun enqueueLocalChapter(
        mangaKey: MangaKey,
        mangaTitle: String,
        coverUrl: String,
        chapter: Chapter,
        forceRefresh: Boolean = false,
    ) {
        enqueueLocalChapters(
            mangaKey = mangaKey,
            mangaTitle = mangaTitle,
            coverUrl = coverUrl,
            chapters = listOf(chapter),
            forceRefresh = forceRefresh,
        )
    }

    fun enqueueLocalSeries(
        mangaKey: MangaKey,
        mangaTitle: String,
        coverUrl: String,
        chapters: List<Chapter>,
    ) {
        enqueueLocalChapters(
            mangaKey = mangaKey,
            mangaTitle = mangaTitle,
            coverUrl = coverUrl,
            chapters = chapters,
            forceRefresh = false,
        )
    }

    private fun enqueueLocalChapters(
        mangaKey: MangaKey,
        mangaTitle: String,
        coverUrl: String,
        chapters: List<Chapter>,
        forceRefresh: Boolean,
    ) {
        if (!bridge.supportsDisk || chapters.isEmpty()) return
        scope.launch {
            if (!localWarmed) {
                warmLocalIndex()
            }
            val pendingProgress = LinkedHashMap<ChapterDownloadKey, ChapterDownloadProgress>(chapters.size)
            downloads.withJobs { jobs ->
                val completedForManga = if (forceRefresh) null else downloads.completedFor(mangaKey)
                for (chapter in chapters) {
                    val key = ChapterDownloadKey(mangaKey, chapter.id)
                    if (key in pendingProgress) continue
                    if (jobs.isLive(key)) continue
                    if (!forceRefresh && completedForManga?.get(chapter.id)?.isCompleted == true) continue

                    pendingProgress[key] = ChapterDownloadProgress(
                        chapterId = chapter.id,
                        state = ChapterDownloadState.Running(
                            downloadedPages = 0,
                            totalPages = 0,
                        ),
                    )

                    lateinit var job: Job
                    job = scope.launch(ioDispatcher) {
                        try {
                            chapterDownloadSemaphore.withPermit {
                                executeChapterDownload(
                                    mangaKey = mangaKey,
                                    mangaTitle = mangaTitle,
                                    coverUrl = coverUrl,
                                    chapter = chapter,
                                    forceRefresh = forceRefresh,
                                )
                            }
                        } finally {
                            withContext(NonCancellable) {
                                downloads.withJobs { it.removeIfCurrent(key, job) }
                            }
                        }
                    }
                    jobs.put(key, job)
                }
            }
            if (pendingProgress.isNotEmpty()) {
                downloads.publishAll(pendingProgress)
            }
        }
    }

    fun cancelLocalChapter(mangaKey: MangaKey, chapterId: String) {
        scope.launch {
            val key = ChapterDownloadKey(mangaKey, chapterId)
            val job = downloads.withJobs { it.remove(key) }
            job?.cancel()
            clearNonCompletedProgress(mangaKey, chapterId)
        }
    }

    fun cancelLocalSeries(mangaKey: MangaKey) {
        scope.launch {
            val jobsToCancel = downloads.withJobs { it.removeMatching(mangaKey) }
            for ((chapterId, job) in jobsToCancel) {
                job.cancel()
                clearNonCompletedProgress(mangaKey, chapterId)
            }
        }
    }

    suspend fun deleteLocalChapter(mangaKey: MangaKey, chapterId: String) {
        flushPendingRecords()
        val key = ChapterDownloadKey(mangaKey, chapterId)
        val job = downloads.withJobs { it.remove(key) }
        job?.cancel()

        val relDir = localChapterDirByKey[chapterLookupKey(mangaKey.sourceId, mangaKey.mangaId, chapterId)]
            ?: bridge.localChapterRelDir(mangaKey.sourceId, mangaKey.mangaId, chapterId)
        bridge.deleteLocalPath(relDir)

        val prefix = "${mangaKey.sourceId}|${mangaKey.mangaId}|$chapterId|"
        localPagePathByKey = localPagePathByKey.filterKeys { !it.startsWith(prefix) }
        localChapterDirByKey = localChapterDirByKey - chapterLookupKey(mangaKey.sourceId, mangaKey.mangaId, chapterId)
        removeChapterProgress(mangaKey, chapterId)

        manifestStore.deleteCachedChapterImages(
            sourceId = mangaKey.sourceId,
            mangaId = mangaKey.mangaId,
            chapterId = chapterId,
            includeLocal = true,
        )
        manifestStore.pruneDanglingManifests()
    }

    suspend fun deleteLocalSeries(mangaKey: MangaKey) {
        flushPendingRecords()
        val jobsToCancel = downloads.withJobs { it.removeMatching(mangaKey) }.map { it.second }
        jobsToCancel.forEach { it.cancel() }

        val mangaRelDir = bridge.localMangaRelDir(mangaKey.sourceId, mangaKey.mangaId)
        bridge.deleteLocalPath(mangaRelDir)

        val dirPrefix = "$mangaRelDir/"
        val knownChapterIds = HashSet<String>()
        downloads.completedFor(mangaKey)?.keys?.let { knownChapterIds.addAll(it) }
        val chapterKeyPrefix = "${mangaKey.sourceId}|${mangaKey.mangaId}|"
        for ((lookupKey, dir) in localChapterDirByKey) {
            if (dir.startsWith(dirPrefix) && lookupKey.startsWith(chapterKeyPrefix)) {
                knownChapterIds.add(lookupKey.removePrefix(chapterKeyPrefix))
            }
        }
        if (knownChapterIds.isNotEmpty()) {
            val pagePrefixes = knownChapterIds.map { "$chapterKeyPrefix$it|" }
            localPagePathByKey = localPagePathByKey.filterKeys { k -> pagePrefixes.none { k.startsWith(it) } }
            localChapterDirByKey = localChapterDirByKey -
                knownChapterIds.map { chapterLookupKey(mangaKey.sourceId, mangaKey.mangaId, it) }.toSet()
        }
        downloads.removeManga(mangaKey)

        manifestStore.deleteCachedSeriesImages(
            sourceId = mangaKey.sourceId,
            mangaId = mangaKey.mangaId,
            includeLocal = true,
        )
        manifestStore.pruneDanglingManifests()
    }

    suspend fun pruneDanglingData(): DanglingPruneResult = withContext(ioDispatcher) {
        flushPendingRecords()
        if (bridge.supportsDisk && !localWarmed) {
            warmLocalIndex()
        }

        val allImages = manifestStore.listAllCachedImages()
        val imageDisk = imageDiskCacheProvider()
        val metaDisk = metadataDiskCacheProvider()

        val staleKeys = ArrayList<String>()
        val updatedRecords = ArrayList<CachedImageRecord>()
        val activeChapterRelDirs = HashSet<String>()
        val expectedFilesByRelDir = HashMap<String, MutableSet<String>>()
        val completeChapterCache = HashMap<String, Boolean>()

        for (img in allImages) {
            if (img.isLocal) {
                val relPath = img.localRelPath
                if (!bridge.supportsDisk || relPath.isNullOrBlank()) {
                    staleKeys.add(img.diskKey)
                    continue
                }
                val relDir = relPath.substringBeforeLast('/', "")
                val fileName = relPath.substringAfterLast('/')
                val hasComplete = if (relDir.isNotEmpty()) {
                    completeChapterCache.getOrPut(relDir) {
                        bridge.resolveLocalFilePath("$relDir/.complete") != null
                    }
                } else {
                    false
                }
                val fileExists = bridge.resolveLocalFilePath(relPath) != null
                if (!hasComplete || !fileExists) {
                    staleKeys.add(img.diskKey)
                } else {
                    activeChapterRelDirs.add(relDir)
                    expectedFilesByRelDir.getOrPut(relDir) { HashSet() }.add(fileName)
                }
            } else if (img.category == CachedImageCategory.METADATA) {
                if (metaDisk != null) {
                    val liveSize = probeMetadataDiskSize(metaDisk, img.diskKey)
                    if (liveSize == null) {
                        staleKeys.add(img.diskKey)
                    } else if (liveSize != img.bytes) {
                        updatedRecords.add(img.copy(bytes = liveSize))
                    }
                }
            } else {
                if (imageDisk != null) {
                    val liveSize = probeImageDiskSize(imageDisk, img.diskKey)
                    if (liveSize == null) {
                        staleKeys.add(img.diskKey)
                    } else if (liveSize != img.bytes) {
                        updatedRecords.add(img.copy(bytes = liveSize))
                    }
                }
            }
        }

        if (staleKeys.isNotEmpty()) {
            manifestStore.deleteCachedImagesByKeys(staleKeys)
        }
        if (updatedRecords.isNotEmpty()) {
            manifestStore.upsertCachedImages(updatedRecords)
        }

        if (bridge.supportsDisk) {
            val protectedRelDirs = downloads.withJobs { jobs ->
                jobs.liveKeys().mapTo(HashSet()) {
                    bridge.localChapterRelDir(it.mangaKey.sourceId, it.mangaKey.mangaId, it.chapterId)
                }
            }
            bridge.pruneDanglingLocalFiles(
                activeChapterRelDirs = activeChapterRelDirs,
                expectedFilesByRelDir = expectedFilesByRelDir,
                protectedRelDirs = protectedRelDirs,
            )

            val staleChapterKeys = localChapterDirByKey.entries
                .filter { (_, dir) -> dir !in activeChapterRelDirs && dir !in protectedRelDirs }
                .map { it.key }
            if (staleChapterKeys.isNotEmpty()) {
                val staleSet = staleChapterKeys.toHashSet()
                val pagePrefixes = staleChapterKeys.map { "$it|" }
                localChapterDirByKey = localChapterDirByKey.filterKeys { it !in staleSet }
                localPagePathByKey = localPagePathByKey.filterKeys { k -> pagePrefixes.none { k.startsWith(it) } }
            }
            downloads.editCompleted { current ->
                var changed = false
                val next = LinkedHashMap<MangaKey, Map<String, ChapterDownloadProgress>>(current.size)
                for ((mk, chapters) in current) {
                    var mapCopy: LinkedHashMap<String, ChapterDownloadProgress>? = null
                    for ((cid, progress) in chapters) {
                        val relDir = bridge.localChapterRelDir(mk.sourceId, mk.mangaId, cid)
                        if (progress.isCompleted && relDir !in activeChapterRelDirs && relDir !in protectedRelDirs) {
                            if (mapCopy == null) mapCopy = LinkedHashMap(chapters)
                            mapCopy.remove(cid)
                            changed = true
                        }
                    }
                    val finalMap = mapCopy ?: chapters
                    if (finalMap.isNotEmpty()) {
                        next[mk] = finalMap
                    }
                }
                if (changed) next else current
            }
        }
        val prunedManifests = manifestStore.pruneDanglingManifests()
        prunedManifests.copy(prunedImageRows = prunedManifests.prunedImageRows + staleKeys.size)
    }

    suspend fun inspectSnapshot(maxCacheBytes: Long): CacheSnapshot = withContext(ioDispatcher) {
        flushPendingRecords()

        val mangaByKey = manifestStore.listAllMangaManifests().associateBy { MangaKey(it.sourceId, it.mangaId) }
        val chapterByKey = manifestStore.listAllChapterManifests()
            .associateBy { Triple(it.sourceId, it.mangaId, it.chapterId) }
        val allImages = manifestStore.listAllCachedImages()
        val historyByKey = manifestStore.listAllHistoryEntries()
            .associateBy { Triple(it.sourceId, it.mangaId, it.chapterId) }

        val imageDisk = imageDiskCacheProvider()
        val metaDisk = metadataDiskCacheProvider()
        val imageDiskTotalBytes = runCatching { imageDisk?.size ?: 0L }.getOrDefault(0L)
        val metaDiskTotalBytes = runCatching { metaDisk?.size ?: 0L }.getOrDefault(0L)

        val seriesPages = LinkedHashMap<MangaKey, LinkedHashMap<String, MutableList<CachedImageRecord>>>()
        val seriesCovers = LinkedHashMap<MangaKey, CachedImageRecord>()
        val seriesMetadata = LinkedHashMap<MangaKey, CachedImageRecord>()
        val otherRecords = ArrayList<CachedImageRecord>()

        for (rec in allImages) {
            val hasSeries = rec.sourceId.isNotBlank() && rec.mangaId.isNotBlank()
            when {
                rec.category == CachedImageCategory.PAGE && hasSeries -> {
                    val mk = MangaKey(rec.sourceId, rec.mangaId)
                    seriesPages
                        .getOrPut(mk) { LinkedHashMap() }
                        .getOrPut(rec.chapterId) { ArrayList() }
                        .add(rec)
                }
                rec.category == CachedImageCategory.COVER && hasSeries -> {
                    val mk = MangaKey(rec.sourceId, rec.mangaId)
                    val prev = seriesCovers[mk]
                    if (prev == null || rec.cachedAtMs >= prev.cachedAtMs) {
                        seriesCovers[mk] = rec
                    }
                }
                rec.category == CachedImageCategory.METADATA && hasSeries -> {
                    val mk = MangaKey(rec.sourceId, rec.mangaId)
                    val prev = seriesMetadata[mk]
                    if (prev == null || rec.cachedAtMs >= prev.cachedAtMs) {
                        seriesMetadata[mk] = rec
                    }
                }
                else -> otherRecords.add(rec)
            }
        }

        val allSeriesKeys = LinkedHashSet<MangaKey>().apply {
            addAll(seriesPages.keys)
            addAll(seriesCovers.keys)
            addAll(seriesMetadata.keys)
        }

        var localBytes = 0L
        var autoImageBytes = 0L
        var metadataBytes = 0L
        val countedAutoDiskKeys = HashSet<String>()
        val countedMetaKeys = HashSet<String>()
        val completedState = downloads.completed.value

        val seriesGroups = allSeriesKeys.mapNotNull { mk ->
            val manga = mangaByKey[mk]
            val coverRec = seriesCovers[mk]
            val metaRec = seriesMetadata[mk]
            val chaptersMap = seriesPages[mk].orEmpty()

            val chapterGroups = chaptersMap.entries.mapNotNull { (chapterId, rawPages) ->
                for (p in rawPages) {
                    if (p.isLocal) {
                        localBytes += p.bytes
                    } else if (countedAutoDiskKeys.add(p.diskKey)) {
                        autoImageBytes += p.bytes
                    }
                }

                // Prefer local copy when both local and auto-cache rows exist for the same pageIndex
                val byIndex = LinkedHashMap<Int, CachedImageRecord>(rawPages.size)
                for (p in rawPages) {
                    val prev = byIndex[p.pageIndex]
                    if (prev == null || (p.isLocal && !prev.isLocal)) {
                        byIndex[p.pageIndex] = p
                    }
                }
                val images = byIndex.values
                    .sortedBy { it.pageIndex }
                    .map { p ->
                        CachedImageEntry(
                            pageIndex = p.pageIndex,
                            url = p.url,
                            diskKey = p.diskKey,
                            localRelPath = p.localRelPath,
                            localUri = null,
                            bytes = p.bytes,
                            widthPx = p.widthPx,
                            heightPx = p.heightPx,
                            cachedAtMs = p.cachedAtMs,
                            isLocal = p.isLocal,
                        )
                    }

                val isLocalComplete = completedState[mk]?.get(chapterId)?.isCompleted == true
                if (images.isEmpty() && !isLocalComplete) return@mapNotNull null

                val triple = Triple(mk.sourceId, mk.mangaId, chapterId)
                val chManifest = chapterByKey[triple]
                val history = historyByKey[triple]
                val maxCachedAt = rawPages.maxOfOrNull { it.cachedAtMs } ?: 0L
                val maxPageIndex = images.maxOfOrNull { it.pageIndex } ?: -1

                CachedChapterGroup(
                    sourceId = mk.sourceId,
                    mangaId = mk.mangaId,
                    chapterId = chapterId,
                    chapterTitle = chManifest?.chapterTitle?.takeIf { it.isNotBlank() }
                        ?: history?.chapterTitle.orEmpty(),
                    chapterNumber = chManifest?.chapterNumber ?: 0.0,
                    totalPages = maxOf(chManifest?.pageCount ?: 0, images.size, maxPageIndex + 1),
                    cachedPages = images.size,
                    totalBytes = images.sumOf { it.bytes },
                    isLocalComplete = isLocalComplete,
                    updatedAtMs = maxOf(chManifest?.updatedAtMs ?: 0L, maxCachedAt),
                    images = images,
                    historyProgress = history,
                )
            }.sortedWith(
                compareByDescending<CachedChapterGroup> { it.chapterNumber }
                    .thenByDescending { it.updatedAtMs },
            )

            val coverBytes = coverRec?.bytes ?: 0L
            val detailsMetaBytes = metaRec?.bytes ?: 0L
            if (chapterGroups.isEmpty() && coverBytes == 0L && detailsMetaBytes == 0L) {
                return@mapNotNull null
            }

            if (coverRec != null && coverBytes > 0L && countedAutoDiskKeys.add(coverRec.diskKey)) {
                autoImageBytes += coverBytes
            }
            if (metaRec != null && detailsMetaBytes > 0L && countedMetaKeys.add(metaRec.diskKey)) {
                metadataBytes += detailsMetaBytes
            }

            val updatedAt = maxOf(
                manga?.updatedAtMs ?: 0L,
                chapterGroups.maxOfOrNull { it.updatedAtMs } ?: 0L,
                coverRec?.cachedAtMs ?: 0L,
                metaRec?.cachedAtMs ?: 0L,
            )

            CachedSeriesGroup(
                sourceId = mk.sourceId,
                mangaId = mk.mangaId,
                title = manga?.title?.takeIf { it.isNotBlank() } ?: mk.mangaId,
                coverUrl = manga?.coverUrl?.takeIf { it.isNotBlank() } ?: coverRec?.url.orEmpty(),
                coverBytes = coverBytes,
                detailsMetadataBytes = detailsMetaBytes,
                totalBytes = chapterGroups.sumOf { it.totalBytes } + coverBytes + detailsMetaBytes,
                localChapterCount = chapterGroups.count { it.isLocalComplete },
                autoChapterCount = chapterGroups.count { !it.isLocalComplete && it.images.any { img -> !img.isLocal } },
                updatedAtMs = updatedAt,
                chapters = chapterGroups,
            )
        }.sortedByDescending { it.updatedAtMs }

        val otherEntriesList = ArrayList<CachedOtherEntry>(otherRecords.size + 1)
        for (rec in otherRecords) {
            val category = when (rec.category) {
                CachedImageCategory.METADATA -> {
                    if (countedMetaKeys.add(rec.diskKey)) {
                        metadataBytes += rec.bytes
                    }
                    OtherCacheCategory.METADATA
                }
                else -> {
                    if (!rec.isLocal && countedAutoDiskKeys.add(rec.diskKey)) {
                        autoImageBytes += rec.bytes
                    }
                    OtherCacheCategory.COVER
                }
            }
            otherEntriesList.add(
                CachedOtherEntry(
                    key = rec.diskKey,
                    category = category,
                    label = rec.label.ifBlank { rec.url.ifBlank { rec.diskKey } },
                    subtitle = rec.subtitle.ifBlank { rec.url },
                    bytes = rec.bytes,
                    cachedAtMs = rec.cachedAtMs,
                    diskKey = if (category == OtherCacheCategory.METADATA) null else rec.diskKey,
                ),
            )
        }

        val now = clockMs()
        val accountedAutoBytes = autoImageBytes + metadataBytes
        val otherSystemBytes = (imageDiskTotalBytes + metaDiskTotalBytes - accountedAutoBytes).coerceAtLeast(0L)
        if (otherSystemBytes > 0L) {
            otherEntriesList.add(
                CachedOtherEntry(
                    key = SYSTEM_DISK_ENTRY_KEY,
                    category = OtherCacheCategory.SYSTEM,
                    label = "Disk overhead & unindexed",
                    subtitle = "HTTP headers, disk journal, and unindexed entries",
                    bytes = otherSystemBytes,
                    cachedAtMs = now,
                    diskKey = null,
                ),
            )
        }

        val sortedOthers = otherEntriesList.sortedWith(
            compareBy<CachedOtherEntry> { it.category.ordinal }
                .thenByDescending { it.cachedAtMs },
        )
        val totalBytes = localBytes + autoImageBytes + metadataBytes + otherSystemBytes
        CacheSnapshot(
            seriesGroups = seriesGroups,
            otherEntries = sortedOthers,
            localBytes = localBytes,
            autoImageBytes = autoImageBytes,
            metadataBytes = metadataBytes,
            otherSystemBytes = otherSystemBytes,
            totalBytes = totalBytes,
            maxCacheBytes = maxCacheBytes,
            supportsLocalDisk = bridge.supportsDisk,
        )
    }

    suspend fun deleteCachedImage(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        image: CachedImageEntry,
    ) {
        flushPendingRecords()
        if (image.isLocal && image.localRelPath != null) {
            bridge.deleteLocalPath(image.localRelPath)
            val relDir = localChapterDirByKey[chapterLookupKey(sourceId, mangaId, chapterId)]
                ?: bridge.localChapterRelDir(sourceId, mangaId, chapterId)
            bridge.deleteLocalPath("$relDir/.complete")
            localPagePathByKey = localPagePathByKey - pageLookupKey(sourceId, mangaId, chapterId, image.pageIndex)
            removeChapterProgress(MangaKey(sourceId, mangaId), chapterId)
        }
        val diskKey = image.diskKey
        if (diskKey != null) {
            if (!image.isLocal) {
                removeImageDiskKeys(listOf(diskKey))
            }
            manifestStore.deleteCachedImageByKey(diskKey)
        }
        manifestStore.pruneDanglingManifests()
    }

    suspend fun deleteCachedChapter(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        includeLocal: Boolean = true,
    ) {
        flushPendingRecords()
        val autoDiskKeys = manifestStore.listCachedImagesForChapter(sourceId, mangaId, chapterId)
            .filter { !it.isLocal }
            .map { it.diskKey }

        if (includeLocal) {
            deleteLocalChapter(MangaKey(sourceId, mangaId), chapterId)
        } else {
            manifestStore.deleteCachedChapterImages(
                sourceId = sourceId,
                mangaId = mangaId,
                chapterId = chapterId,
                includeLocal = false,
            )
            manifestStore.pruneDanglingManifests()
        }
        removeImageDiskKeys(autoDiskKeys)
    }

    suspend fun deleteCachedSeries(
        sourceId: String,
        mangaId: String,
        includeLocal: Boolean = true,
    ) {
        flushPendingRecords()
        val seriesRecords = manifestStore.listAllCachedImages()
            .filter { it.sourceId == sourceId && it.mangaId == mangaId && (includeLocal || !it.isLocal) }

        val imageDiskKeys = ArrayList<String>()
        val metaKeys = ArrayList<String>()
        for (rec in seriesRecords) {
            if (rec.category == CachedImageCategory.METADATA) {
                metaKeys.add(rec.diskKey)
            } else if (!rec.isLocal) {
                imageDiskKeys.add(rec.diskKey)
            }
        }
        manifestStore.getMangaManifest(sourceId, mangaId)?.coverUrl?.takeIf { it.isNotBlank() }?.let { cover ->
            imageDiskKeys.add(ImageUrls.resolve(cover))
        }

        if (includeLocal) {
            deleteLocalSeries(MangaKey(sourceId, mangaId))
        } else {
            manifestStore.deleteCachedSeriesImages(
                sourceId = sourceId,
                mangaId = mangaId,
                includeLocal = false,
            )
            manifestStore.pruneDanglingManifests()
        }

        removeImageDiskKeys(imageDiskKeys.distinct())
        if (metaKeys.isNotEmpty()) {
            val repo = repositoryProvider()
            for (key in metaKeys.distinct()) {
                runCatching { repo.removeDiskEntryByKey(key) }
            }
        }
    }

    suspend fun deleteOtherEntry(entry: CachedOtherEntry) {
        flushPendingRecords()
        when (entry.category) {
            OtherCacheCategory.COVER -> {
                val dk = entry.diskKey ?: entry.key
                removeImageDiskKeys(listOf(dk))
                manifestStore.deleteCachedImageByKey(entry.key)
                if (dk != entry.key) {
                    manifestStore.deleteCachedImageByKey(dk)
                }
                manifestStore.pruneDanglingManifests()
            }
            OtherCacheCategory.METADATA -> {
                runCatching { repositoryProvider().removeDiskEntryByKey(entry.key) }
                manifestStore.deleteCachedImageByKey(entry.key)
                manifestStore.pruneDanglingManifests()
            }
            OtherCacheCategory.SYSTEM -> {
                clearAutoCachesOnly()
            }
        }
    }

    suspend fun deleteOtherCategory(category: OtherCacheCategory) {
        flushPendingRecords()
        when (category) {
            OtherCacheCategory.COVER -> {
                val keys = manifestStore.listAllCachedImages()
                    .filter { !it.isLocal && it.category == CachedImageCategory.COVER }
                    .map { it.diskKey }
                removeImageDiskKeys(keys)
                manifestStore.deleteCachedImagesByCategory(CachedImageCategory.COVER, includeLocal = false)
                manifestStore.pruneDanglingManifests()
            }
            OtherCacheCategory.METADATA -> {
                val keys = manifestStore.listAllCachedImages()
                    .filter { !it.isLocal && it.category == CachedImageCategory.METADATA }
                    .map { it.diskKey }
                    .distinct()
                val repo = repositoryProvider()
                for (key in keys) {
                    runCatching { repo.removeDiskEntryByKey(key) }
                }
                manifestStore.deleteCachedImagesByCategory(CachedImageCategory.METADATA, includeLocal = false)
                manifestStore.pruneDanglingManifests()
            }
            OtherCacheCategory.SYSTEM -> {
                clearAutoCachesOnly()
            }
        }
    }

    suspend fun enforceAutoCacheBudget(maxBytes: Long) {
        flushPendingRecords()
        val budget = maxBytes.coerceAtLeast(0L)
        val imageDisk = imageDiskCacheProvider()
        val metaDisk = metadataDiskCacheProvider()
        var actualRemaining = readCombinedAutoDiskSize(imageDisk, metaDisk)
        if (actualRemaining <= budget) return

        val repo = repositoryProvider()
        val seenKeys = HashSet<String>()
        var estimatedRemaining = actualRemaining

        var evictingMetadata = false
        while (actualRemaining > budget) {
            val batch = manifestStore.listAutoCachedImagesFifo(FIFO_EVICT_BATCH_SIZE)
            val unseen = batch.filter { it.diskKey !in seenKeys }
            if (unseen.isEmpty()) break
            // Evict auto-cached images (PAGE/COVER) FIFO before touching small API response metadata.
            val imageCandidates = if (!evictingMetadata) {
                unseen.filter { it.category != CachedImageCategory.METADATA }
            } else {
                emptyList()
            }
            val candidates = if (imageCandidates.isNotEmpty()) {
                imageCandidates
            } else {
                evictingMetadata = true
                unseen
            }
            val evictedKeys = ArrayList<String>(candidates.size)
            val processedCandidates = ArrayList<CachedImageRecord>(candidates.size)
            val diskKeysToRemove = ArrayList<String>(candidates.size)
            for (candidate in candidates) {
                seenKeys.add(candidate.diskKey)
                processedCandidates.add(candidate)
                if (candidate.category == CachedImageCategory.METADATA) {
                    runCatching { repo.removeDiskEntryByKey(candidate.diskKey) }
                    evictedKeys.add(candidate.diskKey)
                    estimatedRemaining = (estimatedRemaining - candidate.bytes).coerceAtLeast(0L)
                } else if (imageDisk != null) {
                    diskKeysToRemove.add(candidate.diskKey)
                    estimatedRemaining = (estimatedRemaining - candidate.bytes).coerceAtLeast(0L)
                } else {
                    evictedKeys.add(candidate.diskKey)
                }

                if (estimatedRemaining <= budget) break
            }
            val disk = imageDisk
            if (diskKeysToRemove.isNotEmpty() && disk != null) {
                val removedImageKeys = withContext(ioDispatcher) {
                    diskKeysToRemove.filter { runCatching { disk.remove(it) }.getOrDefault(false) }
                }.toHashSet()
                for (candidate in processedCandidates) {
                    if (candidate.category == CachedImageCategory.METADATA) continue
                    if (candidate.diskKey in removedImageKeys || candidate.bytes > 0L) {
                        evictedKeys.add(candidate.diskKey)
                    }
                }
            }

            if (evictedKeys.isNotEmpty()) {
                manifestStore.deleteCachedImagesByKeys(evictedKeys)
            }
            actualRemaining = readCombinedAutoDiskSize(imageDisk, metaDisk)
            estimatedRemaining = actualRemaining
        }

        if (actualRemaining > budget && imageDisk != null) {
            // shortcut: Clear temporary images until Coil can enumerate untracked keys.
            withContext(ioDispatcher) { runCatching { imageDisk.clear() } }
        }
        flushPendingRecords()
        manifestStore.pruneDanglingManifests()
    }

    suspend fun clearAutoCachesOnly() {
        flushPendingRecords()
        runCatching { repositoryProvider().clearAll() }
        runCatching { memoryCacheProvider()?.clear() }
        withContext(ioDispatcher) {
            runCatching { imageDiskCacheProvider()?.clear() }
        }
        flushPendingRecords()
        manifestStore.clearAutoCachedImages()
        manifestStore.pruneDanglingManifests()
    }

    suspend fun clearLocalChaptersOnly() {
        flushPendingRecords()
        val jobs = downloads.withJobs { it.takeAll() }
        jobs.forEach { it.cancel() }

        localPagePathByKey = emptyMap()
        localChapterDirByKey = emptyMap()
        downloads.clear()
        bridge.clearAllLocalFiles()

        manifestStore.clearLocalCachedImages()
        manifestStore.pruneDanglingManifests()
    }

    suspend fun clearEverything() {
        val jobs = downloads.withJobs { it.takeAll() }
        jobs.forEach { it.cancel() }

        flushPendingRecords()
        localPagePathByKey = emptyMap()
        localChapterDirByKey = emptyMap()
        downloads.clear()

        runCatching { repositoryProvider().clearAll() }
        runCatching { memoryCacheProvider()?.clear() }
        withContext(ioDispatcher) {
            runCatching { imageDiskCacheProvider()?.clear() }
        }
        bridge.clearAllLocalFiles()
        bridge.pruneDanglingLocalFiles(emptySet(), emptyMap(), emptySet())

        flushPendingRecords()
        manifestStore.clearAllCachedImages()
        manifestStore.pruneDanglingManifests()
    }

    private suspend fun executeChapterDownload(
        mangaKey: MangaKey,
        mangaTitle: String,
        coverUrl: String,
        chapter: Chapter,
        forceRefresh: Boolean,
    ) {
        val relDir = bridge.localChapterRelDir(mangaKey.sourceId, mangaKey.mangaId, chapter.id)
        try {
            if (!forceRefresh && bridge.readLocalText("$relDir/.complete") != null) {
                val existingManifestText = bridge.readLocalText("$relDir/manifest.json")
                val existingManifest = existingManifestText?.let {
                    runCatching { json.decodeFromString(LocalChapterManifest.serializer(), it) }.getOrNull()
                }
                if (existingManifest != null && existingManifest.pages.isNotEmpty()) {
                    val paths = HashMap<String, String>(existingManifest.pages.size)
                    var allExist = true
                    for (p in existingManifest.pages) {
                        val abs = bridge.resolveLocalFilePath(p.relPath)
                        if (abs == null) {
                            allExist = false
                            break
                        }
                        paths[pageLookupKey(mangaKey.sourceId, mangaKey.mangaId, chapter.id, p.index)] = abs
                    }
                    if (allExist) {
                        localPagePathByKey = localPagePathByKey + paths
                        localChapterDirByKey = localChapterDirByKey +
                            (chapterLookupKey(mangaKey.sourceId, mangaKey.mangaId, chapter.id) to relDir)
                        updateChapterDownloadProgress(
                            mangaKey = mangaKey,
                            progress = ChapterDownloadProgress(
                                chapterId = chapter.id,
                                state = ChapterDownloadState.Completed(downloadedPages = existingManifest.pages.size, totalPages = existingManifest.totalPages.coerceAtLeast(existingManifest.pages.size)),                            ),
                        )
                        runCatching { onChapterDownloaded(existingManifest) }
                        return
                    }
                }
            }

            if (forceRefresh) {
                bridge.deleteLocalPath("$relDir/.complete")
                removeChapterProgress(mangaKey, chapter.id)
            }

            val pagesResult = repositoryProvider().pages(mangaKey.sourceId, mangaKey.mangaId, chapter.id, forceRefresh = forceRefresh)
            val pageUrls = pagesResult.value.pages
            if (pageUrls.isEmpty()) {
                updateChapterDownloadProgress(
                    mangaKey = mangaKey,
                    progress = ChapterDownloadProgress(
                        chapterId = chapter.id,
                        state = ChapterDownloadState.Failed(
                            message = "Chapter has no pages",
                            downloadedPages = 0,
                            totalPages = 0,
                        ),                    ),
                )
                return
            }

            val now = clockMs()
            manifestStore.upsertMangaManifest(
                MangaManifestRecord(
                    sourceId = mangaKey.sourceId,
                    mangaId = mangaKey.mangaId,
                    title = mangaTitle.ifBlank { mangaKey.mangaId },
                    coverUrl = coverUrl,
                    description = "",
                    updatedAtMs = now,
                ),
            )
            syncChapterManifest(
                sourceId = mangaKey.sourceId,
                mangaId = mangaKey.mangaId,
                chapterId = chapter.id,
                chapterTitle = chapter.title,
                chapterNumber = chapter.number,
                pageUrls = pageUrls,
            )

            val totalPages = pageUrls.size
            val existingPageDims = manifestStore.listCachedImagesForChapter(
                sourceId = mangaKey.sourceId,
                mangaId = mangaKey.mangaId,
                chapterId = chapter.id,
            )
                .filter { it.category == CachedImageCategory.PAGE }
                .associate { it.pageIndex to (it.widthPx to it.heightPx) }

            val initialManifest = LocalChapterManifest(
                sourceId = mangaKey.sourceId,
                mangaId = mangaKey.mangaId,
                mangaTitle = mangaTitle,
                coverUrl = coverUrl,
                chapterId = chapter.id,
                chapterTitle = chapter.title,
                chapterNumber = chapter.number,
                totalPages = totalPages,
                pages = emptyList(),
                updatedAtMs = now,
            )
            bridge.writeLocalFile(
                "$relDir/manifest.json",
                json.encodeToString(LocalChapterManifest.serializer(), initialManifest).encodeToByteArray(),
            )

            updateChapterDownloadProgress(
                mangaKey = mangaKey,
                progress = ChapterDownloadProgress(
                    chapterId = chapter.id,
                    state = ChapterDownloadState.Running(downloadedPages = 0, totalPages = totalPages),                ),
            )

            val pageSemaphore = Semaphore(PAGE_DOWNLOAD_CONCURRENCY)
            val progressMutex = Mutex()
            var completedCount = 0

            val downloadedEntries: List<LocalPageEntry> = coroutineScope {
                pageUrls.mapIndexed { index, rawUrl ->
                    async {
                        pageSemaphore.withPermit {
                            val fileName = pageFileName(index)
                            val relPath = "$relDir/$fileName"
                            val bytesCount = downloadOrCopyPage(rawUrl, relPath, overwriteLocal = forceRefresh)
                            val dims = existingPageDims[index]
                            progressMutex.withLock {
                                completedCount += 1
                                updateChapterDownloadProgress(
                                    mangaKey = mangaKey,
                                    progress = ChapterDownloadProgress(
                                        chapterId = chapter.id,
                                        state = ChapterDownloadState.Running(downloadedPages = completedCount, totalPages = totalPages),                                    ),
                                )
                            }
                            LocalPageEntry(
                                index = index,
                                url = rawUrl,
                                relPath = relPath,
                                bytes = bytesCount,
                                widthPx = dims?.first ?: 0,
                                heightPx = dims?.second ?: 0,
                            )
                        }
                    }
                }.awaitAll()
            }.sortedBy { it.index }

            // Delete any excess page files (index >= totalPages) from previous chapter versions
            val expectedFileNames = downloadedEntries.mapTo(HashSet(downloadedEntries.size)) {
                it.relPath.substringAfterLast('/')
            }
            val existingFiles = withContext(ioDispatcher) {
                runCatching { bridge.listLocalDir(relDir) }.getOrDefault(emptyList())
            }
            for ((existingName, _) in existingFiles) {
                // Keep the manifest and completion marker; only stale/partial page files are removed.
                if (existingName == CHAPTER_MANIFEST_FILE_NAME || existingName == CHAPTER_COMPLETE_FILE_NAME) continue
                if (existingName.endsWith(".tmp") || existingName !in expectedFileNames) {
                    bridge.deleteLocalPath("$relDir/$existingName")
                }
            }

            val finishedAtMs = clockMs()
            val finalManifest = initialManifest.copy(
                pages = downloadedEntries,
                updatedAtMs = finishedAtMs,
            )
            val manifestWritten = bridge.writeLocalFile(
                "$relDir/manifest.json",
                json.encodeToString(LocalChapterManifest.serializer(), finalManifest).encodeToByteArray(),
            )
            check(manifestWritten) { "Failed to write chapter manifest" }

            val completeWritten = bridge.writeLocalFile(
                "$relDir/.complete",
                finishedAtMs.toString().encodeToByteArray(),
            )
            check(completeWritten) { "Failed to write chapter completion marker" }

            val prefix = "${mangaKey.sourceId}|${mangaKey.mangaId}|${chapter.id}|"
            val newPaths = HashMap<String, String>(downloadedEntries.size)
            for (entry in downloadedEntries) {
                bridge.resolveLocalFilePath(entry.relPath)?.let { abs ->
                    newPaths[pageLookupKey(mangaKey.sourceId, mangaKey.mangaId, chapter.id, entry.index)] = abs
                }
            }
            localPagePathByKey = localPagePathByKey.filterKeys { !it.startsWith(prefix) } + newPaths
            localChapterDirByKey = localChapterDirByKey +
                (chapterLookupKey(mangaKey.sourceId, mangaKey.mangaId, chapter.id) to relDir)

            updateChapterDownloadProgress(
                mangaKey = mangaKey,
                progress = ChapterDownloadProgress(
                    chapterId = chapter.id,
                    state = ChapterDownloadState.Completed(downloadedPages = downloadedEntries.size, totalPages = totalPages),                ),
            )

            val imageRecords = downloadedEntries.map { entry ->
                CachedImageRecord(
                    diskKey = localPageDiskKey(mangaKey.sourceId, mangaKey.mangaId, chapter.id, entry.index),
                    sourceId = mangaKey.sourceId,
                    mangaId = mangaKey.mangaId,
                    chapterId = chapter.id,
                    pageIndex = entry.index,
                    url = entry.url,
                    category = CachedImageCategory.PAGE,
                    bytes = entry.bytes,
                    widthPx = entry.widthPx,
                    heightPx = entry.heightPx,
                    isLocal = true,
                    localRelPath = entry.relPath,
                    cachedAtMs = finishedAtMs,
                )
            }
            manifestStore.upsertCachedImages(imageRecords)
            runCatching { onChapterDownloaded(finalManifest) }
        } catch (e: CancellationException) {
            clearNonCompletedProgress(mangaKey, chapter.id)
            throw e
        } catch (t: Throwable) {
            val previous = downloads.progress.value[ChapterDownloadKey(mangaKey, chapter.id)]
            updateChapterDownloadProgress(
                mangaKey = mangaKey,
                progress = ChapterDownloadProgress(
                    chapterId = chapter.id,
                    state = ChapterDownloadState.Failed(
                        message = t.message ?: "Download failed",
                        downloadedPages = previous?.downloadedPages ?: 0,
                        totalPages = previous?.totalPages ?: 0,
                    ),                ),
            )
        }
    }

    private suspend fun downloadOrCopyPage(
        rawUrl: String,
        destRelPath: String,
        overwriteLocal: Boolean = false,
    ): Long {
        if (!overwriteLocal) {
            val existingBytes = bridge.localFileSize(destRelPath)
            if (existingBytes != null && existingBytes > 0L) {
                return existingBytes
            }
        }

        val resolvedUrl = ImageUrls.resolve(rawUrl)
        if (!overwriteLocal) {
            val diskCache = imageDiskCacheProvider()
            if (diskCache != null) {
                val copiedBytes = runCatching {
                    diskCache.openSnapshot(resolvedUrl)?.use { snap ->
                        bridge.copyFileToLocal(snap.data.toString(), destRelPath)
                    } ?: 0L
                }.getOrDefault(0L)
                if (copiedBytes > 0L) {
                    return copiedBytes
                }
            }
        }

        val response = httpClient.get(resolvedUrl)
        val status = response.status.value
        if (status !in 200..299) {
            error("HTTP $status fetching page")
        }
        val sink = bridge.openLocalFileSink(destRelPath)
        if (sink == null) {
            val bytes = response.bodyAsBytes()
            if (bytes.isEmpty()) {
                error("Empty image response")
            }
            val wrote = bridge.writeLocalFile(destRelPath, bytes)
            if (!wrote) {
                error("Failed to persist local page")
            }
            return bytes.size.toLong()
        }

        return try {
            val body = response.bodyAsChannel()
            val buf = ByteArray(64 * 1024)
            while (!body.isClosedForRead) {
                val read = body.readAvailable(buf, 0, buf.size)
                if (read <= 0) break
                sink.write(buf, 0, read)
            }
            val written = sink.commit()
            if (written > 0L) return written
            bridge.deleteLocalPath(destRelPath)
            error("Empty image response")
        } catch (t: Throwable) {
            // Cancellation included: the sink must not leave a partial page or a `.tmp` behind.
            withContext(NonCancellable) { sink.abort() }
            throw t
        }
    }

    private suspend fun flushPendingRecords() {
        if (!drainJob.isActive) return
        val ack = CompletableDeferred<Unit>()
        if (pendingOps.trySend(PendingOp.Flush(ack)).isSuccess && drainJob.isActive) {
            // A wedged drain loop must not block cache reads/clears forever; a failed batch
            // surfaces as an exception here and is swallowed so callers stay on their happy path.
            runCatching { withTimeoutOrNull(FLUSH_ACK_TIMEOUT_MS) { ack.await() } }
            // The ack's own cancellation is swallowed above; the caller's must still propagate.
            currentCoroutineContext().ensureActive()
        }
    }

    private suspend fun drainPendingLoop() {
        val batch = ArrayList<PendingOp>(RECORD_BATCH_MAX_SIZE)
        while (true) {
            batch.clear()
            val first = pendingOps.receive()
            batch.add(first)
            if (first !is PendingOp.Flush) {
                val mark = TimeSource.Monotonic.markNow()
                while (batch.size < RECORD_BATCH_MAX_SIZE) {
                    val immediate = pendingOps.tryReceive().getOrNull()
                    if (immediate != null) {
                        batch.add(immediate)
                        if (immediate is PendingOp.Flush) break
                        continue
                    }
                    val remainingMs = RECORD_BATCH_WINDOW_MS - mark.elapsedNow().inWholeMilliseconds
                    if (remainingMs <= 0L) break
                    val awaited = withTimeoutOrNull(remainingMs) { pendingOps.receive() } ?: break
                    batch.add(awaited)
                    if (awaited is PendingOp.Flush) break
                }
            } else {
                while (true) {
                    val immediate = pendingOps.tryReceive().getOrNull() ?: break
                    batch.add(immediate)
                }
            }
            try {
                processPendingBatch(batch)
            } catch (e: CancellationException) {
                for (op in batch) {
                    if (op is PendingOp.Flush) op.ack.cancel(e)
                }
                throw e
            } catch (e: Throwable) {
                for (op in batch) {
                    if (op is PendingOp.Flush) op.ack.completeExceptionally(e)
                }
            }
        }
    }

    private suspend fun processPendingBatch(batch: List<PendingOp>) {
        val pendingUpserts = ArrayList<PendingOp>()
        val flushAcks = ArrayList<CompletableDeferred<Unit>>()

        suspend fun flushUpserts() {
            if (pendingUpserts.isEmpty()) return
            val mangaToEnsure = LinkedHashMap<MangaKey, MangaManifestRecord>()
            val chaptersToEnsure = LinkedHashMap<Triple<String, String, String>, PendingOp.UpsertReaderPage>()
            val imageRecords = ArrayList<CachedImageRecord>(pendingUpserts.size)

            for (op in pendingUpserts) {
                when (op) {
                    is PendingOp.UpsertReaderPage -> {
                        val rec = op.record
                        val mk = MangaKey(rec.sourceId, rec.mangaId)
                        val prevManga = mangaToEnsure[mk]
                        mangaToEnsure[mk] = MangaManifestRecord(
                            sourceId = rec.sourceId,
                            mangaId = rec.mangaId,
                            title = op.mangaTitle.ifBlank { prevManga?.title.orEmpty() },
                            coverUrl = op.coverUrl.ifBlank { prevManga?.coverUrl.orEmpty() },
                            description = "",
                            updatedAtMs = maxOf(prevManga?.updatedAtMs ?: 0L, rec.cachedAtMs),
                        )
                        chaptersToEnsure[Triple(rec.sourceId, rec.mangaId, rec.chapterId)] = op
                        imageRecords.add(rec)
                    }
                    is PendingOp.UpsertRecord -> {
                        imageRecords.add(op.record)
                    }
                    is PendingOp.RemoveMetadata, is PendingOp.Flush -> Unit
                }
            }

            for ((mk, candidate) in mangaToEnsure) {
                val existing = manifestStore.getMangaManifest(mk.sourceId, mk.mangaId)
                if (existing == null ||
                    (candidate.title.isNotBlank() && existing.title != candidate.title) ||
                    (candidate.coverUrl.isNotBlank() && existing.coverUrl != candidate.coverUrl)
                ) {
                    manifestStore.upsertMangaManifest(
                        candidate.copy(title = candidate.title.ifBlank { existing?.title?.ifBlank { mk.mangaId } ?: mk.mangaId }),
                    )
                }
            }

            for ((triple, op) in chaptersToEnsure) {
                val existing = manifestStore.getChapterManifest(triple.first, triple.third)
                if (existing == null) {
                    manifestStore.syncChapterPages(
                        sourceId = triple.first,
                        mangaId = triple.second,
                        chapterId = triple.third,
                        chapterTitle = op.chapterTitle,
                        chapterNumber = op.chapterNumber,
                        pageUrls = emptyList(),
                        updatedAtMs = op.record.cachedAtMs,
                    )
                } else if (existing.chapterTitle.isBlank() && op.chapterTitle.isNotBlank()) {
                    manifestStore.syncChapterPages(
                        sourceId = triple.first,
                        mangaId = triple.second,
                        chapterId = triple.third,
                        chapterTitle = op.chapterTitle,
                        chapterNumber = if (op.chapterNumber > 0.0) op.chapterNumber else existing.chapterNumber,
                        pageUrls = existing.pageUrls,
                        updatedAtMs = op.record.cachedAtMs,
                    )
                }
            }

            if (imageRecords.isNotEmpty()) {
                manifestStore.upsertCachedImages(imageRecords)
            }
            pendingUpserts.clear()
        }

        for (op in batch) {
            when (op) {
                is PendingOp.UpsertReaderPage, is PendingOp.UpsertRecord -> {
                    pendingUpserts.add(op)
                }
                is PendingOp.RemoveMetadata -> {
                    flushUpserts()
                    manifestStore.deleteCachedImageByKey(op.key)
                }
                is PendingOp.Flush -> {
                    flushAcks.add(op.ack)
                }
            }
        }
        flushUpserts()
        for (ack in flushAcks) {
            ack.complete(Unit)
        }
    }

    private suspend fun removeImageDiskKeys(keys: List<String>) {
        if (keys.isEmpty()) return
        val imageDisk = imageDiskCacheProvider() ?: return
        withContext(ioDispatcher) {
            for (key in keys) {
                runCatching { imageDisk.remove(key) }
            }
        }
    }

    private suspend fun readCombinedAutoDiskSize(imageDisk: DiskCache?, metaDisk: DiskCache?): Long =
        withContext(ioDispatcher) {
            runCatching { (imageDisk?.size ?: 0L) + (metaDisk?.size ?: 0L) }.getOrDefault(0L)
        }

    private fun updateChapterDownloadProgress(
        mangaKey: MangaKey,
        progress: ChapterDownloadProgress,
    ) {
        downloads.publish(mangaKey, progress)
    }

    private fun clearNonCompletedProgress(mangaKey: MangaKey, chapterId: String) {
        downloads.clearProgress(mangaKey, chapterId)
    }

    private fun removeChapterProgress(mangaKey: MangaKey, chapterId: String) {
        downloads.removeChapter(mangaKey, chapterId)
    }

    private fun probeImageDiskSize(diskCache: DiskCache, key: String): Long? =
        runCatching {
            diskCache.openSnapshot(key)?.use { snap ->
                diskCache.fileSystem.metadataOrNull(snap.data)?.size ?: 0L
            }
        }.getOrNull()

    private fun probeMetadataDiskSize(diskCache: DiskCache, key: String): Long? =
        runCatching {
            diskCache.openSnapshot(key)?.use { snap ->
                val fs = diskCache.fileSystem
                val dataSize = fs.metadataOrNull(snap.data)?.size ?: 0L
                val metaSize = fs.metadataOrNull(snap.metadata)?.size ?: 0L
                dataSize + metaSize
            }
        }.getOrNull()

    private fun pageFileName(index: Int): String = "${index.toString().padStart(4, '0')}.img"

    private fun localPageDiskKey(sourceId: String, mangaId: String, chapterId: String, pageIndex: Int): String =
        "local|$sourceId|$mangaId|$chapterId|$pageIndex"

    private fun pageLookupKey(sourceId: String, mangaId: String, chapterId: String, pageIndex: Int): String =
        "$sourceId|$mangaId|$chapterId|$pageIndex"

    private fun chapterLookupKey(sourceId: String, mangaId: String, chapterId: String): String =
        "$sourceId|$mangaId|$chapterId"

    companion object {
        private const val RECORD_BATCH_WINDOW_MS = 35L
        private const val FLUSH_ACK_TIMEOUT_MS = 10_000L
        private const val CHAPTER_MANIFEST_FILE_NAME = "manifest.json"
        private const val CHAPTER_COMPLETE_FILE_NAME = ".complete"
        private const val RECORD_BATCH_MAX_SIZE = 64
        private const val FIFO_EVICT_BATCH_SIZE = 256
        private const val PAGE_DOWNLOAD_CONCURRENCY = 3
        private const val MAX_CONCURRENT_CHAPTER_DOWNLOADS = 2
        private const val SYSTEM_DISK_ENTRY_KEY = "__system_disk_cache__"
    }
}
