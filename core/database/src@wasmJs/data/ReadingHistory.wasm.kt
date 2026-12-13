package com.masfana.fanacumik.data

import com.masfana.fanacumik.domain.FlushableHistory
import com.masfana.fanacumik.platform.currentTimeMillis
import kotlinx.browser.localStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
/**
 * Browser history store. Mirrors the SQLite semantics (one row per chapter, latest-per-manga
 * compaction, newest-first ordering with insertion-order tiebreak) on top of `localStorage`.
 */
internal class ReadingHistory(
    private val storageKey: String = STORAGE_KEY,
) : HistoryStore, ManifestCacheStore, FlushableHistory {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val _revision = MutableStateFlow(0L)
    override val revision: StateFlow<Long> = _revision.asStateFlow()
    private var rows: MutableList<HistoryCheckpoint>? = null
    private val entryKeyPrefix = "$storageKey/entry/"
    private var closed = false
    private val dirtyEntries = LinkedHashMap<String, HistoryCheckpoint>()
    private val deletedKeys = LinkedHashSet<String>()
    private var legacyKeyPendingRemoval = false
    private val isDirty: Boolean
        get() = dirtyEntries.isNotEmpty() || deletedKeys.isNotEmpty() || legacyKeyPendingRemoval
    private var lastPersistAtMs = 0L
    private var quotaRetryAttempt = 0
    private var pendingFlushJob: Job? = null
    private var flushScope: CoroutineScope? = null
    private val mangaManifests = LinkedHashMap<Pair<String, String>, MangaManifestRecord>()
    private val chapterManifests = LinkedHashMap<Triple<String, String, String>, ChapterManifestRecord>()
    private val cachedImages = LinkedHashMap<String, CachedImageRecord>()

    override suspend fun upsertCheckpoint(entry: HistoryCheckpoint, notify: Boolean): Unit = mutex.withLock {
        val all = load()
        val normalized = entry.normalized()
        val index = all.indexOfFirst {
            it.sourceId == normalized.sourceId &&
                it.mangaId == normalized.mangaId &&
                it.chapterId == normalized.chapterId
        }
        val updated = if (index >= 0) {
            val existing = all[index]
            val mergedTotal = if (normalized.chapterTotal != null && normalized.chaptersSyncedAtMs >= existing.chaptersSyncedAtMs) {
                normalized.chapterTotal
            } else {
                existing.chapterTotal
            }
            normalized.copy(
                coverUrl = if (normalized.coverUrl.isNotEmpty()) normalized.coverUrl else existing.coverUrl,
                chapterNumber = normalized.chapterNumber ?: existing.chapterNumber,
                chapterTotal = mergedTotal,
                chaptersSyncedAtMs = maxOf(existing.chaptersSyncedAtMs, normalized.chaptersSyncedAtMs),
            ).also { all[index] = it }
        } else {
            normalized.also { all += it }
        }
        if (updated.chapterTotal != null && updated.chaptersSyncedAtMs > 0L) {
            for (i in all.indices) {
                val sibling = all[i]
                if (sibling.sourceId == updated.sourceId &&
                    sibling.mangaId == updated.mangaId &&
                    sibling.chapterId != updated.chapterId &&
                    updated.chaptersSyncedAtMs >= sibling.chaptersSyncedAtMs &&
                    (sibling.chapterTotal != updated.chapterTotal || sibling.chaptersSyncedAtMs != updated.chaptersSyncedAtMs)
                ) {
                    val syncedSibling = sibling.copy(
                        chapterTotal = updated.chapterTotal,
                        chaptersSyncedAtMs = updated.chaptersSyncedAtMs,
                    )
                    all[i] = syncedSibling
                    dirtyEntries[entryStorageKey(syncedSibling)] = syncedSibling
                }
            }
        }
        val key = entryStorageKey(updated)
        deletedKeys.remove(key)
        dirtyEntries[key] = updated
        trimToCapLocked(all)
        if (notify) _revision.value += 1L
        val now = currentTimeMillis()
        val elapsed = now - lastPersistAtMs
        if (lastPersistAtMs == 0L || elapsed >= PERSIST_THROTTLE_MS) {
            flushLocked(all, now)
        } else {
            scheduleFlushLocked(PERSIST_THROTTLE_MS - elapsed)
        }
    }

    override suspend fun listRecent(limit: Int, offset: Int): List<HistoryCheckpoint> = mutex.withLock {
        val latestPerManga = LinkedHashMap<Pair<String, String>, HistoryCheckpoint>()
        for (row in load()) {
            val key = row.sourceId to row.mangaId
            val current = latestPerManga[key]
            if (current == null || LATEST_CHECKPOINT_COMPARATOR.compare(row, current) < 0) {
                latestPerManga[key] = row
            }
        }
        latestPerManga.values
            .sortedWith(
                compareByDescending<HistoryCheckpoint> { it.updatedAtMs }
                    .thenBy { it.sourceId }
                    .thenBy { it.mangaId }
                    .thenBy { it.chapterId },
            )
            .drop(offset.coerceAtLeast(0))
            .take(limit.coerceAtLeast(1))
            .map { it.normalized() }
    }

    override suspend fun latestGlobal(): HistoryCheckpoint? = mutex.withLock {
        val all = load()
        if (all.isEmpty()) return@withLock null
        var best = all[0]
        for (i in 1 until all.size) {
            val candidate = all[i]
            if (isPreferredGlobal(candidate, best)) {
                best = candidate
            }
        }
        best.normalized()
    }

    override suspend fun latestForManga(sourceId: String, mangaId: String): HistoryCheckpoint? = mutex.withLock {
        load().filter { it.sourceId == sourceId && it.mangaId == mangaId }
            .minWithOrNull(LATEST_CHECKPOINT_COMPARATOR)
            ?.normalized()
    }

    override suspend fun entriesForManga(
        sourceId: String,
        mangaId: String,
    ): Map<String, HistoryCheckpoint> = mutex.withLock {
        load().filter { it.sourceId == sourceId && it.mangaId == mangaId }
            .associate { it.chapterId to it.normalized() }
    }

    override suspend fun clearAll(): Unit = mutex.withLock {
        val all = load()
        for (row in all) {
            deletedKeys += entryStorageKey(row)
        }
        dirtyEntries.clear()
        legacyKeyPendingRemoval = true
        all.clear()
        pruneDanglingManifestsLocked()
        flushLocked(all, currentTimeMillis())
        _revision.value += 1L
    }

    override suspend fun deleteEntry(
        sourceId: String,
        mangaId: String,
        chapterId: String,
    ): Unit = mutex.withLock {
        val all = load()
        val removed = all.removeAll {
            it.sourceId == sourceId && it.mangaId == mangaId && it.chapterId == chapterId
        }
        if (removed) {
            val key = entryStorageKey(sourceId, mangaId, chapterId)
            dirtyEntries.remove(key)
            deletedKeys += key
        }
        pruneDanglingManifestsLocked()
        flushLocked(all, currentTimeMillis())
        _revision.value += 1L
    }

    override suspend fun deleteManga(sourceId: String, mangaId: String): Unit = mutex.withLock {
        val all = load()
        val iterator = all.iterator()
        while (iterator.hasNext()) {
            val row = iterator.next()
            if (row.sourceId == sourceId && row.mangaId == mangaId) {
                iterator.remove()
                val key = entryStorageKey(row)
                dirtyEntries.remove(key)
                deletedKeys += key
            }
        }
        pruneDanglingManifestsLocked()
        flushLocked(all, currentTimeMillis())
        _revision.value += 1L
    }

    override suspend fun markChaptersRead(
        sourceId: String,
        mangaId: String,
        mangaTitle: String,
        coverUrl: String,
        chapters: List<Chapter>,
        chapterTotal: Int?,
        chaptersSyncedAtMs: Long,
    ): Unit = mutex.withLock {
        if (chapters.isEmpty()) return@withLock
        val all = load()
        val indexByChapterId = HashMap<String, Int>(all.size)
        all.forEachIndexed { index, row ->
            if (row.sourceId == sourceId && row.mangaId == mangaId) {
                indexByChapterId[row.chapterId] = index
            }
        }
        for (chapter in chapters) {
            val index = indexByChapterId[chapter.id] ?: -1
            val updated = if (index >= 0) {
                val existing = all[index]
                val mergedTotal = if (chapterTotal != null && chaptersSyncedAtMs >= existing.chaptersSyncedAtMs) {
                    chapterTotal
                } else {
                    existing.chapterTotal
                }
                existing.copy(
                    mangaTitle = if (mangaTitle.isNotEmpty()) mangaTitle else existing.mangaTitle,
                    chapterTitle = if (chapter.title.isNotBlank()) chapter.title else existing.chapterTitle,
                    coverUrl = if (coverUrl.isNotEmpty()) coverUrl else existing.coverUrl,
                    completed = true,
                    chapterNumber = chapter.number,
                    chapterTotal = mergedTotal,
                    chaptersSyncedAtMs = maxOf(existing.chaptersSyncedAtMs, chaptersSyncedAtMs),
                ).also { all[index] = it }
            } else {
                HistoryCheckpoint(
                    sourceId = sourceId,
                    mangaId = mangaId,
                    chapterId = chapter.id,
                    mangaTitle = mangaTitle,
                    chapterTitle = chapter.title,
                    pageIndex = 0,
                    pageCount = 1,
                    offsetFraction = 0f,
                    completed = true,
                    updatedAtMs = 0L,
                    coverUrl = coverUrl,
                    chapterNumber = chapter.number,
                    chapterTotal = chapterTotal,
                    chaptersSyncedAtMs = chaptersSyncedAtMs,
                ).also {
                    all += it
                    indexByChapterId[chapter.id] = all.lastIndex
                }
            }
            val key = entryStorageKey(updated)
            deletedKeys.remove(key)
            dirtyEntries[key] = updated
        }
        trimToCapLocked(all)
        flushLocked(all, currentTimeMillis())
        _revision.value += 1L
    }

    override suspend fun markChaptersUnread(
        sourceId: String,
        mangaId: String,
        chapterIds: List<String>,
    ): Unit = mutex.withLock {
        if (chapterIds.isEmpty()) return@withLock
        val targetChapters = chapterIds.toHashSet()
        val all = load()
        val iterator = all.iterator()
        while (iterator.hasNext()) {
            val row = iterator.next()
            if (
                row.sourceId == sourceId &&
                row.mangaId == mangaId &&
                row.chapterId in targetChapters
            ) {
                val key = entryStorageKey(row)
                iterator.remove()
                dirtyEntries.remove(key)
                deletedKeys += key
            }
        }
        pruneDanglingManifestsLocked()
        flushLocked(all, currentTimeMillis())
        _revision.value += 1L
    }

    override suspend fun updateMangaMetadataBatch(
        updates: List<MangaChapterMetaUpdate>,
        notify: Boolean,
    ): Unit = mutex.withLock {
        if (updates.isEmpty()) return@withLock
        val byManga = HashMap<Pair<String, String>, MangaChapterMetaUpdate>(updates.size)
        for (u in updates) {
            byManga[u.sourceId to u.mangaId] = u
        }
        val all = load()
        var changed = false
        for (i in all.indices) {
            val row = all[i]
            val u = byManga[row.sourceId to row.mangaId] ?: continue
            val nextTotal = if (u.chapterTotal != null && u.syncedAtMs >= row.chaptersSyncedAtMs) {
                u.chapterTotal
            } else {
                row.chapterTotal
            }
            val nextSynced = maxOf(row.chaptersSyncedAtMs, u.syncedAtMs)
            val uCover = u.coverUrl
            val nextCover = if (!uCover.isNullOrBlank() && row.coverUrl.isBlank()) uCover else row.coverUrl
            val isTargetChapter = u.chapterId != null && row.chapterId == u.chapterId
            val uTitle = u.chapterTitle
            val nextTitle = if (isTargetChapter && !uTitle.isNullOrBlank()) uTitle else row.chapterTitle
            val nextNumber = if (isTargetChapter && u.chapterNumber != null) u.chapterNumber else row.chapterNumber
            if (nextTotal != row.chapterTotal ||
                nextSynced != row.chaptersSyncedAtMs ||
                nextCover != row.coverUrl ||
                nextTitle != row.chapterTitle ||
                nextNumber != row.chapterNumber
            ) {
                val updated = row.copy(
                    chapterTotal = nextTotal,
                    chaptersSyncedAtMs = nextSynced,
                    coverUrl = nextCover,
                    chapterTitle = nextTitle,
                    chapterNumber = nextNumber,
                )
                all[i] = updated
                val key = entryStorageKey(updated)
                deletedKeys.remove(key)
                dirtyEntries[key] = updated
                changed = true
            }
        }
        if (changed) {
            flushLocked(all, currentTimeMillis())
            if (notify) _revision.value += 1L
        }
    }

    private fun mergeMangaManifest(
        existing: MangaManifestRecord?,
        incoming: MangaManifestRecord,
    ): MangaManifestRecord {
        if (existing == null) return incoming
        return incoming.copy(
            title = incoming.title.ifBlank { existing.title },
            coverUrl = incoming.coverUrl.ifBlank { existing.coverUrl },
            description = incoming.description.ifBlank { existing.description },
            authors = incoming.authors.ifEmpty { existing.authors },
            status = incoming.status.ifBlank { existing.status },
            genres = incoming.genres.ifEmpty { existing.genres },
        )
    }

    override suspend fun upsertMangaManifest(record: MangaManifestRecord): Unit = mutex.withLock {
        checkOpen()
        val key = record.sourceId to record.mangaId
        mangaManifests[key] = mergeMangaManifest(mangaManifests[key], record)
    }

    override suspend fun getMangaManifest(sourceId: String, mangaId: String): MangaManifestRecord? = mutex.withLock {
        checkOpen()
        mangaManifests[sourceId to mangaId]
    }

    override suspend fun syncSeriesChapters(
        manga: MangaManifestRecord,
        chapters: List<ChapterManifestRecord>,
    ): SeriesSyncResult = mutex.withLock {
        checkOpen()
        val mangaKey = manga.sourceId to manga.mangaId
        mangaManifests[mangaKey] = mergeMangaManifest(mangaManifests[mangaKey], manga)
        val incomingKeys = HashSet<Triple<String, String, String>>(chapters.size)
        for (chapter in chapters) {
            val key = Triple(chapter.sourceId, chapter.mangaId, chapter.chapterId)
            incomingKeys += key
            val existing = chapterManifests[key]
            chapterManifests[key] = if (chapter.pageUrls.isEmpty() && existing != null && existing.pageUrls.isNotEmpty()) {
                chapter.copy(
                    pageUrls = existing.pageUrls,
                    pageCount = if (chapter.pageCount > 0) chapter.pageCount else existing.pageCount,
                )
            } else {
                chapter
            }
        }

        val history = load()
        val removedChapterIds = mutableListOf<String>()
        val removedDiskKeys = mutableListOf<String>()
        val removedLocalRelPaths = mutableListOf<String>()

        val chapterIterator = chapterManifests.entries.iterator()
        while (chapterIterator.hasNext()) {
            val (key, chapter) = chapterIterator.next()
            if (key.first != manga.sourceId || key.second != manga.mangaId || key in incomingKeys) {
                continue
            }
            val referencedByHistory = history.any {
                it.sourceId == key.first && it.mangaId == key.second && it.chapterId == key.third
            }
            if (referencedByHistory) continue
            val hasLocalImages = cachedImages.values.any {
                it.sourceId == key.first && it.mangaId == key.second && it.chapterId == key.third && it.isLocal
            }
            if (hasLocalImages) continue

            chapterIterator.remove()
            removedChapterIds += chapter.chapterId
            val imgIterator = cachedImages.entries.iterator()
            while (imgIterator.hasNext()) {
                val img = imgIterator.next().value
                if (img.sourceId == key.first && img.mangaId == key.second && img.chapterId == key.third && !img.isLocal) {
                    imgIterator.remove()
                    removedDiskKeys += img.diskKey
                    img.localRelPath?.let { removedLocalRelPaths += it }
                }
            }
        }

        SeriesSyncResult(
            removedChapterIds = removedChapterIds,
            removedDiskKeys = removedDiskKeys,
            removedLocalRelPaths = removedLocalRelPaths,
        )
    }

    override suspend fun listChaptersForManga(sourceId: String, mangaId: String): List<ChapterManifestRecord> =
        mutex.withLock {
            checkOpen()
            chapterManifests.values
                .filter { it.sourceId == sourceId && it.mangaId == mangaId }
                .sortedWith(compareBy<ChapterManifestRecord> { it.sortOrder }.thenBy { it.chapterId })
        }

    override suspend fun getChapterManifest(sourceId: String, chapterId: String): ChapterManifestRecord? =
        mutex.withLock {
            checkOpen()
            chapterManifests.values.firstOrNull { it.sourceId == sourceId && it.chapterId == chapterId }
        }

    override suspend fun syncChapterPages(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        chapterTitle: String,
        chapterNumber: Double,
        pageUrls: List<String>,
        updatedAtMs: Long,
    ): ChapterUrlDiff = mutex.withLock {
        checkOpen()
        val key = Triple(sourceId, mangaId, chapterId)
        val existing = chapterManifests[key]
        val urlsCopy = pageUrls.toList()
        chapterManifests[key] = ChapterManifestRecord(
            sourceId = sourceId,
            mangaId = mangaId,
            chapterId = chapterId,
            chapterTitle = chapterTitle,
            chapterNumber = chapterNumber,
            sortOrder = existing?.sortOrder ?: 0,
            pageUrls = urlsCopy,
            pageCount = urlsCopy.size,
            updatedAtMs = updatedAtMs,
        )

        val removedKeys = mutableListOf<String>()
        val removedLocalPaths = mutableListOf<String>()
        val imgIterator = cachedImages.entries.iterator()
        while (imgIterator.hasNext()) {
            val img = imgIterator.next().value
            if (img.sourceId == sourceId &&
                img.mangaId == mangaId &&
                img.chapterId == chapterId &&
                img.category == CachedImageCategory.PAGE
            ) {
                val stale = img.pageIndex < 0 ||
                    img.pageIndex >= urlsCopy.size ||
                    img.url != urlsCopy[img.pageIndex]
                if (stale) {
                    imgIterator.remove()
                    removedKeys += img.diskKey
                    img.localRelPath?.let { removedLocalPaths += it }
                }
            }
        }

        ChapterUrlDiff(
            chapterId = chapterId,
            removedOrChangedDiskKeys = removedKeys,
            removedLocalRelPaths = removedLocalPaths,
        )
    }

    override suspend fun upsertCachedImage(record: CachedImageRecord): Unit = mutex.withLock {
        checkOpen()
        upsertCachedImageLocked(record)
    }

    override suspend fun upsertCachedImages(records: List<CachedImageRecord>): Unit = mutex.withLock {
        checkOpen()
        for (record in records) {
            upsertCachedImageLocked(record)
        }
    }

    override suspend fun listAllCachedImages(): List<CachedImageRecord> = mutex.withLock {
        checkOpen()
        cachedImages.values.toList()
    }

    override suspend fun listCachedImagesForChapter(
        sourceId: String,
        mangaId: String,
        chapterId: String,
    ): List<CachedImageRecord> = mutex.withLock {
        checkOpen()
        cachedImages.values
            .filter { it.sourceId == sourceId && it.mangaId == mangaId && it.chapterId == chapterId }
            .sortedWith(compareBy<CachedImageRecord> { it.pageIndex }.thenBy { it.diskKey })
    }

    override suspend fun listAllMangaManifests(): List<MangaManifestRecord> = mutex.withLock {
        checkOpen()
        mangaManifests.values.toList()
    }

    override suspend fun listAllChapterManifests(): List<ChapterManifestRecord> = mutex.withLock {
        checkOpen()
        chapterManifests.values.toList()
    }

    override suspend fun listAutoCachedImagesFifo(limit: Int): List<CachedImageRecord> = mutex.withLock {
        checkOpen()
        if (limit <= 0) return@withLock emptyList()
        cachedImages.values
            .filter { !it.isLocal }
            .sortedWith(compareBy<CachedImageRecord> { it.cachedAtMs }.thenBy { it.diskKey })
            .take(limit)
    }

    override suspend fun deleteCachedImageByKey(diskKey: String): Unit = mutex.withLock {
        checkOpen()
        cachedImages.remove(diskKey)
    }

    override suspend fun deleteCachedImagesByKeys(diskKeys: List<String>): Unit = mutex.withLock {
        checkOpen()
        for (diskKey in diskKeys) {
            cachedImages.remove(diskKey)
        }
    }

    override suspend fun deleteCachedChapterImages(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        includeLocal: Boolean,
    ): Unit = mutex.withLock {
        checkOpen()
        val iterator = cachedImages.entries.iterator()
        while (iterator.hasNext()) {
            val img = iterator.next().value
            if (img.sourceId == sourceId &&
                img.mangaId == mangaId &&
                img.chapterId == chapterId &&
                (includeLocal || !img.isLocal)
            ) {
                iterator.remove()
            }
        }
    }

    override suspend fun deleteCachedSeriesImages(
        sourceId: String,
        mangaId: String,
        includeLocal: Boolean,
    ): Unit = mutex.withLock {
        checkOpen()
        val iterator = cachedImages.entries.iterator()
        while (iterator.hasNext()) {
            val img = iterator.next().value
            if (img.sourceId == sourceId && img.mangaId == mangaId && (includeLocal || !img.isLocal)) {
                iterator.remove()
            }
        }
    }

    override suspend fun deleteCachedImagesByCategory(category: String, includeLocal: Boolean): Unit = mutex.withLock {
        checkOpen()
        val iterator = cachedImages.entries.iterator()
        while (iterator.hasNext()) {
            val img = iterator.next().value
            if (img.category == category && (includeLocal || !img.isLocal)) {
                iterator.remove()
            }
        }
    }

    override suspend fun clearAutoCachedImages(): Unit = mutex.withLock {
        checkOpen()
        val iterator = cachedImages.entries.iterator()
        while (iterator.hasNext()) {
            if (!iterator.next().value.isLocal) {
                iterator.remove()
            }
        }
    }

    override suspend fun clearLocalCachedImages(): Unit = mutex.withLock {
        checkOpen()
        val iterator = cachedImages.entries.iterator()
        while (iterator.hasNext()) {
            if (iterator.next().value.isLocal) {
                iterator.remove()
            }
        }
    }

    override suspend fun clearAllCachedImages(): Unit = mutex.withLock {
        checkOpen()
        cachedImages.clear()
    }

    override suspend fun cachedImageByteTotals(): CachedImageByteTotals = mutex.withLock {
        checkOpen()
        var localBytes = 0L
        var autoBytes = 0L
        var metadataBytes = 0L
        for (img in cachedImages.values) {
            if (img.isLocal) {
                localBytes += img.bytes
            } else if (img.category == CachedImageCategory.METADATA) {
                metadataBytes += img.bytes
            } else {
                autoBytes += img.bytes
            }
        }
        CachedImageByteTotals(localBytes, autoBytes, metadataBytes)
    }

    override suspend fun listAllHistoryEntries(): List<HistoryCheckpoint> = mutex.withLock {
        load().map { it.normalized() }
    }

    override suspend fun pruneDanglingManifests(): DanglingPruneResult = mutex.withLock {
        checkOpen()
        pruneDanglingManifestsLocked()
    }

    override fun flushSync() {
        if (closed || !isDirty) return
        pendingFlushJob?.cancel()
        pendingFlushJob = null
        rows?.let {
            persistLocked(it)
            lastPersistAtMs = currentTimeMillis()
        }
    }

    override suspend fun close() {
        if (closed) return
        pendingFlushJob?.cancel()
        pendingFlushJob = null
        if (isDirty) {
            rows?.let { persistLocked(it) }
        }
        closed = true
        flushScope?.cancel()
        flushScope = null
    }

    private fun load(): MutableList<HistoryCheckpoint> {
        checkOpen()
        rows?.let { return it }
        val restored = mutableListOf<HistoryCheckpoint>()
        val seenKeys = HashSet<String>()
        val storageLen = runCatching { localStorage.length }.getOrDefault(0)
        for (i in 0 until storageLen) {
            val key = runCatching { localStorage.key(i) }.getOrNull() ?: continue
            if (!key.startsWith(entryKeyPrefix)) continue
            val raw = runCatching { localStorage.getItem(key) }.getOrNull()
            val entry = if (raw.isNullOrBlank()) {
                null
            } else {
                runCatching { json.decodeFromString<HistoryCheckpoint>(raw) }.getOrNull()
            }
            if (entry == null) {
                deletedKeys += key
                continue
            }
            val normalized = entry.normalized()
            val expectedKey = entryStorageKey(normalized)
            if (seenKeys.add(expectedKey)) {
                restored += normalized
            }
            if (key != expectedKey) {
                deletedKeys += key
                dirtyEntries[expectedKey] = normalized
            }
        }

        val legacyRaw = runCatching { localStorage.getItem(storageKey) }.getOrNull()
        if (!legacyRaw.isNullOrBlank()) {
            val legacyRows = runCatching {
                json.decodeFromString<List<HistoryCheckpoint>>(legacyRaw)
            }.getOrNull()
            if (legacyRows != null) {
                for (entry in legacyRows) {
                    val normalized = entry.normalized()
                    val key = entryStorageKey(normalized)
                    if (seenKeys.add(key)) {
                        restored += normalized
                        dirtyEntries[key] = normalized
                    }
                }
            }
            legacyKeyPendingRemoval = true
        }

        trimToCapLocked(restored, MAX_PERSISTED_ROWS)
        rows = restored
        if (isDirty) {
            persistLocked(restored)
        }
        return restored
    }

    private fun checkOpen() {
        check(!closed) { "ReadingHistory has been closed" }
    }

    private fun upsertCachedImageLocked(record: CachedImageRecord) {
        val existing = cachedImages[record.diskKey]
        // Local rows keep their own timestamp; a non-local rewrite of a local row keeps it too.
        // A non-local rewrite of a non-local row refreshes the access timestamp so re-reading a
        // chapter moves its pages to the newest end of the FIFO eviction order.
        val cachedAtMs = if (existing != null && existing.isLocal && !record.isLocal) {
            existing.cachedAtMs
        } else {
            record.cachedAtMs
        }
        cachedImages[record.diskKey] = if (cachedAtMs == record.cachedAtMs) {
            record
        } else {
            record.copy(cachedAtMs = cachedAtMs)
        }
    }

    private fun pruneDanglingManifestsLocked(): DanglingPruneResult {
        val history = load()
        val historyChapters = HashSet<Triple<String, String, String>>(history.size)
        val historyMangas = HashSet<Pair<String, String>>(history.size)
        for (row in history) {
            historyChapters += Triple(row.sourceId, row.mangaId, row.chapterId)
            historyMangas += row.sourceId to row.mangaId
        }

        val imageChapters = HashSet<Triple<String, String, String>>(cachedImages.size)
        val imageMangas = HashSet<Pair<String, String>>(cachedImages.size)
        for (img in cachedImages.values) {
            imageChapters += Triple(img.sourceId, img.mangaId, img.chapterId)
            imageMangas += img.sourceId to img.mangaId
        }

        var prunedChapters = 0
        val chapterIterator = chapterManifests.entries.iterator()
        while (chapterIterator.hasNext()) {
            val key = chapterIterator.next().key
            if (key !in historyChapters && key !in imageChapters) {
                chapterIterator.remove()
                prunedChapters++
            }
        }

        val remainingChapterMangas = HashSet<Pair<String, String>>(chapterManifests.size)
        for (key in chapterManifests.keys) {
            remainingChapterMangas += key.first to key.second
        }

        var prunedMangas = 0
        val mangaIterator = mangaManifests.entries.iterator()
        while (mangaIterator.hasNext()) {
            val key = mangaIterator.next().key
            if (key !in historyMangas && key !in remainingChapterMangas && key !in imageMangas) {
                mangaIterator.remove()
                prunedMangas++
            }
        }

        return DanglingPruneResult(
            prunedImageRows = 0,
            prunedChapterRows = prunedChapters,
            prunedMangaRows = prunedMangas,
        )
    }

    private fun scheduleFlushLocked(delayMs: Long) {
        if (pendingFlushJob?.isActive == true) return
        val scope = flushScope ?: CoroutineScope(SupervisorJob() + Dispatchers.Default).also { flushScope = it }
        pendingFlushJob = scope.launch {
            delay(delayMs.coerceAtLeast(1L))
            mutex.withLock {
                if (!closed && isDirty) {
                    val all = rows ?: return@withLock
                    flushLocked(all, currentTimeMillis())
                }
            }
        }
    }

    private fun flushLocked(all: MutableList<HistoryCheckpoint>, nowMs: Long) {
        pendingFlushJob?.cancel()
        pendingFlushJob = null
        persistLocked(all)
        lastPersistAtMs = nowMs
    }

    private fun persistLocked(all: MutableList<HistoryCheckpoint>) {
        trimToCapLocked(all, MAX_PERSISTED_ROWS)
        flushDeletedKeysLocked()
        if (dirtyEntries.isNotEmpty()) {
            val writeFailed = writeDirtyEntriesLocked()
            val retryFailed = if (writeFailed && all.size > 1) {
                val prunedCap = ((all.size * 3) / 4).coerceAtLeast(1)
                trimToCapLocked(all, prunedCap)
                flushDeletedKeysLocked()
                writeDirtyEntriesLocked()
            } else {
                writeFailed
            }
            if (retryFailed) {
                // Rows stay dirty and flush on the next mutation once the retry budget is spent.
                quotaRetryAttempt += 1
                if (quotaRetryAttempt <= MAX_QUOTA_RETRY_ATTEMPTS) {
                    val retryDelayMs = (QUOTA_RETRY_BASE_DELAY_MS shl (quotaRetryAttempt - 1).coerceAtMost(5))
                        .coerceAtMost(MAX_QUOTA_RETRY_DELAY_MS)
                    scheduleFlushLocked(retryDelayMs)
                }
            } else {
                quotaRetryAttempt = 0
            }
        }
        if (legacyKeyPendingRemoval && dirtyEntries.isEmpty()) {
            runCatching { localStorage.removeItem(storageKey) }
            legacyKeyPendingRemoval = false
        }
    }

    private fun flushDeletedKeysLocked() {
        if (deletedKeys.isEmpty()) return
        val iterator = deletedKeys.iterator()
        while (iterator.hasNext()) {
            val key = iterator.next()
            runCatching { localStorage.removeItem(key) }
            iterator.remove()
        }
    }

    private fun writeDirtyEntriesLocked(): Boolean {
        if (dirtyEntries.isEmpty()) return false
        val iterator = dirtyEntries.entries.iterator()
        while (iterator.hasNext()) {
            val (key, entry) = iterator.next()
            val result = runCatching {
                localStorage.setItem(key, json.encodeToString(entry))
            }
            if (result.isFailure) {
                return true
            }
            iterator.remove()
        }
        return false
    }

    private fun trimToCapLocked(all: MutableList<HistoryCheckpoint>, maxSize: Int = MAX_PERSISTED_ROWS) {
        if (all.size <= maxSize) return
        val keepIndices = all.indices
            .sortedWith(compareByDescending<Int> { all[it].updatedAtMs }.thenByDescending { it })
            .take(maxSize)
            .toHashSet()
        var writeIdx = 0
        for (i in all.indices) {
            val row = all[i]
            if (i in keepIndices) {
                all[writeIdx++] = row
            } else {
                val key = entryStorageKey(row)
                dirtyEntries.remove(key)
                deletedKeys += key
            }
        }
        while (all.size > writeIdx) {
            all.removeAt(all.lastIndex)
        }
    }

    private fun entryStorageKey(entry: HistoryCheckpoint): String =
        entryStorageKey(entry.sourceId, entry.mangaId, entry.chapterId)

    private fun entryStorageKey(sourceId: String, mangaId: String, chapterId: String): String =
        "$entryKeyPrefix${encodeKeyPart(sourceId)}|${encodeKeyPart(mangaId)}|${encodeKeyPart(chapterId)}"

    private fun encodeKeyPart(value: String): String {
        var sb: StringBuilder? = null
        for (i in value.indices) {
            val c = value[i]
            if (c == '%' || c == '|') {
                if (sb == null) {
                    sb = StringBuilder(value.length + 4)
                    sb.append(value, 0, i)
                }
                sb.append(if (c == '%') "%25" else "%7C")
            } else {
                sb?.append(c)
            }
        }
        return sb?.toString() ?: value
    }

    private fun isPreferredGlobal(candidate: HistoryCheckpoint, current: HistoryCheckpoint): Boolean {
        if (candidate.updatedAtMs != current.updatedAtMs) {
            return candidate.updatedAtMs > current.updatedAtMs
        }
        val sourceCmp = candidate.sourceId.compareTo(current.sourceId)
        if (sourceCmp != 0) return sourceCmp < 0
        val mangaCmp = candidate.mangaId.compareTo(current.mangaId)
        if (mangaCmp != 0) return mangaCmp < 0
        return candidate.chapterId < current.chapterId
    }

    private companion object {
        const val STORAGE_KEY = "fana-cumik/history-v1"
        const val PERSIST_THROTTLE_MS = 5_000L
        const val MAX_PERSISTED_ROWS = 500
        const val MAX_QUOTA_RETRY_ATTEMPTS = 6
        const val QUOTA_RETRY_BASE_DELAY_MS = 500L
        const val MAX_QUOTA_RETRY_DELAY_MS = 30_000L
    }
}