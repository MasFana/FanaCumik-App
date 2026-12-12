package com.masfana.fanacumik.vm

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import coil3.ImageLoader
import coil3.PlatformContext
import com.masfana.fanacumik.cache.CacheSnapshot
import com.masfana.fanacumik.cache.CachedImageEntry
import com.masfana.fanacumik.cache.CachedOtherEntry
import com.masfana.fanacumik.cache.ChapterDownloadKey
import com.masfana.fanacumik.cache.ChapterDownloadProgress
import com.masfana.fanacumik.cache.OtherCacheCategory
import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.ChapterPages
import com.masfana.fanacumik.data.DanglingPruneResult
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.Manga
import com.masfana.fanacumik.data.MangaChapterMetaUpdate
import com.masfana.fanacumik.data.MangaDetails
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.data.RepoResult
import com.masfana.fanacumik.data.SettingsStore
import com.masfana.fanacumik.data.Source
import com.masfana.fanacumik.domain.AppEnvironment
import com.masfana.fanacumik.domain.CatalogRepository
import com.masfana.fanacumik.domain.DownloadRepository
import com.masfana.fanacumik.domain.HistoryRepository
import com.masfana.fanacumik.domain.SettingsRepository
import com.masfana.fanacumik.reader.ReaderPreferences
import com.masfana.fanacumik.reader.ReaderSettings
import com.masfana.fanacumik.testing.awaitCondition
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking

/**
 * The close path: `AppServices.prepareForClose()` → `flushActiveCheckpoint()` →
 * [ReaderViewModel.flushPendingCheckpoint].
 *
 * The case it exists for is a position that was recorded but never reached the store: the immediate
 * write failed (or the settle debounce had not fired) and the app is closing. Every write in this
 * test is made to fail first, so the store can only be filled by the close flush itself.
 *
 * The chapters-list read/unread toggle shares the same session harness, so it lives here too.
 */
class CloseFlushTest {

    @Test
    fun `close flush writes the position whose live write failed`() = runBlocking {
        withReader(failWrites = true) { history, vm, clock ->
            vm.recordPosition(pageIndex = 2, offsetFraction = 0.4f)
            awaitCondition("the live write is attempted") { history.attempts >= 1 }
            assertEquals(0, history.writes, "nothing may reach the store while the live write fails")

            history.failWrites = false
            clock.set(9_000L)
            assertTrue(vm.flushPendingCheckpoint(), "the close flush reports the write result")
            assertEquals(1, history.writes)

            val row = assertNotNull(history.latest(), "the pending checkpoint is in the store after close")
            assertEquals("ch1", row.chapterId)
            assertEquals(2, row.pageIndex)
            assertEquals(0.4f, row.offsetFraction)
            assertFalse(row.completed)
        }
    }

    @Test
    fun `a second close flush does not write the persisted position again`() = runBlocking {
        withReader(failWrites = true) { history, vm, clock ->
            vm.recordPosition(pageIndex = 1, offsetFraction = 0f)
            awaitCondition("the live write is attempted") { history.attempts >= 1 }

            history.failWrites = false
            clock.set(9_000L)
            assertTrue(vm.flushPendingCheckpoint())
            assertEquals(1, history.writes)

            assertTrue(vm.flushPendingCheckpoint(), "a duplicate is accepted without a second write")
            assertEquals(1, history.writes, "the persisted position must not be written twice")
        }
    }

    @Test
    fun `a completion the close flush would undo is not resurrected`() = runBlocking {
        withReader(failWrites = true) { history, vm, clock ->
            vm.recordPosition(pageIndex = 2, offsetFraction = 0.4f)
            awaitCondition("the live write is attempted") { history.attempts >= 1 }

            vm.onReaderForwardEndReached(lastPageReady = true)
            awaitCondition("the completion is recorded") { history.attempts >= 2 }
            // A stale position captured before the completion: the tracker must keep the completion.
            vm.onVisiblePositionChanged(
                pageIndex = 4,
                offsetFraction = 0.9f,
                scrollPx = 0f,
                threshold24DpPx = 24f,
                isLeadingSlotReady = true,
            )

            history.failWrites = false
            clock.set(9_000L)
            assertTrue(vm.flushPendingCheckpoint())

            val row = assertNotNull(history.latest())
            assertTrue(row.completed, "the close flush must not replace the completion with a stale page")
            assertEquals(4, row.pageIndex, "the completion is the chapter's last page")
        }
    }

    @Test
    fun `close flush without pending work touches the store at all`() = runBlocking {
        withReader(failWrites = true) { history, vm, clock ->
            clock.set(9_000L)
            assertTrue(vm.flushPendingCheckpoint(), "nothing pending is a successful no-op")
            assertEquals(0, history.attempts)
        }
    }

    @Test
    fun `toggling an unread chapter marks it read`() = runBlocking {
        withReader(failWrites = false) { history, vm, _ ->
            vm.toggleChapterRead("ch1")

            awaitCondition("the chapter reaches the store as read") { history.markedRead == listOf("ch1") }
            awaitCondition("the list shows the chapter as read") {
                vm.reader.value.historyByChapterId["ch1"]?.completed == true
            }
        }
    }

    @Test
    fun `toggling a stored completion clears it`() = runBlocking {
        withReader(failWrites = false, seedRead = true) { history, vm, _ ->
            awaitCondition("the session starts from the stored completion") {
                vm.reader.value.historyByChapterId["ch1"]?.completed == true
            }

            vm.toggleChapterRead("ch1")

            awaitCondition("the chapter is deleted from the store") { history.markedUnread == listOf("ch1") }
            awaitCondition("the list drops the completion") {
                vm.reader.value.historyByChapterId["ch1"]?.completed != true
            }
        }
    }

    /** A started session on a 5-page chapter, with a scope whose jobs run on the default pool. */
    private suspend fun withReader(
        failWrites: Boolean,
        seedRead: Boolean = false,
        block: suspend (FakeHistory, ReaderViewModel, AtomicLong) -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val history = FakeHistory().apply {
            this.failWrites = failWrites
            if (seedRead) seedCompleted("ch1")
        }
        val clock = AtomicLong(1_000L)
        val env = TestEnv(
            history = history,
            settings = ReaderPreferences(InMemorySettingsStore(), defaultFullscreen = false, defaultKeepScreenOn = true),
            scope = scope,
        )
        val vm = ReaderViewModel(
            env = env,
            imageLoader = ImageLoader.Builder(PlatformContext.INSTANCE).build(),
            platformContext = PlatformContext.INSTANCE,
            imageDiskCache = null,
            httpClient = HttpClient(OkHttp),
            memoryTrimEvents = emptyFlow(),
            isAutoDiskCachingAllowed = { false },
            settings = MutableStateFlow(ReaderSettings(prefetch = false)),
            clockMs = { clock.get() },
            markHistoryWrite = {},
            detailsHistoryFor = { null },
            setReaderMode = {},
        )
        try {
            vm.startSession(session())
            awaitCondition("the chapter's pages land") { vm.reader.value.pages.isNotEmpty() }
            vm.onRestoreCompleted()
            block(history, vm, clock)
        } finally {
            scope.cancel()
        }
    }

    private fun ReaderViewModel.recordPosition(pageIndex: Int, offsetFraction: Float) {
        onVisiblePositionChanged(
            pageIndex = pageIndex,
            offsetFraction = offsetFraction,
            scrollPx = 0f,
            threshold24DpPx = 24f,
            isLeadingSlotReady = true,
        )
    }

    private fun session(): ReaderSession = ReaderSession(
        mangaKey = MangaKey(sourceId = "mangadex", mangaId = "m1"),
        mangaTitle = "Title",
        coverUrl = "",
        chapters = listOf(Chapter(id = "ch1", title = "Ch. 1", number = 1.0, date = "", ago = "")),
        targetIndex = 0,
        isReread = false,
        heroOriginKey = null,
        seedCheckpoint = null,
        fallbackPages = List(5) { "https://example.test/page$it.png" },
        hasAuthoritativeChapterList = true,
    )
}

/** Counts attempts and successes separately, so a failed live write is visible as an attempt only. */
private class FakeHistory : HistoryRepository {
    private val rows = LinkedHashMap<String, HistoryCheckpoint>()
    var failWrites = false
    var attempts = 0
        private set
    var writes = 0
        private set
    private val revisionState = MutableStateFlow(0L)

    override val revision: StateFlow<Long> get() = revisionState

    override suspend fun upsertCheckpoint(entry: HistoryCheckpoint, notify: Boolean) {
        attempts++
        if (failWrites) throw IOException("store unavailable")
        writes++
        rows["${entry.sourceId}/${entry.mangaId}/${entry.chapterId}"] = entry
        revisionState.value++
    }

    fun latest(): HistoryCheckpoint? = rows.values.maxByOrNull { it.updatedAtMs }

    override suspend fun listRecent(limit: Int, offset: Int): List<HistoryCheckpoint> =
        rows.values.sortedByDescending { it.updatedAtMs }.drop(offset).take(limit)

    override suspend fun latestGlobal(): HistoryCheckpoint? = latest()

    override suspend fun latestForManga(sourceId: String, mangaId: String): HistoryCheckpoint? =
        rows.values.filter { it.sourceId == sourceId && it.mangaId == mangaId }.maxByOrNull { it.updatedAtMs }

    override suspend fun entriesForManga(sourceId: String, mangaId: String): Map<String, HistoryCheckpoint> =
        rows.values.filter { it.sourceId == sourceId && it.mangaId == mangaId }.associateBy { it.chapterId }

    val markedRead = mutableListOf<String>()
    val markedUnread = mutableListOf<String>()

    /** A stored completion, as a previous session would have left it. */
    fun seedCompleted(chapterId: String) {
        rows["mangadex/m1/$chapterId"] = HistoryCheckpoint(
            sourceId = "mangadex",
            mangaId = "m1",
            chapterId = chapterId,
            mangaTitle = "Title",
            chapterTitle = "Ch. 1",
            pageIndex = 4,
            pageCount = 5,
            offsetFraction = 0f,
            completed = true,
            updatedAtMs = 1L,
        )
    }

    override suspend fun markChaptersRead(
        sourceId: String,
        mangaId: String,
        mangaTitle: String,
        coverUrl: String,
        chapters: List<Chapter>,
        chapterTotal: Int?,
        chaptersSyncedAtMs: Long,
    ) {
        for (chapter in chapters) {
            markedRead += chapter.id
            rows["$sourceId/$mangaId/${chapter.id}"] = HistoryCheckpoint(
                sourceId = sourceId,
                mangaId = mangaId,
                chapterId = chapter.id,
                mangaTitle = mangaTitle,
                chapterTitle = chapter.title,
                pageIndex = 0,
                pageCount = 0,
                offsetFraction = 0f,
                completed = true,
                updatedAtMs = 1L,
                coverUrl = coverUrl,
                chapterTotal = chapterTotal,
                chaptersSyncedAtMs = chaptersSyncedAtMs,
            )
        }
        revisionState.value++
    }

    override suspend fun markChaptersUnread(sourceId: String, mangaId: String, chapterIds: List<String>) {
        for (chapterId in chapterIds) {
            markedUnread += chapterId
            rows.remove("$sourceId/$mangaId/$chapterId")
        }
        revisionState.value++
    }

    override suspend fun updateMangaMetadataBatch(updates: List<MangaChapterMetaUpdate>, notify: Boolean): Unit = unused()

    override suspend fun clearAll() {
        rows.clear()
    }

    override suspend fun deleteEntry(sourceId: String, mangaId: String, chapterId: String): Unit = unused()

    override suspend fun deleteManga(sourceId: String, mangaId: String): Unit = unused()

    override suspend fun close() = Unit
}

private class InMemorySettingsStore : SettingsStore {
    private val state = MutableStateFlow<Preferences>(emptyPreferences())
    override val data: Flow<Preferences> get() = state
    override suspend fun edit(block: (MutablePreferences) -> Unit) {
        val current = state.value.toMutablePreferences()
        block(current)
        state.value = current
    }
}

private class TestEnv(
    override val history: HistoryRepository,
    override val settings: SettingsRepository,
    override val scope: CoroutineScope,
) : AppEnvironment {
    override val catalog: CatalogRepository = StubCatalog()
    override val downloads: DownloadRepository = StubDownloads()
    override val isUnmeteredNetwork: StateFlow<Boolean> = MutableStateFlow(true)
    override fun resolveLocalFileUri(relPath: String): String? = null
}

/** The session falls back to `ReaderSession.fallbackPages` when the manifest request fails. */
private class StubCatalog : CatalogRepository {
    override suspend fun sources(forceRefresh: Boolean): RepoResult<List<Source>> = unused()
    override suspend fun latest(source: String, page: Int, forceRefresh: Boolean): RepoResult<List<Manga>> = unused()
    override suspend fun search(source: String, query: String, page: Int, forceRefresh: Boolean): RepoResult<List<Manga>> = unused()
    override suspend fun details(source: String, mangaId: String, forceRefresh: Boolean): RepoResult<MangaDetails> = unused()
    override suspend fun cachedDetails(source: String, mangaId: String): MangaDetails? = null
    override suspend fun pages(
        source: String,
        mangaId: String,
        chapterId: String,
        forceRefresh: Boolean,
    ): RepoResult<ChapterPages> = unused()

    override suspend fun clearAll(): Unit = unused()
    override suspend fun diskCacheSizeBytes(): Long = unused()
    override suspend fun removeDiskEntryByKey(key: String): Unit = unused()
}

/** Everything the reader's close path does not touch; `resolveLocalPagePath` must answer "no copy". */
private class StubDownloads : DownloadRepository {
    override val supportsLocalDisk: Boolean = false
    override val localCompletedChapters: StateFlow<Map<MangaKey, Map<String, ChapterDownloadProgress>>> =
        MutableStateFlow(emptyMap())
    override val downloadProgress: StateFlow<Map<ChapterDownloadKey, ChapterDownloadProgress>> =
        MutableStateFlow(emptyMap())

    override fun resolveLocalPagePath(sourceId: String, mangaId: String, chapterId: String, pageIndex: Int): String? = null
    override suspend fun readLocalChapterPages(sourceId: String, mangaId: String, chapterId: String): ChapterPages? = null
    override fun recordReaderPageCached(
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
    ) = Unit

    override fun recordOtherImageCached(url: String, diskKey: String, bytes: Long, category: OtherCacheCategory, label: String) = Unit
    override fun recordMetadataCached(key: String, bytes: Long, label: String, sourceId: String?, mangaId: String?) = Unit
    override fun removeMetadataRecord(key: String) = Unit
    override fun enqueueLocalChapter(
        mangaKey: MangaKey,
        mangaTitle: String,
        coverUrl: String,
        chapter: Chapter,
        forceRefresh: Boolean,
    ) = Unit

    override fun enqueueLocalSeries(mangaKey: MangaKey, mangaTitle: String, coverUrl: String, chapters: List<Chapter>) = Unit
    override fun cancelLocalChapter(mangaKey: MangaKey, chapterId: String) = Unit
    override fun cancelLocalSeries(mangaKey: MangaKey) = Unit

    override suspend fun warmLocalIndex(): Unit = unused()
    override suspend fun totalCacheBytes(): Long = unused()
    override suspend fun readOfflineSeriesDetails(sourceId: String, mangaId: String): MangaDetails? = unused()
    override suspend fun syncSeriesManifest(sourceId: String, details: MangaDetails): Unit = unused()
    override suspend fun syncChapterManifest(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        chapterTitle: String,
        chapterNumber: Double,
        pageUrls: List<String>,
    ): Unit = unused()

    override suspend fun deleteLocalChapter(mangaKey: MangaKey, chapterId: String): Unit = unused()
    override suspend fun deleteLocalSeries(mangaKey: MangaKey): Unit = unused()
    override suspend fun pruneDanglingData(): DanglingPruneResult = unused()
    override suspend fun inspectSnapshot(maxCacheBytes: Long): CacheSnapshot = unused()
    override suspend fun deleteCachedImage(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        image: CachedImageEntry,
    ): Unit = unused()

    override suspend fun deleteCachedChapter(
        sourceId: String,
        mangaId: String,
        chapterId: String,
        includeLocal: Boolean,
    ): Unit = unused()

    override suspend fun deleteCachedSeries(sourceId: String, mangaId: String, includeLocal: Boolean): Unit = unused()
    override suspend fun deleteOtherEntry(entry: CachedOtherEntry): Unit = unused()
    override suspend fun deleteOtherCategory(category: OtherCacheCategory): Unit = unused()
    override suspend fun enforceAutoCacheBudget(maxBytes: Long): Unit = unused()
    override suspend fun clearAutoCachesOnly(): Unit = unused()
    override suspend fun clearLocalChaptersOnly(): Unit = unused()
    override suspend fun clearEverything(): Unit = unused()
}

private fun <T> unused(): T = error("not touched by CloseFlushTest")
