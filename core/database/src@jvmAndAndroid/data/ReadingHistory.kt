package com.masfana.fanacumik.data

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

internal class ReadingHistory(
    private val dbPath: String,
    private val driver: BundledSQLiteDriver = BundledSQLiteDriver(),
) : HistoryStore, ManifestCacheStore {
    private val dbDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val readDispatcher = Dispatchers.IO.limitedParallelism(1)
    private var connection: SQLiteConnection? = null
    private var readConnection: SQLiteConnection? = null
    private var upsertStatement: SQLiteStatement? = null
    private var listRecentStatement: SQLiteStatement? = null
    @Volatile
    private var schemaReady = false
    @Volatile
    private var closed = false

    private val _revision = MutableStateFlow(0L)
    override val revision: StateFlow<Long> = _revision.asStateFlow()

    override suspend fun upsertCheckpoint(entry: HistoryCheckpoint, notify: Boolean): Unit = withContext(dbDispatcher) {
        val safeCount = entry.pageCount.coerceAtLeast(1)
        val safeIndex = entry.pageIndex.coerceIn(0, safeCount - 1)
        val safeFraction = if (entry.offsetFraction.isFinite()) {
            entry.offsetFraction.coerceIn(0f, 0.9999f)
        } else {
            0f
        }
        retryOnce({ resetWriteConnection() }) {
            val stmt = upsertStatement ?: ensureConnection().prepare(UPSERT_SQL).also { upsertStatement = it }
            stmt.reset()
            stmt.clearBindings()
            stmt.bindText(1, entry.sourceId)
            stmt.bindText(2, entry.mangaId)
            stmt.bindText(3, entry.chapterId)
            stmt.bindText(4, entry.mangaTitle)
            stmt.bindText(5, entry.chapterTitle)
            stmt.bindInt(6, safeIndex)
            stmt.bindInt(7, safeCount)
            stmt.bindDouble(8, safeFraction.toDouble())
            stmt.bindInt(9, if (entry.completed) 1 else 0)
            stmt.bindLong(10, entry.updatedAtMs)
            stmt.bindText(11, entry.coverUrl)
            val chNum = entry.chapterNumber
            if (chNum != null) stmt.bindDouble(12, chNum) else stmt.bindNull(12)
            val chTot = entry.chapterTotal
            if (chTot != null) stmt.bindInt(13, chTot) else stmt.bindNull(13)
            stmt.bindLong(14, entry.chaptersSyncedAtMs)
            stmt.step()
        }
        if (notify) _revision.value += 1L
    }

    override suspend fun listRecent(limit: Int, offset: Int): List<HistoryCheckpoint> = withReadConnection { conn ->
        buildList {
            val stmt = listRecentStatement ?: conn.prepare(LIST_RECENT_SQL).also { listRecentStatement = it }
            stmt.reset()
            stmt.clearBindings()
            stmt.bindInt(1, limit.coerceAtLeast(1))
            stmt.bindInt(2, offset.coerceAtLeast(0))
            while (stmt.step()) {
                add(readRow(stmt))
            }
        }
    }

    override suspend fun latestGlobal(): HistoryCheckpoint? = withReadConnection { conn ->
        conn.prepare(LATEST_GLOBAL_SQL).use { stmt ->
            if (stmt.step()) readRow(stmt) else null
        }
    }

    override suspend fun latestForManga(sourceId: String, mangaId: String): HistoryCheckpoint? = withReadConnection { conn ->
        conn.prepare(LATEST_FOR_MANGA_SQL).use { stmt ->
            stmt.bindText(1, sourceId)
            stmt.bindText(2, mangaId)
            if (stmt.step()) readRow(stmt) else null
        }
    }

    override suspend fun entriesForManga(sourceId: String, mangaId: String): Map<String, HistoryCheckpoint> =
        withReadConnection { conn ->
            buildMap {
                conn.prepare(ENTRIES_FOR_MANGA_SQL).use { stmt ->
                    stmt.bindText(1, sourceId)
                    stmt.bindText(2, mangaId)
                    while (stmt.step()) {
                        val row = readRow(stmt)
                        put(row.chapterId, row)
                    }
                }
            }
        }

    override suspend fun clearAll(): Unit = withContext(dbDispatcher) {
        val conn = ensureConnection()
        inTransaction(conn) {
            conn.execSQL(CLEAR_ALL_SQL)
            pruneDanglingManifestsLocked(conn)
        }
        _revision.value += 1L
    }

    override suspend fun deleteEntry(sourceId: String, mangaId: String, chapterId: String): Unit =
        withContext(dbDispatcher) {
            val conn = ensureConnection()
            inTransaction(conn) {
                conn.prepare(DELETE_ENTRY_SQL).use { stmt ->
                    stmt.bindText(1, sourceId)
                    stmt.bindText(2, mangaId)
                    stmt.bindText(3, chapterId)
                    stmt.step()
                }
                pruneDanglingManifestsLocked(conn)
            }
            _revision.value += 1L
        }

    override suspend fun deleteManga(sourceId: String, mangaId: String): Unit =
        withContext(dbDispatcher) {
            val conn = ensureConnection()
            inTransaction(conn) {
                conn.prepare(DELETE_MANGA_SQL).use { stmt ->
                    stmt.bindText(1, sourceId)
                    stmt.bindText(2, mangaId)
                    stmt.step()
                }
                pruneDanglingManifestsLocked(conn)
            }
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
    ): Unit = withContext(dbDispatcher) {
        if (chapters.isEmpty()) return@withContext
        val conn = ensureConnection()
        inTransaction(conn) {
            conn.prepare(MARK_CHAPTER_READ_SQL).use { stmt ->
                for (chapter in chapters) {
                    stmt.bindText(1, sourceId)
                    stmt.bindText(2, mangaId)
                    stmt.bindText(3, chapter.id)
                    stmt.bindText(4, mangaTitle)
                    stmt.bindText(5, chapter.title)
                    stmt.bindText(6, coverUrl)
                    stmt.bindDouble(7, chapter.number)
                    if (chapterTotal != null) stmt.bindInt(8, chapterTotal) else stmt.bindNull(8)
                    stmt.bindLong(9, chaptersSyncedAtMs)
                    stmt.step()
                    stmt.reset()
                    stmt.clearBindings()
                }
            }
        }
        _revision.value += 1L
    }

    override suspend fun markChaptersUnread(
        sourceId: String,
        mangaId: String,
        chapterIds: List<String>,
    ): Unit = withContext(dbDispatcher) {
        if (chapterIds.isEmpty()) return@withContext
        val conn = ensureConnection()
        inTransaction(conn) {
            conn.prepare(MARK_CHAPTER_UNREAD_SQL).use { stmt ->
                for (chapterId in chapterIds) {
                    stmt.bindText(1, sourceId)
                    stmt.bindText(2, mangaId)
                    stmt.bindText(3, chapterId)
                    stmt.step()
                    stmt.reset()
                    stmt.clearBindings()
                }
            }
            pruneDanglingManifestsLocked(conn)
        }
        _revision.value += 1L
    }

    override suspend fun updateMangaMetadataBatch(
        updates: List<MangaChapterMetaUpdate>,
        notify: Boolean,
    ): Unit = withContext(dbDispatcher) {
        if (updates.isEmpty()) return@withContext
        val conn = ensureConnection()
        inTransaction(conn) {
            conn.prepare(UPDATE_MANGA_META_SQL).use { mangaStmt ->
                conn.prepare(UPDATE_CHAPTER_META_SQL).use { chStmt ->
                    for (u in updates) {
                        val chTot = u.chapterTotal
                        if (chTot != null) mangaStmt.bindInt(1, chTot) else mangaStmt.bindNull(1)
                        mangaStmt.bindLong(2, u.syncedAtMs)
                        if (chTot != null) mangaStmt.bindInt(3, chTot) else mangaStmt.bindNull(3)
                        mangaStmt.bindLong(4, u.syncedAtMs)
                        val cover = u.coverUrl.orEmpty()
                        mangaStmt.bindText(5, cover)
                        mangaStmt.bindText(6, cover)
                        mangaStmt.bindText(7, u.sourceId)
                        mangaStmt.bindText(8, u.mangaId)
                        mangaStmt.step()
                        mangaStmt.reset()
                        mangaStmt.clearBindings()

                        val chId = u.chapterId
                        if (chId != null) {
                            chStmt.bindText(1, u.chapterTitle.orEmpty())
                            chStmt.bindText(2, u.chapterTitle.orEmpty())
                            val chNum = u.chapterNumber
                            if (chNum != null) chStmt.bindDouble(3, chNum) else chStmt.bindNull(3)
                            chStmt.bindText(4, u.sourceId)
                            chStmt.bindText(5, u.mangaId)
                            chStmt.bindText(6, chId)
                            chStmt.step()
                            chStmt.reset()
                            chStmt.clearBindings()
                        }
                    }
                }
            }
        }
        if (notify) _revision.value += 1L
    }

    override suspend fun upsertMangaManifest(record: MangaManifestRecord): Unit = withContext(dbDispatcher) {
        val conn = ensureConnection()
        upsertMangaManifestLocked(conn, record)
    }

    override suspend fun getMangaManifest(sourceId: String, mangaId: String): MangaManifestRecord? =
        withReadConnection { conn ->
            conn.prepare(GET_MANGA_MANIFEST_SQL).use { stmt ->
                stmt.bindText(1, sourceId)
                stmt.bindText(2, mangaId)
                if (stmt.step()) readMangaManifest(stmt) else null
            }
        }

    override suspend fun syncSeriesChapters(
        manga: MangaManifestRecord,
        chapters: List<ChapterManifestRecord>,
    ): SeriesSyncResult = withContext(dbDispatcher) {
        val conn = ensureConnection()
        inTransaction(conn) {
            upsertMangaManifestLocked(conn, manga)

            if (chapters.isNotEmpty()) {
                conn.prepare(UPSERT_CHAPTER_MANIFEST_SYNC_SQL).use { stmt ->
                    for (chapter in chapters) {
                        val encodedUrls = encodeStringList(chapter.pageUrls)
                        val pageCount = if (chapter.pageUrls.isNotEmpty()) {
                            chapter.pageUrls.size
                        } else {
                            chapter.pageCount.coerceAtLeast(0)
                        }
                        stmt.bindText(1, chapter.sourceId)
                        stmt.bindText(2, chapter.mangaId)
                        stmt.bindText(3, chapter.chapterId)
                        stmt.bindText(4, chapter.chapterTitle)
                        stmt.bindDouble(5, chapter.chapterNumber)
                        stmt.bindInt(6, chapter.sortOrder)
                        stmt.bindText(7, encodedUrls)
                        stmt.bindInt(8, pageCount)
                        stmt.bindLong(9, chapter.updatedAtMs)
                        stmt.step()
                        stmt.reset()
                        stmt.clearBindings()
                    }
                }
            }

            val incomingIds = chapters.mapTo(HashSet(chapters.size)) { it.chapterId }
            val removedChapterIds = buildList {
                conn.prepare(LIST_PRUNABLE_CHAPTER_IDS_SQL).use { stmt ->
                    stmt.bindText(1, manga.sourceId)
                    stmt.bindText(2, manga.mangaId)
                    while (stmt.step()) {
                        val chapterId = stmt.getText(0)
                        if (chapterId !in incomingIds) {
                            add(chapterId)
                        }
                    }
                }
            }

            if (removedChapterIds.isEmpty()) {
                return@inTransaction SeriesSyncResult(
                    removedChapterIds = emptyList(),
                    removedDiskKeys = emptyList(),
                    removedLocalRelPaths = emptyList(),
                )
            }

            val removedDiskKeys = mutableListOf<String>()
            val removedLocalRelPaths = mutableListOf<String>()
            conn.prepare(LIST_AUTO_CHAPTER_IMAGE_KEYS_SQL).use { listStmt ->
                for (chapterId in removedChapterIds) {
                    listStmt.bindText(1, manga.sourceId)
                    listStmt.bindText(2, manga.mangaId)
                    listStmt.bindText(3, chapterId)
                    while (listStmt.step()) {
                        removedDiskKeys += listStmt.getText(0)
                        if (!listStmt.isNull(1)) {
                            removedLocalRelPaths += listStmt.getText(1)
                        }
                    }
                    listStmt.reset()
                    listStmt.clearBindings()
                }
            }

            conn.prepare(DELETE_AUTO_CHAPTER_IMAGES_SQL).use { delImgStmt ->
                for (chapterId in removedChapterIds) {
                    delImgStmt.bindText(1, manga.sourceId)
                    delImgStmt.bindText(2, manga.mangaId)
                    delImgStmt.bindText(3, chapterId)
                    delImgStmt.step()
                    delImgStmt.reset()
                    delImgStmt.clearBindings()
                }
            }

            conn.prepare(DELETE_CHAPTER_MANIFEST_SQL).use { delChapStmt ->
                for (chapterId in removedChapterIds) {
                    delChapStmt.bindText(1, manga.sourceId)
                    delChapStmt.bindText(2, manga.mangaId)
                    delChapStmt.bindText(3, chapterId)
                    delChapStmt.step()
                    delChapStmt.reset()
                    delChapStmt.clearBindings()
                }
            }

            SeriesSyncResult(
                removedChapterIds = removedChapterIds,
                removedDiskKeys = removedDiskKeys,
                removedLocalRelPaths = removedLocalRelPaths,
            )
        }
    }

    override suspend fun listChaptersForManga(sourceId: String, mangaId: String): List<ChapterManifestRecord> =
        withReadConnection { conn ->
            buildList {
                conn.prepare(LIST_CHAPTERS_FOR_MANGA_SQL).use { stmt ->
                    stmt.bindText(1, sourceId)
                    stmt.bindText(2, mangaId)
                    while (stmt.step()) {
                        add(readChapterManifest(stmt))
                    }
                }
            }
        }

    override suspend fun getChapterManifest(sourceId: String, chapterId: String): ChapterManifestRecord? =
        withReadConnection { conn ->
            conn.prepare(GET_CHAPTER_MANIFEST_BY_ID_SQL).use { stmt ->
                stmt.bindText(1, sourceId)
                stmt.bindText(2, chapterId)
                if (stmt.step()) readChapterManifest(stmt) else null
            }
        }

    override suspend fun syncChapterPages(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        chapterTitle: String,
        chapterNumber: Double,
        pageUrls: List<String>,
        updatedAtMs: Long,
    ): ChapterUrlDiff = withContext(dbDispatcher) {
        val conn = ensureConnection()
        inTransaction(conn) {
            val existingSortOrder = conn.prepare(GET_CHAPTER_SORT_ORDER_SQL).use { stmt ->
                stmt.bindText(1, sourceId)
                stmt.bindText(2, chapterId)
                if (stmt.step()) stmt.getInt(0) else 0
            }

            conn.prepare(UPSERT_CHAPTER_PAGES_SQL).use { stmt ->
                stmt.bindText(1, sourceId)
                stmt.bindText(2, mangaId)
                stmt.bindText(3, chapterId)
                stmt.bindText(4, chapterTitle)
                stmt.bindDouble(5, chapterNumber)
                stmt.bindInt(6, existingSortOrder)
                stmt.bindText(7, encodeStringList(pageUrls))
                stmt.bindInt(8, pageUrls.size)
                stmt.bindLong(9, updatedAtMs)
                stmt.step()
            }

            val removedOrChangedDiskKeys = mutableListOf<String>()
            val removedLocalRelPaths = mutableListOf<String>()
            conn.prepare(LIST_CHAPTER_PAGE_IMAGES_SQL).use { stmt ->
                stmt.bindText(1, sourceId)
                stmt.bindText(2, mangaId)
                stmt.bindText(3, chapterId)
                while (stmt.step()) {
                    val diskKey = stmt.getText(0)
                    val pageIndex = stmt.getInt(1)
                    val url = stmt.getText(2)
                    val localRelPath = if (stmt.isNull(3)) null else stmt.getText(3)
                    if (pageIndex < 0 || pageIndex >= pageUrls.size || url != pageUrls[pageIndex]) {
                        removedOrChangedDiskKeys += diskKey
                        if (localRelPath != null) {
                            removedLocalRelPaths += localRelPath
                        }
                    }
                }
            }

            if (removedOrChangedDiskKeys.isNotEmpty()) {
                conn.prepare(DELETE_CACHED_IMAGE_BY_KEY_SQL).use { stmt ->
                    for (diskKey in removedOrChangedDiskKeys) {
                        stmt.bindText(1, diskKey)
                        stmt.step()
                        stmt.reset()
                        stmt.clearBindings()
                    }
                }
            }

            ChapterUrlDiff(
                chapterId = chapterId,
                removedOrChangedDiskKeys = removedOrChangedDiskKeys,
                removedLocalRelPaths = removedLocalRelPaths,
            )
        }
    }

    override suspend fun upsertCachedImage(record: CachedImageRecord): Unit = withContext(dbDispatcher) {
        val conn = ensureConnection()
        conn.prepare(UPSERT_CACHED_IMAGE_SQL).use { stmt ->
            bindCachedImage(stmt, record)
            stmt.step()
        }
    }

    override suspend fun upsertCachedImages(records: List<CachedImageRecord>): Unit = withContext(dbDispatcher) {
        if (records.isEmpty()) return@withContext
        val conn = ensureConnection()
        inTransaction(conn) {
            conn.prepare(UPSERT_CACHED_IMAGE_SQL).use { stmt ->
                for (record in records) {
                    bindCachedImage(stmt, record)
                    stmt.step()
                    stmt.reset()
                    stmt.clearBindings()
                }
            }
        }
    }

    override suspend fun listAllCachedImages(): List<CachedImageRecord> = withReadConnection { conn ->
        buildList {
            conn.prepare(LIST_ALL_CACHED_IMAGES_SQL).use { stmt ->
                while (stmt.step()) {
                    add(readCachedImage(stmt))
                }
            }
        }
    }

    override suspend fun listCachedImagesForChapter(
        sourceId: String,
        mangaId: String,
        chapterId: String,
    ): List<CachedImageRecord> = withReadConnection { conn ->
        buildList {
            conn.prepare(LIST_CACHED_IMAGES_FOR_CHAPTER_SQL).use { stmt ->
                stmt.bindText(1, sourceId)
                stmt.bindText(2, mangaId)
                stmt.bindText(3, chapterId)
                while (stmt.step()) {
                    add(readCachedImage(stmt))
                }
            }
        }
    }

    override suspend fun listAllMangaManifests(): List<MangaManifestRecord> = withReadConnection { conn ->
        buildList {
            conn.prepare(LIST_ALL_MANGA_MANIFESTS_SQL).use { stmt ->
                while (stmt.step()) {
                    add(readMangaManifest(stmt))
                }
            }
        }
    }

    override suspend fun listAllChapterManifests(): List<ChapterManifestRecord> = withReadConnection { conn ->
        buildList {
            conn.prepare(LIST_ALL_CHAPTER_MANIFESTS_SQL).use { stmt ->
                while (stmt.step()) {
                    add(readChapterManifest(stmt))
                }
            }
        }
    }

    override suspend fun listAutoCachedImagesFifo(limit: Int): List<CachedImageRecord> = withReadConnection { conn ->
        buildList {
            conn.prepare(LIST_AUTO_CACHED_IMAGES_FIFO_SQL).use { stmt ->
                stmt.bindInt(1, limit.coerceAtLeast(1))
                while (stmt.step()) {
                    add(readCachedImage(stmt))
                }
            }
        }
    }

    override suspend fun deleteCachedImageByKey(diskKey: String): Unit = withContext(dbDispatcher) {
        val conn = ensureConnection()
        conn.prepare(DELETE_CACHED_IMAGE_BY_KEY_SQL).use { stmt ->
            stmt.bindText(1, diskKey)
            stmt.step()
        }
    }

    override suspend fun deleteCachedImagesByKeys(diskKeys: List<String>): Unit = withContext(dbDispatcher) {
        if (diskKeys.isEmpty()) return@withContext
        val conn = ensureConnection()
        inTransaction(conn) {
            conn.prepare(DELETE_CACHED_IMAGE_BY_KEY_SQL).use { stmt ->
                for (diskKey in diskKeys) {
                    stmt.bindText(1, diskKey)
                    stmt.step()
                    stmt.reset()
                    stmt.clearBindings()
                }
            }
        }
    }

    override suspend fun deleteCachedChapterImages(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        includeLocal: Boolean,
    ): Unit = withContext(dbDispatcher) {
        val conn = ensureConnection()
        val sql = if (includeLocal) DELETE_ALL_CHAPTER_IMAGES_SQL else DELETE_AUTO_CHAPTER_IMAGES_SQL
        conn.prepare(sql).use { stmt ->
            stmt.bindText(1, sourceId)
            stmt.bindText(2, mangaId)
            stmt.bindText(3, chapterId)
            stmt.step()
        }
    }

    override suspend fun deleteCachedSeriesImages(
        sourceId: String,
        mangaId: String,
        includeLocal: Boolean,
    ): Unit = withContext(dbDispatcher) {
        val conn = ensureConnection()
        val sql = if (includeLocal) DELETE_ALL_SERIES_IMAGES_SQL else DELETE_AUTO_SERIES_IMAGES_SQL
        conn.prepare(sql).use { stmt ->
            stmt.bindText(1, sourceId)
            stmt.bindText(2, mangaId)
            stmt.step()
        }
    }

    override suspend fun deleteCachedImagesByCategory(category: String, includeLocal: Boolean): Unit =
        withContext(dbDispatcher) {
            val conn = ensureConnection()
            val sql = if (includeLocal) DELETE_ALL_CATEGORY_IMAGES_SQL else DELETE_AUTO_CATEGORY_IMAGES_SQL
            conn.prepare(sql).use { stmt ->
                stmt.bindText(1, category)
                stmt.step()
            }
        }

    override suspend fun clearAutoCachedImages(): Unit = withContext(dbDispatcher) {
        val conn = ensureConnection()
        conn.execSQL(CLEAR_AUTO_CACHED_IMAGES_SQL)
    }

    override suspend fun clearLocalCachedImages(): Unit = withContext(dbDispatcher) {
        val conn = ensureConnection()
        conn.execSQL(CLEAR_LOCAL_CACHED_IMAGES_SQL)
    }

    override suspend fun clearAllCachedImages(): Unit = withContext(dbDispatcher) {
        val conn = ensureConnection()
        conn.execSQL(CLEAR_ALL_CACHED_IMAGES_SQL)
    }

    override suspend fun cachedImageByteTotals(): CachedImageByteTotals = withReadConnection { conn ->
        conn.prepare(CACHED_IMAGE_BYTE_TOTALS_SQL).use { stmt ->
            if (!stmt.step()) {
                CachedImageByteTotals(0L, 0L, 0L)
            } else {
                CachedImageByteTotals(
                    localBytes = stmt.getLong(0),
                    autoBytes = stmt.getLong(1),
                    metadataBytes = stmt.getLong(2),
                )
            }
        }
    }

    override suspend fun listAllHistoryEntries(): List<HistoryCheckpoint> = withReadConnection { conn ->
        buildList {
            conn.prepare(LIST_ALL_HISTORY_SQL).use { stmt ->
                while (stmt.step()) {
                    add(readRow(stmt))
                }
            }
        }
    }

    override suspend fun pruneDanglingManifests(): DanglingPruneResult = withContext(dbDispatcher) {
        val conn = ensureConnection()
        inTransaction(conn) {
            pruneDanglingManifestsLocked(conn)
        }
    }

    override suspend fun close() {
        closed = true
        withTimeoutOrNull(2000L) {
            withContext(readDispatcher) {
                runCatching { readConnection?.close() }
                readConnection = null
                listRecentStatement = null
            }
        }
        withTimeoutOrNull(2000L) {
            withContext(dbDispatcher) {
                runCatching { connection?.close() }
                connection = null
                upsertStatement = null
            }
        }
    }

    /** Drops the write connection so the next access reopens it; retried after a statement throws. */
    private fun resetWriteConnection() {
        upsertStatement = null
        runCatching { connection?.close() }
        connection = null
    }

    /** Drops the read connection so the next access reopens it; retried after a statement throws. */
    private fun resetReadConnection() {
        listRecentStatement = null
        runCatching { readConnection?.close() }
        readConnection = null
    }

    private inline fun <T> retryOnce(onRetry: () -> Unit, block: () -> T): T {
        return try {
            block()
        } catch (t: Exception) {
            onRetry()
            block()
        }
    }

    private fun ensureConnection(): SQLiteConnection {
        check(!closed) { "ReadingHistory has been closed" }
        connection?.let { return it }
        val conn = driver.open(dbPath)
        try {
            conn.execSQL("PRAGMA journal_mode = WAL")
            conn.execSQL("PRAGMA synchronous = NORMAL")
            conn.execSQL("PRAGMA temp_store = MEMORY")
            conn.execSQL("PRAGMA busy_timeout = 5000")
            conn.execSQL("PRAGMA foreign_keys = OFF")
            val version = conn.prepare("PRAGMA user_version").use { stmt ->
                if (stmt.step()) stmt.getInt(0) else 0
            }
            if (version < 5) {
                inTransaction(conn) {
                    if (version < 4) {
                        if (version < 3) {
                            if (version < 1) {
                                conn.execSQL(CREATE_TABLE_SQL)
                                conn.execSQL(CREATE_INDEX_UPDATED_SQL)
                                conn.execSQL(CREATE_INDEX_MANGA_SQL)
                            } else if (version < 2) {
                                conn.execSQL(ALTER_ADD_COVER_SQL)
                            }
                            conn.execSQL(CREATE_MANGA_MANIFEST_SQL)
                            conn.execSQL(CREATE_CHAPTER_MANIFEST_SQL)
                            conn.execSQL(CREATE_INDEX_CHAPTER_MANGA_ORDER_SQL)
                            conn.execSQL(CREATE_INDEX_CHAPTER_ID_SQL)
                            conn.execSQL(CREATE_CACHED_IMAGE_INDEX_SQL)
                            conn.execSQL(CREATE_INDEX_CACHED_IMAGES_SERIES_SQL)
                            conn.execSQL(CREATE_INDEX_CACHED_IMAGES_FIFO_SQL)
                            conn.execSQL(CREATE_INDEX_CACHED_IMAGES_CAT_SQL)
                        } else {
                            conn.execSQL(ALTER_MANGA_MANIFEST_ADD_AUTHORS_SQL)
                            conn.execSQL(ALTER_MANGA_MANIFEST_ADD_STATUS_SQL)
                            conn.execSQL(ALTER_MANGA_MANIFEST_ADD_GENRES_SQL)
                        }
                    }
                    if (version in 1..4) {
                        conn.execSQL(ALTER_ADD_CHAPTER_NUMBER_SQL)
                        conn.execSQL(ALTER_ADD_CHAPTER_TOTAL_SQL)
                        conn.execSQL(ALTER_ADD_CHAPTERS_SYNCED_AT_SQL)
                    }
                    conn.execSQL("PRAGMA user_version = 5")
                }
            }
            if (version < 6) {
                inTransaction(conn) {
                    val latestTableExists = conn.prepare(
                        "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'reading_latest'",
                    ).use { it.step() }
                    conn.execSQL("DROP TRIGGER IF EXISTS trg_reading_latest_upd")
                    if (latestTableExists) {
                        conn.execSQL(CREATE_READING_LATEST_UPDATE_TRIGGER_SQL)
                    }
                    conn.execSQL("PRAGMA user_version = 6")
                }
            }
            // Version 6 shipped the update-only trigger, so an installation already at 6 has to be
            // repaired here: drop both latest triggers and recreate them, now including the demote
            // trigger that heals a stale `reading_latest` row.
            if (version < 7) {
                inTransaction(conn) {
                    val latestTableExists = conn.prepare(
                        "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'reading_latest'",
                    ).use { it.step() }
                    conn.execSQL("DROP TRIGGER IF EXISTS trg_reading_latest_upd")
                    conn.execSQL("DROP TRIGGER IF EXISTS trg_reading_latest_demote")
                    if (latestTableExists) {
                        conn.execSQL(CREATE_READING_LATEST_UPDATE_TRIGGER_SQL)
                        conn.execSQL(CREATE_READING_LATEST_DEMOTE_TRIGGER_SQL)
                    }
                    conn.execSQL("PRAGMA user_version = 7")
                }
            }
            migrateReadingLatest(conn)
            connection = conn
            schemaReady = true
            return conn
        } catch (t: Throwable) {
            runCatching { conn.close() }
            throw t
        }
    }

    private suspend fun <T> withReadConnection(block: (SQLiteConnection) -> T): T {
        if (dbPath == ":memory:" || dbPath.startsWith("file::memory:")) {
            return withContext(dbDispatcher) {
                retryOnce({
                    resetWriteConnection()
                    listRecentStatement = null
                }) { block(ensureConnection()) }
            }
        }
        if (!schemaReady) {
            withContext(dbDispatcher) { ensureConnection() }
        }
        return withContext(readDispatcher) {
            retryOnce({ resetReadConnection() }) { block(ensureReadConnection()) }
        }
    }

    private fun ensureReadConnection(): SQLiteConnection {
        check(!closed) { "ReadingHistory has been closed" }
        readConnection?.let { return it }
        val conn = driver.open(dbPath)
        try {
            conn.execSQL("PRAGMA query_only = ON")
            conn.execSQL("PRAGMA temp_store = MEMORY")
            conn.execSQL("PRAGMA busy_timeout = 5000")
            readConnection = conn
            return conn
        } catch (t: Throwable) {
            runCatching { conn.close() }
            throw t
        }
    }

    /**
     * Maintains `reading_latest` (one latest chapter per manga) so [LIST_RECENT_SQL] can order by a
     * materialised timestamp and stop at LIMIT/OFFSET instead of ranking the whole history table.
     * Populated once when the table is first created; kept current by triggers on `reading_history`.
     */
    private fun migrateReadingLatest(conn: SQLiteConnection) {
        inTransaction(conn) {
            val existing = conn.prepare(
                "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'reading_latest'",
            ).use { it.step() }
            conn.execSQL(CREATE_READING_LATEST_SQL)
            conn.execSQL(CREATE_INDEX_READING_LATEST_SQL)
            if (!existing) conn.execSQL(POPULATE_READING_LATEST_SQL)
            conn.execSQL(CREATE_READING_LATEST_INSERT_TRIGGER_SQL)
            conn.execSQL(CREATE_READING_LATEST_UPDATE_TRIGGER_SQL)
            conn.execSQL(CREATE_READING_LATEST_DEMOTE_TRIGGER_SQL)
            conn.execSQL(CREATE_READING_LATEST_DELETE_TRIGGER_SQL)
        }
    }

    private fun readRow(stmt: androidx.sqlite.SQLiteStatement): HistoryCheckpoint {
        val pageCount = stmt.getInt(6).coerceAtLeast(1)
        val pageIndex = stmt.getInt(5).coerceIn(0, pageCount - 1)
        val rawFraction = stmt.getDouble(7).toFloat()
        val safeFraction = if (rawFraction.isFinite()) rawFraction.coerceIn(0f, 0.9999f) else 0f
        return HistoryCheckpoint(
            sourceId = stmt.getText(0),
            mangaId = stmt.getText(1),
            chapterId = stmt.getText(2),
            mangaTitle = stmt.getText(3),
            chapterTitle = stmt.getText(4),
            pageIndex = pageIndex,
            pageCount = pageCount,
            offsetFraction = safeFraction,
            completed = stmt.getInt(8) != 0,
            updatedAtMs = stmt.getLong(9),
            coverUrl = stmt.getText(10),
            chapterNumber = if (stmt.isNull(11)) null else stmt.getDouble(11),
            chapterTotal = if (stmt.isNull(12)) null else stmt.getInt(12),
            chaptersSyncedAtMs = stmt.getLong(13),
        )
    }
    private inline fun <T> inTransaction(conn: SQLiteConnection, block: () -> T): T {
        conn.execSQL("BEGIN IMMEDIATE")
        return try {
            val result = block()
            conn.execSQL("COMMIT")
            result
        } catch (t: Throwable) {
            runCatching { conn.execSQL("ROLLBACK") }
            throw t
        }
    }

    private fun upsertMangaManifestLocked(conn: SQLiteConnection, record: MangaManifestRecord) {
        conn.prepare(UPSERT_MANGA_MANIFEST_SQL).use { stmt ->
            stmt.bindText(1, record.sourceId)
            stmt.bindText(2, record.mangaId)
            stmt.bindText(3, record.title)
            stmt.bindText(4, record.coverUrl)
            stmt.bindText(5, record.description)
            stmt.bindText(6, encodeStringList(record.authors))
            stmt.bindText(7, record.status)
            stmt.bindText(8, encodeStringList(record.genres))
            stmt.bindLong(9, record.updatedAtMs)
            stmt.step()
        }
    }

    private fun pruneDanglingManifestsLocked(conn: SQLiteConnection): DanglingPruneResult {
        conn.execSQL(PRUNE_CHAPTER_MANIFESTS_SQL)
        val prunedChapterRows = selectChanges(conn)
        conn.execSQL(PRUNE_MANGA_MANIFESTS_SQL)
        val prunedMangaRows = selectChanges(conn)
        return DanglingPruneResult(
            prunedImageRows = 0,
            prunedChapterRows = prunedChapterRows,
            prunedMangaRows = prunedMangaRows,
        )
    }

    private fun selectChanges(conn: SQLiteConnection): Int {
        return conn.prepare("SELECT changes()").use { stmt ->
            if (stmt.step()) stmt.getInt(0) else 0
        }
    }

    private fun readMangaManifest(stmt: androidx.sqlite.SQLiteStatement): MangaManifestRecord {
        return MangaManifestRecord(
            sourceId = stmt.getText(0),
            mangaId = stmt.getText(1),
            title = stmt.getText(2),
            coverUrl = stmt.getText(3),
            description = stmt.getText(4),
            authors = decodeStringList(stmt.getText(5)),
            status = stmt.getText(6),
            genres = decodeStringList(stmt.getText(7)),
            updatedAtMs = stmt.getLong(8),
        )
    }

    private fun readChapterManifest(stmt: androidx.sqlite.SQLiteStatement): ChapterManifestRecord {
        val pageUrls = decodeStringList(stmt.getText(6))
        val pageCount = stmt.getInt(7).coerceAtLeast(pageUrls.size)
        return ChapterManifestRecord(
            sourceId = stmt.getText(0),
            mangaId = stmt.getText(1),
            chapterId = stmt.getText(2),
            chapterTitle = stmt.getText(3),
            chapterNumber = stmt.getDouble(4),
            sortOrder = stmt.getInt(5),
            pageUrls = pageUrls,
            pageCount = pageCount,
            updatedAtMs = stmt.getLong(8),
        )
    }

    private fun bindCachedImage(stmt: androidx.sqlite.SQLiteStatement, record: CachedImageRecord) {
        stmt.bindText(1, record.diskKey)
        stmt.bindText(2, record.sourceId)
        stmt.bindText(3, record.mangaId)
        stmt.bindText(4, record.chapterId)
        stmt.bindInt(5, record.pageIndex)
        stmt.bindText(6, record.url)
        stmt.bindText(7, record.category)
        stmt.bindLong(8, record.bytes)
        stmt.bindInt(9, record.widthPx)
        stmt.bindInt(10, record.heightPx)
        stmt.bindInt(11, if (record.isLocal) 1 else 0)
        val relPath = record.localRelPath
        if (relPath == null) {
            stmt.bindNull(12)
        } else {
            stmt.bindText(12, relPath)
        }
        stmt.bindLong(13, record.cachedAtMs)
        stmt.bindText(14, record.label)
        stmt.bindText(15, record.subtitle)
    }

    private fun readCachedImage(stmt: androidx.sqlite.SQLiteStatement): CachedImageRecord {
        return CachedImageRecord(
            diskKey = stmt.getText(0),
            sourceId = stmt.getText(1),
            mangaId = stmt.getText(2),
            chapterId = stmt.getText(3),
            pageIndex = stmt.getInt(4),
            url = stmt.getText(5),
            category = stmt.getText(6),
            bytes = stmt.getLong(7),
            widthPx = stmt.getInt(8),
            heightPx = stmt.getInt(9),
            isLocal = stmt.getInt(10) != 0,
            localRelPath = if (stmt.isNull(11)) null else stmt.getText(11),
            cachedAtMs = stmt.getLong(12),
            label = stmt.getText(13),
            subtitle = stmt.getText(14),
        )
    }

    private fun encodeStringList(values: List<String>): String {
        if (values.isEmpty()) return "[]"
        return json.encodeToString(stringListSerializer, values)
    }

    private fun decodeStringList(raw: String): List<String> {
        if (raw.isBlank() || raw == "[]") return emptyList()
        return runCatching { json.decodeFromString(stringListSerializer, raw) }.getOrDefault(emptyList())
    }

    private companion object {
        private val UPSERT_SQL = """
            INSERT INTO reading_history (
                source_id, manga_id, chapter_id, manga_title, chapter_title,
                page_index, page_count, offset_fraction, completed, updated_at_ms, cover_url,
                chapter_number, chapter_total, chapters_synced_at_ms
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(source_id, manga_id, chapter_id) DO UPDATE SET
                manga_title = excluded.manga_title,
                chapter_title = excluded.chapter_title,
                page_index = excluded.page_index,
                page_count = excluded.page_count,
                offset_fraction = excluded.offset_fraction,
                completed = excluded.completed,
                updated_at_ms = excluded.updated_at_ms,
                cover_url = CASE
                    WHEN excluded.cover_url != '' THEN excluded.cover_url
                    ELSE reading_history.cover_url
                END,
                chapter_number = COALESCE(excluded.chapter_number, reading_history.chapter_number),
                chapter_total = CASE
                    WHEN excluded.chapter_total IS NOT NULL
                         AND excluded.chapters_synced_at_ms >= reading_history.chapters_synced_at_ms
                    THEN excluded.chapter_total
                    ELSE reading_history.chapter_total
                END,
                chapters_synced_at_ms = MAX(reading_history.chapters_synced_at_ms, excluded.chapters_synced_at_ms)
        """.trimIndent()

        private val LIST_RECENT_SQL = """
            SELECT rh.source_id, rh.manga_id, rh.chapter_id, rh.manga_title, rh.chapter_title,
                   rh.page_index, rh.page_count, rh.offset_fraction, rh.completed, rh.updated_at_ms,
                   rh.cover_url, rh.chapter_number, rh.chapter_total, rh.chapters_synced_at_ms
            FROM reading_latest l
            JOIN reading_history rh
              ON rh.source_id = l.source_id
             AND rh.manga_id = l.manga_id
             AND rh.chapter_id = l.chapter_id
            ORDER BY l.updated_at_ms DESC, l.source_id ASC, l.manga_id ASC, l.chapter_id ASC
            LIMIT ? OFFSET ?
        """.trimIndent()

        private val LATEST_GLOBAL_SQL = """
            SELECT source_id, manga_id, chapter_id, manga_title, chapter_title,
                   page_index, page_count, offset_fraction, completed, updated_at_ms, cover_url,
                   chapter_number, chapter_total, chapters_synced_at_ms
            FROM reading_history
            ORDER BY updated_at_ms DESC, source_id ASC, manga_id ASC, chapter_id ASC
            LIMIT 1
        """.trimIndent()

        private val LATEST_FOR_MANGA_SQL = """
            SELECT source_id, manga_id, chapter_id, manga_title, chapter_title,
                   page_index, page_count, offset_fraction, completed, updated_at_ms, cover_url,
                   chapter_number, chapter_total, chapters_synced_at_ms
            FROM reading_history
            WHERE source_id = ? AND manga_id = ?
            ORDER BY updated_at_ms DESC, chapter_id ASC
            LIMIT 1
        """.trimIndent()

        private val ENTRIES_FOR_MANGA_SQL = """
            SELECT source_id, manga_id, chapter_id, manga_title, chapter_title,
                   page_index, page_count, offset_fraction, completed, updated_at_ms, cover_url,
                   chapter_number, chapter_total, chapters_synced_at_ms
            FROM reading_history
            WHERE source_id = ? AND manga_id = ?
        """.trimIndent()

        private const val CLEAR_ALL_SQL = "DELETE FROM reading_history"
        private const val DELETE_ENTRY_SQL =
            "DELETE FROM reading_history WHERE source_id = ? AND manga_id = ? AND chapter_id = ?"
        private const val DELETE_MANGA_SQL =
            "DELETE FROM reading_history WHERE source_id = ? AND manga_id = ?"
        private val MARK_CHAPTER_READ_SQL = """
            INSERT INTO reading_history (
                source_id, manga_id, chapter_id, manga_title, chapter_title,
                page_index, page_count, offset_fraction, completed, updated_at_ms, cover_url,
                chapter_number, chapter_total, chapters_synced_at_ms
            ) VALUES (?, ?, ?, ?, ?, 0, 1, 0.0, 1, 0, ?, ?, ?, ?)
            ON CONFLICT(source_id, manga_id, chapter_id) DO UPDATE SET
                completed = 1,
                chapter_title = excluded.chapter_title,
                manga_title = CASE
                    WHEN excluded.manga_title != '' THEN excluded.manga_title
                    ELSE reading_history.manga_title
                END,
                cover_url = CASE
                    WHEN excluded.cover_url != '' THEN excluded.cover_url
                    ELSE reading_history.cover_url
                END,
                chapter_number = COALESCE(excluded.chapter_number, reading_history.chapter_number),
                chapter_total = CASE
                    WHEN excluded.chapter_total IS NOT NULL
                         AND excluded.chapters_synced_at_ms >= reading_history.chapters_synced_at_ms
                    THEN excluded.chapter_total
                    ELSE reading_history.chapter_total
                END,
                chapters_synced_at_ms = MAX(reading_history.chapters_synced_at_ms, excluded.chapters_synced_at_ms)
        """.trimIndent()
        private const val MARK_CHAPTER_UNREAD_SQL =
            "DELETE FROM reading_history WHERE source_id = ? AND manga_id = ? AND chapter_id = ?"
        private val UPDATE_MANGA_META_SQL = """
            UPDATE reading_history SET
                chapter_total = CASE
                    WHEN ? IS NOT NULL AND ? >= chapters_synced_at_ms THEN ?
                    ELSE chapter_total
                END,
                chapters_synced_at_ms = MAX(chapters_synced_at_ms, ?),
                cover_url = CASE
                    WHEN ? != '' AND cover_url = '' THEN ?
                    ELSE cover_url
                END
            WHERE source_id = ? AND manga_id = ?
        """.trimIndent()
        private val UPDATE_CHAPTER_META_SQL = """
            UPDATE reading_history SET
                chapter_title = CASE
                    WHEN ? != '' THEN ?
                    ELSE chapter_title
                END,
                chapter_number = COALESCE(?, chapter_number)
            WHERE source_id = ? AND manga_id = ? AND chapter_id = ?
        """.trimIndent()

        private val CREATE_TABLE_SQL = """
            CREATE TABLE IF NOT EXISTS reading_history (
                source_id TEXT NOT NULL,
                manga_id TEXT NOT NULL,
                chapter_id TEXT NOT NULL,
                manga_title TEXT NOT NULL,
                chapter_title TEXT NOT NULL,
                page_index INTEGER NOT NULL,
                page_count INTEGER NOT NULL,
                offset_fraction REAL NOT NULL,
                completed INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL,
                cover_url TEXT NOT NULL DEFAULT '',
                chapter_number REAL,
                chapter_total INTEGER,
                chapters_synced_at_ms INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (source_id, manga_id, chapter_id)
            )
        """.trimIndent()

        private const val CREATE_INDEX_UPDATED_SQL =
            "CREATE INDEX IF NOT EXISTS idx_history_updated ON reading_history(updated_at_ms DESC)"
        private const val CREATE_INDEX_MANGA_SQL =
            "CREATE INDEX IF NOT EXISTS idx_history_manga_updated ON reading_history(source_id, manga_id, updated_at_ms DESC)"

        private val CREATE_READING_LATEST_SQL = """
            CREATE TABLE IF NOT EXISTS reading_latest (
                source_id TEXT NOT NULL,
                manga_id TEXT NOT NULL,
                chapter_id TEXT NOT NULL,
                updated_at_ms INTEGER NOT NULL,
                PRIMARY KEY (source_id, manga_id)
            )
        """.trimIndent()
        private const val CREATE_INDEX_READING_LATEST_SQL =
            "CREATE INDEX IF NOT EXISTS idx_reading_latest_order ON reading_latest(updated_at_ms DESC, source_id ASC, manga_id ASC, chapter_id ASC)"
        private val POPULATE_READING_LATEST_SQL = """
            INSERT INTO reading_latest (source_id, manga_id, chapter_id, updated_at_ms)
            SELECT source_id, manga_id, chapter_id, updated_at_ms FROM (
                SELECT source_id, manga_id, chapter_id, updated_at_ms,
                       ROW_NUMBER() OVER (
                           PARTITION BY source_id, manga_id
                           ORDER BY updated_at_ms DESC, chapter_id ASC
                       ) AS rn
                FROM reading_history
            )
            WHERE rn = 1
        """.trimIndent()
        private val CREATE_READING_LATEST_INSERT_TRIGGER_SQL = """
            CREATE TRIGGER IF NOT EXISTS trg_reading_latest_ins
            AFTER INSERT ON reading_history BEGIN
                INSERT INTO reading_latest (source_id, manga_id, chapter_id, updated_at_ms)
                VALUES (NEW.source_id, NEW.manga_id, NEW.chapter_id, NEW.updated_at_ms)
                ON CONFLICT(source_id, manga_id) DO UPDATE SET
                    chapter_id = excluded.chapter_id,
                    updated_at_ms = excluded.updated_at_ms
                WHERE excluded.updated_at_ms > reading_latest.updated_at_ms
                   OR (excluded.updated_at_ms = reading_latest.updated_at_ms
                       AND excluded.chapter_id < reading_latest.chapter_id);
            END
        """.trimIndent()
        private val CREATE_READING_LATEST_UPDATE_TRIGGER_SQL = """
            CREATE TRIGGER IF NOT EXISTS trg_reading_latest_upd
            AFTER UPDATE OF updated_at_ms ON reading_history BEGIN
                INSERT INTO reading_latest (source_id, manga_id, chapter_id, updated_at_ms)
                VALUES (NEW.source_id, NEW.manga_id, NEW.chapter_id, NEW.updated_at_ms)
                ON CONFLICT(source_id, manga_id) DO UPDATE SET
                    chapter_id = excluded.chapter_id,
                    updated_at_ms = excluded.updated_at_ms
                WHERE excluded.updated_at_ms > reading_latest.updated_at_ms
                    OR (excluded.updated_at_ms = reading_latest.updated_at_ms
                        AND excluded.chapter_id < reading_latest.chapter_id);
            END
        """.trimIndent()

        // Repairs the single-row upsert above when the row materialised in `reading_latest` moves
        // its `updated_at_ms` DOWNWARD: the fast trigger's `DO UPDATE ... WHERE` is then false for
        // that row, so without this the stale (chapter_id, updated_at_ms) pair would survive.
        // The trigger-level WHEN makes this free in the common case. Firing order between the two
        // triggers cannot corrupt the result: if this one runs first it recomputes, after which the
        // fast trigger's WHERE is false for the lowered row; if the fast one runs first it writes
        // nothing, and this one then recomputes.
        private val CREATE_READING_LATEST_DEMOTE_TRIGGER_SQL = """
            CREATE TRIGGER IF NOT EXISTS trg_reading_latest_demote
            AFTER UPDATE OF updated_at_ms ON reading_history
            WHEN EXISTS (
                SELECT 1 FROM reading_latest l
                 WHERE l.source_id = OLD.source_id
                   AND l.manga_id = OLD.manga_id
                   AND l.chapter_id = OLD.chapter_id
                   AND l.updated_at_ms > NEW.updated_at_ms
            )
            BEGIN
                DELETE FROM reading_latest WHERE source_id = OLD.source_id AND manga_id = OLD.manga_id;
                INSERT INTO reading_latest (source_id, manga_id, chapter_id, updated_at_ms)
                SELECT source_id, manga_id, chapter_id, updated_at_ms FROM (
                    SELECT source_id, manga_id, chapter_id, updated_at_ms,
                           ROW_NUMBER() OVER (
                               PARTITION BY source_id, manga_id
                               ORDER BY updated_at_ms DESC, chapter_id ASC
                           ) AS rn
                    FROM reading_history
                    WHERE source_id = OLD.source_id AND manga_id = OLD.manga_id
                ) WHERE rn = 1;
            END
        """.trimIndent()
        private val CREATE_READING_LATEST_DELETE_TRIGGER_SQL = """
            CREATE TRIGGER IF NOT EXISTS trg_reading_latest_del
            AFTER DELETE ON reading_history BEGIN
                DELETE FROM reading_latest WHERE source_id = OLD.source_id AND manga_id = OLD.manga_id;
                INSERT INTO reading_latest (source_id, manga_id, chapter_id, updated_at_ms)
                SELECT source_id, manga_id, chapter_id, updated_at_ms FROM (
                    SELECT source_id, manga_id, chapter_id, updated_at_ms,
                           ROW_NUMBER() OVER (
                               PARTITION BY source_id, manga_id
                               ORDER BY updated_at_ms DESC, chapter_id ASC
                           ) AS rn
                    FROM reading_history
                    WHERE source_id = OLD.source_id AND manga_id = OLD.manga_id
                )
                WHERE rn = 1;
            END
        """.trimIndent()
        private const val ALTER_ADD_COVER_SQL =
            "ALTER TABLE reading_history ADD COLUMN cover_url TEXT NOT NULL DEFAULT ''"
        private const val ALTER_ADD_CHAPTER_NUMBER_SQL =
            "ALTER TABLE reading_history ADD COLUMN chapter_number REAL"
        private const val ALTER_ADD_CHAPTER_TOTAL_SQL =
            "ALTER TABLE reading_history ADD COLUMN chapter_total INTEGER"
        private const val ALTER_ADD_CHAPTERS_SYNCED_AT_SQL =
            "ALTER TABLE reading_history ADD COLUMN chapters_synced_at_ms INTEGER NOT NULL DEFAULT 0"
        private const val ALTER_MANGA_MANIFEST_ADD_AUTHORS_SQL =
            "ALTER TABLE manga_manifest ADD COLUMN authors_json TEXT NOT NULL DEFAULT '[]'"
        private const val ALTER_MANGA_MANIFEST_ADD_STATUS_SQL =
            "ALTER TABLE manga_manifest ADD COLUMN status TEXT NOT NULL DEFAULT ''"
        private const val ALTER_MANGA_MANIFEST_ADD_GENRES_SQL =
            "ALTER TABLE manga_manifest ADD COLUMN genres_json TEXT NOT NULL DEFAULT '[]'"
        private val json = Json
        private val stringListSerializer = ListSerializer(String.serializer())

        private val LIST_ALL_HISTORY_SQL = """
            SELECT source_id, manga_id, chapter_id, manga_title, chapter_title,
                   page_index, page_count, offset_fraction, completed, updated_at_ms, cover_url,
                   chapter_number, chapter_total, chapters_synced_at_ms
            FROM reading_history
            ORDER BY updated_at_ms DESC, source_id ASC, manga_id ASC, chapter_id ASC
        """.trimIndent()

        private val CREATE_MANGA_MANIFEST_SQL = """
            CREATE TABLE IF NOT EXISTS manga_manifest (
                source_id TEXT NOT NULL,
                manga_id TEXT NOT NULL,
                title TEXT NOT NULL,
                cover_url TEXT NOT NULL,
                description TEXT NOT NULL DEFAULT '',
                authors_json TEXT NOT NULL DEFAULT '[]',
                status TEXT NOT NULL DEFAULT '',
                genres_json TEXT NOT NULL DEFAULT '[]',
                updated_at_ms INTEGER NOT NULL,
                PRIMARY KEY (source_id, manga_id)
            )
        """.trimIndent()

        private val CREATE_CHAPTER_MANIFEST_SQL = """
            CREATE TABLE IF NOT EXISTS chapter_manifest (
                source_id TEXT NOT NULL,
                manga_id TEXT NOT NULL,
                chapter_id TEXT NOT NULL,
                chapter_title TEXT NOT NULL,
                chapter_number REAL NOT NULL,
                sort_order INTEGER NOT NULL,
                page_urls_json TEXT NOT NULL,
                page_count INTEGER NOT NULL,
                updated_at_ms INTEGER NOT NULL,
                PRIMARY KEY (source_id, manga_id, chapter_id)
            )
        """.trimIndent()

        private const val CREATE_INDEX_CHAPTER_MANGA_ORDER_SQL =
            "CREATE INDEX IF NOT EXISTS idx_chapter_manifest_manga_order ON chapter_manifest(source_id, manga_id, sort_order ASC)"
        private const val CREATE_INDEX_CHAPTER_ID_SQL =
            "CREATE INDEX IF NOT EXISTS idx_chapter_manifest_chapter_id ON chapter_manifest(source_id, chapter_id)"

        private val CREATE_CACHED_IMAGE_INDEX_SQL = """
            CREATE TABLE IF NOT EXISTS cached_image_index (
                disk_key TEXT PRIMARY KEY,
                source_id TEXT NOT NULL,
                manga_id TEXT NOT NULL,
                chapter_id TEXT NOT NULL,
                page_index INTEGER NOT NULL,
                url TEXT NOT NULL,
                category TEXT NOT NULL,
                bytes INTEGER NOT NULL,
                width_px INTEGER NOT NULL,
                height_px INTEGER NOT NULL,
                is_local INTEGER NOT NULL,
                local_rel_path TEXT,
                cached_at_ms INTEGER NOT NULL,
                label TEXT NOT NULL DEFAULT '',
                subtitle TEXT NOT NULL DEFAULT ''
            )
        """.trimIndent()

        private const val CREATE_INDEX_CACHED_IMAGES_SERIES_SQL =
            "CREATE INDEX IF NOT EXISTS idx_cached_images_series ON cached_image_index(source_id, manga_id, chapter_id, page_index)"
        private const val CREATE_INDEX_CACHED_IMAGES_FIFO_SQL =
            "CREATE INDEX IF NOT EXISTS idx_cached_images_fifo ON cached_image_index(is_local, cached_at_ms ASC)"
        private const val CREATE_INDEX_CACHED_IMAGES_CAT_SQL =
            "CREATE INDEX IF NOT EXISTS idx_cached_images_cat ON cached_image_index(category)"

        private val UPSERT_MANGA_MANIFEST_SQL = """
            INSERT INTO manga_manifest (
                source_id, manga_id, title, cover_url, description, authors_json, status, genres_json, updated_at_ms
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(source_id, manga_id) DO UPDATE SET
                title = CASE WHEN excluded.title != '' THEN excluded.title ELSE manga_manifest.title END,
                cover_url = CASE WHEN excluded.cover_url != '' THEN excluded.cover_url ELSE manga_manifest.cover_url END,
                description = CASE WHEN excluded.description != '' THEN excluded.description ELSE manga_manifest.description END,
                authors_json = CASE WHEN excluded.authors_json != '[]' THEN excluded.authors_json ELSE manga_manifest.authors_json END,
                status = CASE WHEN excluded.status != '' THEN excluded.status ELSE manga_manifest.status END,
                genres_json = CASE WHEN excluded.genres_json != '[]' THEN excluded.genres_json ELSE manga_manifest.genres_json END,
                updated_at_ms = excluded.updated_at_ms
        """.trimIndent()

        private val GET_MANGA_MANIFEST_SQL = """
            SELECT source_id, manga_id, title, cover_url, description, authors_json, status, genres_json, updated_at_ms
            FROM manga_manifest
            WHERE source_id = ? AND manga_id = ?
        """.trimIndent()

        private val LIST_ALL_MANGA_MANIFESTS_SQL = """
            SELECT source_id, manga_id, title, cover_url, description, authors_json, status, genres_json, updated_at_ms
            FROM manga_manifest
            ORDER BY updated_at_ms DESC, source_id ASC, manga_id ASC
        """.trimIndent()

        private val UPSERT_CHAPTER_MANIFEST_SYNC_SQL = """
            INSERT INTO chapter_manifest (
                source_id, manga_id, chapter_id, chapter_title, chapter_number,
                sort_order, page_urls_json, page_count, updated_at_ms
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(source_id, manga_id, chapter_id) DO UPDATE SET
                chapter_title = excluded.chapter_title,
                chapter_number = excluded.chapter_number,
                sort_order = excluded.sort_order,
                page_urls_json = CASE
                    WHEN excluded.page_urls_json != '[]' THEN excluded.page_urls_json
                    WHEN chapter_manifest.page_urls_json != '[]' THEN chapter_manifest.page_urls_json
                    ELSE excluded.page_urls_json
                END,
                page_count = CASE
                    WHEN excluded.page_urls_json != '[]' THEN excluded.page_count
                    WHEN chapter_manifest.page_urls_json != '[]' THEN chapter_manifest.page_count
                    ELSE excluded.page_count
                END,
                updated_at_ms = excluded.updated_at_ms
        """.trimIndent()

        private val LIST_PRUNABLE_CHAPTER_IDS_SQL = """
            SELECT cm.chapter_id
            FROM chapter_manifest cm
            WHERE cm.source_id = ? AND cm.manga_id = ?
              AND NOT EXISTS (
                  SELECT 1 FROM reading_history rh
                  WHERE rh.source_id = cm.source_id
                    AND rh.manga_id = cm.manga_id
                    AND rh.chapter_id = cm.chapter_id
              )
              AND NOT EXISTS (
                  SELECT 1 FROM cached_image_index ci
                  WHERE ci.source_id = cm.source_id
                    AND ci.manga_id = cm.manga_id
                    AND ci.chapter_id = cm.chapter_id
                    AND ci.is_local = 1
              )
        """.trimIndent()

        private const val LIST_AUTO_CHAPTER_IMAGE_KEYS_SQL =
            "SELECT disk_key, local_rel_path FROM cached_image_index WHERE source_id = ? AND manga_id = ? AND chapter_id = ? AND is_local = 0"
        private const val DELETE_CHAPTER_MANIFEST_SQL =
            "DELETE FROM chapter_manifest WHERE source_id = ? AND manga_id = ? AND chapter_id = ?"

        private val LIST_CHAPTERS_FOR_MANGA_SQL = """
            SELECT source_id, manga_id, chapter_id, chapter_title, chapter_number,
                   sort_order, page_urls_json, page_count, updated_at_ms
            FROM chapter_manifest
            WHERE source_id = ? AND manga_id = ?
            ORDER BY sort_order ASC, chapter_id ASC
        """.trimIndent()

        private val GET_CHAPTER_MANIFEST_BY_ID_SQL = """
            SELECT source_id, manga_id, chapter_id, chapter_title, chapter_number,
                   sort_order, page_urls_json, page_count, updated_at_ms
            FROM chapter_manifest
            WHERE source_id = ? AND chapter_id = ?
            LIMIT 1
        """.trimIndent()

        private val LIST_ALL_CHAPTER_MANIFESTS_SQL = """
            SELECT source_id, manga_id, chapter_id, chapter_title, chapter_number,
                   sort_order, page_urls_json, page_count, updated_at_ms
            FROM chapter_manifest
            ORDER BY source_id ASC, manga_id ASC, sort_order ASC, chapter_id ASC
        """.trimIndent()

        private const val GET_CHAPTER_SORT_ORDER_SQL =
            "SELECT sort_order FROM chapter_manifest WHERE source_id = ? AND chapter_id = ? LIMIT 1"

        private val UPSERT_CHAPTER_PAGES_SQL = """
            INSERT INTO chapter_manifest (
                source_id, manga_id, chapter_id, chapter_title, chapter_number,
                sort_order, page_urls_json, page_count, updated_at_ms
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(source_id, manga_id, chapter_id) DO UPDATE SET
                chapter_title = CASE WHEN excluded.chapter_title != '' THEN excluded.chapter_title ELSE chapter_manifest.chapter_title END,
                chapter_number = excluded.chapter_number,
                page_urls_json = excluded.page_urls_json,
                page_count = excluded.page_count,
                updated_at_ms = excluded.updated_at_ms
        """.trimIndent()

        private const val LIST_CHAPTER_PAGE_IMAGES_SQL =
            "SELECT disk_key, page_index, url, local_rel_path FROM cached_image_index WHERE source_id = ? AND manga_id = ? AND chapter_id = ? AND category = 'PAGE'"

        private val UPSERT_CACHED_IMAGE_SQL = """
            INSERT INTO cached_image_index (
                disk_key, source_id, manga_id, chapter_id, page_index, url, category,
                bytes, width_px, height_px, is_local, local_rel_path, cached_at_ms, label, subtitle
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(disk_key) DO UPDATE SET
                source_id = excluded.source_id,
                manga_id = excluded.manga_id,
                chapter_id = excluded.chapter_id,
                page_index = excluded.page_index,
                url = excluded.url,
                category = excluded.category,
                bytes = excluded.bytes,
                width_px = excluded.width_px,
                height_px = excluded.height_px,
                is_local = excluded.is_local,
                local_rel_path = excluded.local_rel_path,
                cached_at_ms = CASE
                    WHEN excluded.is_local = 1 THEN excluded.cached_at_ms
                    WHEN cached_image_index.is_local = 1 THEN cached_image_index.cached_at_ms
                    ELSE excluded.cached_at_ms
                END,
                label = CASE
                    WHEN excluded.label != '' THEN excluded.label
                    ELSE cached_image_index.label
                END,
                subtitle = CASE
                    WHEN excluded.subtitle != '' THEN excluded.subtitle
                    ELSE cached_image_index.subtitle
                END
        """.trimIndent()

        private val LIST_ALL_CACHED_IMAGES_SQL = """
            SELECT disk_key, source_id, manga_id, chapter_id, page_index, url, category,
                   bytes, width_px, height_px, is_local, local_rel_path, cached_at_ms, label, subtitle
            FROM cached_image_index
            ORDER BY cached_at_ms DESC, disk_key ASC
        """.trimIndent()

        private val LIST_CACHED_IMAGES_FOR_CHAPTER_SQL = """
            SELECT disk_key, source_id, manga_id, chapter_id, page_index, url, category,
                   bytes, width_px, height_px, is_local, local_rel_path, cached_at_ms, label, subtitle
            FROM cached_image_index
            WHERE source_id = ? AND manga_id = ? AND chapter_id = ?
            ORDER BY page_index ASC, disk_key ASC
        """.trimIndent()

        private val LIST_AUTO_CACHED_IMAGES_FIFO_SQL = """
            SELECT disk_key, source_id, manga_id, chapter_id, page_index, url, category,
                   bytes, width_px, height_px, is_local, local_rel_path, cached_at_ms, label, subtitle
            FROM cached_image_index
            WHERE is_local = 0
            ORDER BY cached_at_ms ASC, disk_key ASC
            LIMIT ?
        """.trimIndent()

        private const val DELETE_CACHED_IMAGE_BY_KEY_SQL =
            "DELETE FROM cached_image_index WHERE disk_key = ?"
        private const val DELETE_ALL_CHAPTER_IMAGES_SQL =
            "DELETE FROM cached_image_index WHERE source_id = ? AND manga_id = ? AND chapter_id = ?"
        private const val DELETE_AUTO_CHAPTER_IMAGES_SQL =
            "DELETE FROM cached_image_index WHERE source_id = ? AND manga_id = ? AND chapter_id = ? AND is_local = 0"
        private const val DELETE_ALL_SERIES_IMAGES_SQL =
            "DELETE FROM cached_image_index WHERE source_id = ? AND manga_id = ?"
        private const val DELETE_AUTO_SERIES_IMAGES_SQL =
            "DELETE FROM cached_image_index WHERE source_id = ? AND manga_id = ? AND is_local = 0"
        private const val DELETE_ALL_CATEGORY_IMAGES_SQL =
            "DELETE FROM cached_image_index WHERE category = ?"
        private const val DELETE_AUTO_CATEGORY_IMAGES_SQL =
            "DELETE FROM cached_image_index WHERE category = ? AND is_local = 0"
        private const val CLEAR_AUTO_CACHED_IMAGES_SQL =
            "DELETE FROM cached_image_index WHERE is_local = 0"
        private const val CLEAR_LOCAL_CACHED_IMAGES_SQL =
            "DELETE FROM cached_image_index WHERE is_local = 1"
        private const val CLEAR_ALL_CACHED_IMAGES_SQL =
            "DELETE FROM cached_image_index"
        private val CACHED_IMAGE_BYTE_TOTALS_SQL = """
            SELECT
                COALESCE(SUM(CASE WHEN is_local != 0 THEN bytes ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN is_local = 0 AND category != 'METADATA' THEN bytes ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN is_local = 0 AND category = 'METADATA' THEN bytes ELSE 0 END), 0)
            FROM cached_image_index
        """.trimIndent()

        private val PRUNE_CHAPTER_MANIFESTS_SQL = """
            DELETE FROM chapter_manifest
            WHERE NOT EXISTS (
                SELECT 1 FROM reading_history rh
                WHERE rh.source_id = chapter_manifest.source_id
                  AND rh.manga_id = chapter_manifest.manga_id
                  AND rh.chapter_id = chapter_manifest.chapter_id
            )
            AND NOT EXISTS (
                SELECT 1 FROM cached_image_index ci
                WHERE ci.source_id = chapter_manifest.source_id
                  AND ci.manga_id = chapter_manifest.manga_id
                  AND ci.chapter_id = chapter_manifest.chapter_id
            )
        """.trimIndent()

        private val PRUNE_MANGA_MANIFESTS_SQL = """
            DELETE FROM manga_manifest
            WHERE NOT EXISTS (
                SELECT 1 FROM reading_history rh
                WHERE rh.source_id = manga_manifest.source_id
                  AND rh.manga_id = manga_manifest.manga_id
            )
            AND NOT EXISTS (
                SELECT 1 FROM chapter_manifest cm
                WHERE cm.source_id = manga_manifest.source_id
                  AND cm.manga_id = manga_manifest.manga_id
            )
            AND NOT EXISTS (
                SELECT 1 FROM cached_image_index ci
                WHERE ci.source_id = manga_manifest.source_id
                  AND ci.manga_id = manga_manifest.manga_id
            )
        """.trimIndent()
    }
}
