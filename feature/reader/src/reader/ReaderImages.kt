package com.masfana.fanacumik.reader

import androidx.compose.ui.graphics.ImageBitmap
import coil3.EventListener
import coil3.Extras
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import coil3.network.HttpException
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import coil3.size.Scale
import com.masfana.fanacumik.data.ImageUrls
import com.masfana.fanacumik.data.isValidHttpsImageUrl
import com.masfana.fanacumik.platform.decodeHdWebtoonTiles
import com.masfana.fanacumik.platform.decodedTileCacheBudgetBytes
import com.masfana.fanacumik.platform.ioDispatcher
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readAvailable
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.Buffer

/** Decoded page state, including the coil3/Skia bits the controller publishes. Stays with the reader UI. */
sealed interface PageImageState {
    data object Idle : PageImageState
    data object Loading : PageImageState
    data class Ready(
        val image: coil3.Image?,
        val widthPx: Int,
        val heightPx: Int,
        val hdTiles: List<ImageBitmap> = emptyList(),
    ) : PageImageState

    data class Error(
        val message: String,
        val is403Or404: Boolean,
    ) : PageImageState
}

val READER_PAGE_IMAGE_EXTRA = Extras.Key(default = false)

class ReaderImageController(
    private val imageLoader: ImageLoader,
    private val platformContext: PlatformContext,
    private val scope: CoroutineScope,
    private val allowInsecureHttp: Boolean = false,
    private val localPagePathResolver: ((chapterId: String, pageIndex: Int) -> String?)? = null,
    private val onPageImageCached: ((chapterId: String, pageIndex: Int, url: String, diskKey: String, bytes: Long, widthPx: Int, heightPx: Int) -> Unit)? = null,
    private val diskSizeLookup: ((diskKey: String) -> Long?)? = null,
    private val httpClient: HttpClient? = null,
    private val diskBudgetBytes: (() -> Long?)? = null,
) {
    companion object {
        const val MAX_ACTIVE_JOBS = 3
        const val MAX_SPECULATIVE_JOBS = 2
        const val MAX_HD_JOBS = 2
        const val MAX_DISK_AHEAD_JOBS = 2
        private const val MAX_ASPECT_RATIO_ENTRIES = 256

        private const val DISK_AHEAD_YIELD_MS = 25L
        private const val MAX_WEBTOON_AHEAD_PAGES = 64
        // About 32 MiB of RGBA previews, plus the last image that crosses the budget.
        private const val MAX_WEBTOON_AHEAD_PIXELS = 8_388_608f
        private const val MAX_PROBE_JOBS = 2
        private const val PROBE_BYTES = 8 * 1024
        private const val MAX_PROBED_URLS = 1024
    }

    private data class PlannedTask(
        val key: ReaderImageKey,
        val isSpeculative: Boolean,
        val priority: Int,
    )

    private class RunningJob(
        val key: ReaderImageKey,
        var isSpeculative: Boolean,
        val job: Job,
    )

    /** Header bytes and encoded size read from one disk-cache snapshot. */
    private class DiskEntry(val header: ImageHeaderSize?, val bytes: Long?)

    private val mutex = Mutex()
    private val activeJobs = LinkedHashMap<ReaderImageKey, RunningJob>()
    private val hdJobs = LinkedHashMap<ReaderImageKey, Job>()
    private val states = LinkedHashMap<ReaderImageKey, PageImageState>()
    private val tileCache = DecodedImageCache(decodedTileCacheBudgetBytes(), ::tileBytes)
    // Recently decoded base pages, so scrolling back past Coil's memory cache does not re-decode.
    private val pageCache = DecodedImageCache(decodedTileCacheBudgetBytes(), ::pageBytes)
    private val failedKeys = HashSet<ReaderImageKey>()
    private val failedHdKeys = HashSet<ReaderImageKey>()
    private val needsHdUpgrade = HashSet<ReaderImageKey>()
    private val hdDiskKeys = HashMap<ReaderImageKey, String>()
    private val retryManifestRefreshedSlots = HashSet<ReaderPageSlot>()
    private val slotByKey = HashMap<ReaderImageKey, ReaderPageSlot>()
    private var desiredKeys: Set<ReaderImageKey> = emptySet()
    private var lastPlan: List<PlannedTask> = emptyList()
    private var currentChapterId: String? = null
    private var lastPublishedStates: Map<ReaderImageKey, PageImageState>? = null
    private var generation: Long = 0L
    private var lastPlanPages: List<String>? = null
    private var lastVisibleIndices: List<Int> = emptyList()
    private var lastDecodeAheadEnd: Int? = null
    private var lastViewportCenterIndex: Float = Float.NaN
    private var lastHdTilesEnabled: Boolean = false
    private var hdWindowKeys: LinkedHashSet<ReaderImageKey> = LinkedHashSet()
    private var lastTargetSize: ImageTargetSize? = null
    private var lastPrefetchEnabled: Boolean = false
    private var lastDataSaver: Boolean = false
    private var lastNextChapterId: String? = null
    private var lastNextChapterPages: List<String>? = null
    private var diskAheadJob: Job? = null
    private var diskAheadToken: Int = 0
    private var probeJob: Job? = null
    private var probeToken: Int = 0
    private var probeWindow: Pair<List<String>, WebtoonImageWindow>? = null
    private val probedUrls = HashSet<String>()
    private var diskAheadChapterId: String? = null
    private var diskAheadCursor: Int = 0
    private val failedDiskAheadUrls = HashSet<String>()
    private val aspectRatiosByUrl = LinkedHashMap<String, Float>()
    @Volatile
    private var aspectRatios: Map<String, Float> = emptyMap()

    private val _pageStates = MutableStateFlow<Map<ReaderImageKey, PageImageState>>(emptyMap())
    private val _liveTiles = MutableStateFlow(ReaderLiveTileStats.EMPTY)
    private var cacheEnabled: Boolean = true

    @Volatile
    private var hdTilesEnabled = false

    /** Monotonic plan order: a command submitted earlier never overwrites a later one. */
    private var lastAppliedSequence = 0L

    @Volatile
    private var perKeyStates: Map<ReaderImageKey, MutableStateFlow<PageImageState>> = emptyMap()
    private val idlePageState = MutableStateFlow<PageImageState>(PageImageState.Idle)
    private val _aspectRatioVersion = MutableStateFlow(0)
    private val _perKeyRegistryVersion = MutableStateFlow(0)
    val perKeyRegistryVersion: StateFlow<Int> = _perKeyRegistryVersion.asStateFlow()
    val pageStates: StateFlow<Map<ReaderImageKey, PageImageState>> = _pageStates.asStateFlow()

    /** Bumped when a page's aspect ratio is learned, so a placeholder can size itself before its decode. */
    val aspectRatioVersion: StateFlow<Int> = _aspectRatioVersion.asStateFlow()

    /** Full-resolution tiles alive in RAM now; counts displayed pages plus the LRU of cached ones. */
    val liveTiles: StateFlow<ReaderLiveTileStats> = _liveTiles.asStateFlow()

    /** Gates HD tile decoding; off until the reader opts in. */
    suspend fun setHdTilesEnabled(enabled: Boolean) {
        val jobsToCancel: List<Job>
        mutex.withLock {
            if (hdTilesEnabled == enabled) return
            hdTilesEnabled = enabled
            if (!enabled) {
                jobsToCancel = hdJobs.values.toList()
                hdJobs.clear()
                needsHdUpgrade.clear()
                hdDiskKeys.clear()
            } else {
                for (key in desiredKeys) {
                    if (key in failedHdKeys) continue
                    val ready = states[key] as? PageImageState.Ready ?: continue
                    if (ready.hdTiles.isEmpty() && isHdSizeEligible(key, ready.widthPx, ready.heightPx)) {
                        needsHdUpgrade.add(key)
                    }
                }
                jobsToCancel = emptyList()
            }
        }
        if (!enabled) {
            for (job in jobsToCancel) {
                job.cancelAndJoin()
            }
            return
        }
        scheduleNextLockedCycle()
    }

    private fun isHdSizeEligible(key: ReaderImageKey, widthPx: Int, heightPx: Int): Boolean =
        key.targetHeight >= 2048 &&
            widthPx > 0 &&
            (heightPx >= (key.targetHeight - 2) || widthPx >= (key.targetWidth - 2))

    /** Current registered state flow for [key], or null if not yet registered. */
    fun registeredStateForOrNull(key: ReaderImageKey): StateFlow<PageImageState>? =
        perKeyStates[key]

    /** Per-page state flow; unregistered keys share one stable Idle flow. */
    fun stateFor(key: ReaderImageKey): StateFlow<PageImageState> =
        perKeyStates[key] ?: idlePageState
    fun cachedAspectRatio(url: String): Float? = aspectRatios[url]

    suspend fun updatePlan(
        chapterId: String,
        sequence: Long,
        pages: List<String>,
        visibleIndices: List<Int>,
        viewportCenterIndex: Float,
        targetSize: ImageTargetSize,
        prefetchEnabled: Boolean,
        nextChapterId: String?,
        nextChapterPages: List<String>?,
        cacheEnabled: Boolean = true,
        webtoonWindow: WebtoonImageWindow? = null,
        dataSaver: Boolean = false,
        decodeNextChapter: Boolean = false,
    ) {
        mutex.withLock {
            // A plan older than the last applied one is dropped here, before it builds any task.
            if (sequence <= lastAppliedSequence) return
            if (webtoonWindow == null && currentChapterId == chapterId &&
                lastPlanPages === pages &&
                lastVisibleIndices == visibleIndices &&
                lastViewportCenterIndex == viewportCenterIndex &&
                lastTargetSize == targetSize &&
                lastPrefetchEnabled == prefetchEnabled &&
                lastDataSaver == dataSaver &&
                lastNextChapterId == nextChapterId &&
                lastNextChapterPages === nextChapterPages &&
                this.cacheEnabled == cacheEnabled &&
                lastHdTilesEnabled == hdTilesEnabled &&
                lastPlan.none { shouldScheduleLocked(it.key, it.isSpeculative) }
            ) {
                return
            }
        }

        val tasks = ArrayList<PlannedTask>()
        val seenKeys = HashSet<ReaderImageKey>()
        val slotAssignments = HashMap<ReaderImageKey, ReaderPageSlot>()
        val nextHdWindowKeys = LinkedHashSet<ReaderImageKey>(3)
        var decodeAheadEnd: Int? = null

        if (pages.isNotEmpty() && visibleIndices.isNotEmpty()) {
            val sortedVisible = visibleIndices
                .filter { it in pages.indices }
                .distinct()
                .sortedWith(compareBy<Int> { kotlin.math.abs(it - viewportCenterIndex) }.thenByDescending { it })

            val visibleSet = sortedVisible.toHashSet()
            val centerIdx = sortedVisible.firstOrNull()
            if (centerIdx != null) {
                nextHdWindowKeys.add(ReaderImageKey(pages[centerIdx], targetSize.width, targetSize.height))
                val nextIdx = centerIdx + 1
                if (nextIdx in pages.indices && (nextIdx in visibleSet || prefetchEnabled)) {
                    nextHdWindowKeys.add(ReaderImageKey(pages[nextIdx], targetSize.width, targetSize.height))
                }
                val prevIdx = centerIdx - 1
                if (prevIdx in pages.indices && (prevIdx in visibleSet || prefetchEnabled)) {
                    nextHdWindowKeys.add(ReaderImageKey(pages[prevIdx], targetSize.width, targetSize.height))
                }
            }

            var prio = 0
            for (idx in sortedVisible) {
                val key = ReaderImageKey(pages[idx], targetSize.width, targetSize.height)
                if (seenKeys.add(key)) {
                    slotAssignments[key] = ReaderPageSlot(chapterId, idx)
                    tasks.add(PlannedTask(key, isSpeculative = false, priority = prio++))
                }
            }

            if (prefetchEnabled && sortedVisible.isNotEmpty()) {
                val maxVisible = sortedVisible.max()
                val minVisible = sortedVisible.min()
                val end = if (webtoonWindow != null) {
                    withContext(Dispatchers.Default) {
                        val maxHeightPx = MAX_WEBTOON_AHEAD_PIXELS / targetSize.width / targetSize.width * webtoonWindow.widthPx
                        webtoonAheadEnd(pages, webtoonWindow, aspectRatios, maxHeightPx)
                    }
                } else {
                    pagedAheadEnd(maxVisible, pages.size, dataSaver)
                }
                decodeAheadEnd = maxOf(end, maxVisible + 1)
                fun addSpeculative(idx: Int) {
                    val key = ReaderImageKey(pages[idx], targetSize.width, targetSize.height)
                    if (seenKeys.add(key)) {
                        slotAssignments[key] = ReaderPageSlot(chapterId, idx)
                        tasks.add(PlannedTask(key, isSpeculative = true, priority = prio++))
                    }
                }
                for (idx in maxVisible + 1 until end) addSpeculative(idx)
                if (minVisible > 0) {
                    val aboveStart = if (webtoonWindow != null) {
                        withContext(Dispatchers.Default) {
                            webtoonBehindStart(
                                pages = pages,
                                firstVisibleIndex = minVisible,
                                widthPx = webtoonWindow.widthPx,
                                behindPx = webtoonWindow.behindPx,
                                ratios = aspectRatios,
                                maxPages = MAX_WEBTOON_AHEAD_PAGES,
                            )
                        }
                    } else {
                        minVisible - 1
                    }
                    for (idx in aboveStart until minVisible) addSpeculative(idx)
                }
            }
        }

        // Auto-next alone reaches past the chapter: the boundary decode and the crawl both stay inside it otherwise.
        val crawlNextId = nextChapterId.takeIf { decodeNextChapter }
        val crawlNextPages = nextChapterPages.takeIf { decodeNextChapter }
        val nextUrls = nextChapterPages.orEmpty()
        if (prefetchEnabled && nextChapterId != null && nextUrls.isNotEmpty()) {
            // Auto-next keeps one screen of the boundary ready; without it the next chapter stays untouched.
            val nextCount = when {
                decodeNextChapter && webtoonWindow != null -> withContext(Dispatchers.Default) {
                    pagesInOneScreen(
                        pages = nextUrls,
                        widthPx = webtoonWindow.widthPx,
                        screenPx = webtoonWindow.behindPx,
                        ratios = aspectRatios,
                        maxPages = MAX_WEBTOON_AHEAD_PAGES,
                    )
                }
                decodeNextChapter -> 1
                else -> 0
            }
            for (idx in 0 until nextCount) {
                val key = ReaderImageKey(nextUrls[idx], targetSize.width, targetSize.height)
                if (seenKeys.add(key)) {
                    slotAssignments[key] = ReaderPageSlot(nextChapterId, idx)
                    tasks.add(PlannedTask(key, isSpeculative = true, priority = 10_000 + idx))
                }
            }
        }

        val jobsToCancel = ArrayList<Job>()
        mutex.withLock {
            if (sequence <= lastAppliedSequence) return
            lastAppliedSequence = sequence
            lastDecodeAheadEnd = decodeAheadEnd
            if (currentChapterId == chapterId &&
                lastPlanPages === pages &&
                lastPrefetchEnabled == prefetchEnabled &&
                lastDataSaver == dataSaver &&
                lastNextChapterId == nextChapterId &&
                lastNextChapterPages === nextChapterPages &&
                this.cacheEnabled == cacheEnabled &&
                desiredKeys == seenKeys &&
                lastPlan == tasks &&
                hdWindowKeys == nextHdWindowKeys &&
                tasks.none { shouldScheduleLocked(it.key, it.isSpeculative) }
            ) {
                lastViewportCenterIndex = viewportCenterIndex
                lastHdTilesEnabled = hdTilesEnabled
                lastDataSaver = dataSaver
                armDiskAheadLocked(
                    chapterId = chapterId,
                    pages = pages,
                    nextChapterId = crawlNextId,
                    nextChapterPages = crawlNextPages,
                    gen = generation,
                    deepPrefetch = prefetchEnabled && !dataSaver,
                )
                armAspectProbesLocked(pages, webtoonWindow, prefetchEnabled)
                return
            }
            val chapterChanged = currentChapterId != chapterId
            if (chapterChanged) {
                currentChapterId = chapterId
                stopAspectProbesLocked()
                retryManifestRefreshedSlots.clear()
                // Retained pages belong to the chapter being left; the new plan starts its own LRU.
                pageCache.clear()
                failedKeys.removeAll { it !in seenKeys }
                failedHdKeys.removeAll { it !in seenKeys }
            }
            this.cacheEnabled = cacheEnabled
            lastPlanPages = pages
            lastVisibleIndices = if (visibleIndices.isEmpty()) emptyList() else ArrayList(visibleIndices)
            lastViewportCenterIndex = viewportCenterIndex
            if (lastTargetSize != null && lastTargetSize != targetSize) purgeResizedMemoryCacheKeysLocked()
            lastTargetSize = targetSize
            lastPrefetchEnabled = prefetchEnabled
            lastDataSaver = dataSaver
            lastNextChapterId = nextChapterId
            lastNextChapterPages = nextChapterPages
            lastHdTilesEnabled = hdTilesEnabled
            desiredKeys = seenKeys
            hdWindowKeys = nextHdWindowKeys
            // Sorted once here; every later cycle walks lastPlan in this order.
            lastPlan = tasks.sortedWith(compareBy<PlannedTask> { it.isSpeculative }.thenBy { it.priority })
            slotByKey.putAll(slotAssignments)
            slotByKey.keys.retainAll(desiredKeys + activeJobs.keys + hdJobs.keys)

            val fgKeys = tasks.asSequence().filterNot { it.isSpeculative }.map { it.key }.toSet()
            for ((k, running) in activeJobs) {
                running.isSpeculative = k !in fgKeys
            }

            // Remove entries outside desired slots; decoded tiles and base pages go to the LRUs, not the bin
            val stateIter = states.entries.iterator()
            while (stateIter.hasNext()) {
                val (k, v) = stateIter.next()
                if (k !in desiredKeys) {
                    if (v is PageImageState.Ready && v.hdTiles.isNotEmpty()) tileCache.put(k, v)
                    if (!chapterChanged && v is PageImageState.Ready) pageCache.put(k, v)
                    stateIter.remove()
                    failedKeys.remove(k)
                    failedHdKeys.remove(k)
                    needsHdUpgrade.remove(k)
                    hdDiskKeys.remove(k)
                }
            }
            failedHdKeys.retainAll(desiredKeys)

            // Cancel jobs outside desired window
            val activeIter = activeJobs.entries.iterator()
            while (activeIter.hasNext()) {
                val (k, running) = activeIter.next()
                if (k !in desiredKeys) {
                    activeIter.remove()
                    if (states[k] is PageImageState.Loading) {
                        states.remove(k)
                    }
                    jobsToCancel.add(running.job)
                }
            }

            val hdIter = hdJobs.entries.iterator()
            while (hdIter.hasNext()) {
                val (k, job) = hdIter.next()
                if (k !in desiredKeys || k !in hdWindowKeys) {
                    hdIter.remove()
                    jobsToCancel.add(job)
                }
            }

            // If foreground needs a slot and a speculative job is occupying capacity, cancel speculative
            val pendingFgCount = tasks.count {
                !it.isSpeculative && states[it.key] !is PageImageState.Ready && shouldScheduleLocked(it.key, isSpeculative = false)
            }
            if (pendingFgCount > 0) {
                val runningCount = activeJobs.size
                if (runningCount + pendingFgCount > MAX_ACTIVE_JOBS) {
                    val specToDrop = activeJobs.values.filter { it.isSpeculative }
                    for (running in specToDrop) {
                        activeJobs.remove(running.key)
                        if (states[running.key] is PageImageState.Loading) {
                            states.remove(running.key)
                        }
                        jobsToCancel.add(running.job)
                        if (activeJobs.size + pendingFgCount <= MAX_ACTIVE_JOBS) break
                    }
                }
            }

            publishStatesLocked()
            armDiskAheadLocked(
                chapterId = chapterId,
                pages = pages,
                nextChapterId = crawlNextId,
                nextChapterPages = crawlNextPages,
                gen = generation,
                deepPrefetch = prefetchEnabled && !dataSaver,
            )
            armAspectProbesLocked(pages, webtoonWindow, prefetchEnabled)
        }

        for (job in jobsToCancel) {
            job.cancelAndJoin()
        }

        scheduleNextLockedCycle()
    }

    suspend fun cancelSpeculation() {
        val jobsToCancel = ArrayList<Job>()
        mutex.withLock {
            lastPlanPages = null
            stopAspectProbesLocked()
            lastPlan = lastPlan.filter { !it.isSpeculative }
            desiredKeys = lastPlan.map { it.key }.toSet()
            hdWindowKeys.retainAll(desiredKeys)
            slotByKey.keys.retainAll(desiredKeys + activeJobs.keys + hdJobs.keys)
            val iter = activeJobs.entries.iterator()
            while (iter.hasNext()) {
                val (k, running) = iter.next()
                if (running.isSpeculative) {
                    iter.remove()
                    if (states[k] is PageImageState.Loading) {
                        states.remove(k)
                    }
                    jobsToCancel.add(running.job)
                }
            }
            val hdIter = hdJobs.entries.iterator()
            while (hdIter.hasNext()) {
                val (k, job) = hdIter.next()
                if (k !in desiredKeys || k !in hdWindowKeys) {
                    hdIter.remove()
                    jobsToCancel.add(job)
                }
            }
            val stateIter = states.entries.iterator()
            while (stateIter.hasNext()) {
                val (k, v) = stateIter.next()
                if (k !in desiredKeys) {
                    if (v is PageImageState.Ready && v.hdTiles.isNotEmpty()) tileCache.put(k, v)
                    if (v is PageImageState.Ready) pageCache.put(k, v)
                    stateIter.remove()
                    failedKeys.remove(k)
                    failedHdKeys.remove(k)
                    needsHdUpgrade.remove(k)
                    hdDiskKeys.remove(k)
                }
            }
            failedHdKeys.retainAll(desiredKeys)
            publishStatesLocked()
        }
        for (job in jobsToCancel) {
            job.cancelAndJoin()
        }
    }

    suspend fun retryPage(
        slot: ReaderPageSlot,
        currentPages: List<String>,
        targetSize: ImageTargetSize,
        onRefreshManifestOnce: suspend () -> List<String>?,
    ) {
        val currentUrl = currentPages.getOrNull(slot.index) ?: return
        val currentKey = ReaderImageKey(currentUrl, targetSize.width, targetSize.height)
        val priorState = mutex.withLock { states[currentKey] }
        val is403Or404 = (priorState as? PageImageState.Error)?.is403Or404 == true

        val shouldRefresh = is403Or404 && mutex.withLock {
            retryManifestRefreshedSlots.add(slot)
        }

        val resolvedUrl = if (shouldRefresh) {
            val refreshed = onRefreshManifestOnce()
            refreshed?.getOrNull(slot.index) ?: currentUrl
        } else {
            currentUrl
        }

        val resolvedKey = ReaderImageKey(resolvedUrl, targetSize.width, targetSize.height)
        val jobsToCancel = ArrayList<Job>(2)
        mutex.withLock {
            lastPlanPages = null
            hdJobs.remove(currentKey)?.let(jobsToCancel::add)
            hdJobs.remove(resolvedKey)?.let(jobsToCancel::add)
            failedKeys.remove(currentKey)
            failedKeys.remove(resolvedKey)
            failedHdKeys.remove(currentKey)
            failedHdKeys.remove(resolvedKey)
            needsHdUpgrade.remove(currentKey)
            needsHdUpgrade.remove(resolvedKey)
            hdDiskKeys.remove(currentKey)
            hdDiskKeys.remove(resolvedKey)
            states.remove(currentKey)
            states.remove(resolvedKey)
            if (resolvedKey != currentKey) {
                desiredKeys = (desiredKeys - currentKey) + resolvedKey
                if (currentKey in hdWindowKeys) {
                    val updated = LinkedHashSet<ReaderImageKey>(hdWindowKeys.size)
                    for (k in hdWindowKeys) {
                        updated.add(if (k == currentKey) resolvedKey else k)
                    }
                    hdWindowKeys = updated
                }
                lastPlan = lastPlan.filter { it.key != currentKey }
            } else {
                desiredKeys = desiredKeys + resolvedKey
            }
            slotByKey[resolvedKey] = slot
            if (lastPlan.none { it.key == resolvedKey }) {
                lastPlan = listOf(PlannedTask(resolvedKey, isSpeculative = false, priority = -1)) + lastPlan
            }
            publishStatesLocked()
        }
        for (job in jobsToCancel) {
            job.cancelAndJoin()
        }
        scheduleNextLockedCycle()
    }
    suspend fun trimDecodedCache() {
        mutex.withLock {
            if (tileCache.keys.isEmpty() && pageCache.keys.isEmpty()) return
            tileCache.clear()
            pageCache.clear()
            publishStatesLocked()
        }
    }

    suspend fun cancelInFlightKeepDisplayedReady() {
        val jobsToCancel: List<Job>
        mutex.withLock {
            generation += 1L
            lastPlanPages = null
            stopAspectProbesLocked()
            jobsToCancel = activeJobs.values.map { it.job } + hdJobs.values
            activeJobs.clear()
            hdJobs.clear()
            retryManifestRefreshedSlots.clear()
            val iter = states.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.value !is PageImageState.Ready) {
                    iter.remove()
                }
            }
            needsHdUpgrade.retainAll(states.keys)
            hdDiskKeys.keys.retainAll(states.keys)
            slotByKey.keys.retainAll(states.keys)
            publishStatesLocked()
        }
        for (job in jobsToCancel) {
            job.cancelAndJoin()
        }
        // A cancelled page leaves no job behind; re-arm the plan or visible keys stay stranded at Idle.
        scheduleNextLockedCycle()
    }

    suspend fun cancelAllAndClearState() {
        val jobsToCancel: List<Job>
        mutex.withLock {
            generation += 1L
            lastPlanPages = null
            stopDiskAheadLocked()
            stopAspectProbesLocked()
            lastPlan = emptyList()
            desiredKeys = emptySet()
            lastViewportCenterIndex = Float.NaN
            hdWindowKeys.clear()
            jobsToCancel = activeJobs.values.map { it.job } + hdJobs.values
            activeJobs.clear()
            hdJobs.clear()
            failedHdKeys.clear()
            needsHdUpgrade.clear()
            hdDiskKeys.clear()
            retryManifestRefreshedSlots.clear()
            slotByKey.clear()
            tileCache.clear()
            pageCache.clear()
            states.clear()
            publishStatesLocked()
        }
        for (job in jobsToCancel) {
            job.cancelAndJoin()
        }
    }

    private suspend fun diskAheadShouldYield(): Boolean = mutex.withLock {
        activeJobs.size >= MAX_ACTIVE_JOBS - 1
    }

    /** Stops the worker; the stale token makes its in-flight write-back a no-op. */
    private fun stopDiskAheadLocked() {
        diskAheadJob?.cancel()
        diskAheadJob = null
        diskAheadToken += 1
    }

    /**
     * Arms the worker that fills the disk cache below the decode window. Bytes go to disk and nothing
     * is decoded, so RAM stays at the window size while the pages reached next are already local. The
     * queue runs on through the next chapter, so a boundary costs nothing.
     */
    private fun armDiskAheadLocked(
        chapterId: String,
        pages: List<String>,
        nextChapterId: String?,
        nextChapterPages: List<String>?,
        gen: Long,
        deepPrefetch: Boolean,
    ) {
        val total = pages.size + diskAheadExtraCount(nextChapterId, nextChapterPages)
        if (!deepPrefetch || !cacheEnabled || total <= 0) {
            stopDiskAheadLocked()
            return
        }
        // At a chapter boundary the window has no pages left to cover, so the queue starts at the next
        // chapter's first page; desiredKeys already owns page one there, so it is fetched only once.
        val start = minOf(lastDecodeAheadEnd ?: pages.size, pages.size)
        if (diskAheadChapterId != chapterId) {
            stopDiskAheadLocked()
            diskAheadChapterId = chapterId
            diskAheadCursor = start
            failedDiskAheadUrls.clear()
        } else if (start > diskAheadCursor) {
            // The viewer jumped past the queued region; those pages are no longer worth fetching.
            stopDiskAheadLocked()
            diskAheadCursor = start
        }
        if (diskAheadJob == null && diskAheadCursor < total) {
            val token = ++diskAheadToken
            val from = diskAheadCursor
            diskAheadJob = scope.launch {
                runDiskAhead(token, gen, chapterId, pages, nextChapterId, nextChapterPages, from)
            }
        }
    }

    private fun webtoonAheadEnd(
        pages: List<String>,
        window: WebtoonImageWindow,
        ratios: Map<String, Float>,
        maxHeightPx: Float = window.aheadPx.toFloat(),
    ): Int {
        var end = window.firstAheadIndex
        val limit = end + minOf(MAX_WEBTOON_AHEAD_PAGES, pages.size - end)
        var remaining = minOf(window.aheadPx.toFloat(), maxHeightPx)
        while (end < limit && remaining > 0f) {
            val ratio = ratios[pages[end++]] ?: WEBTOON_PLACEHOLDER_RATIO
            remaining -= (window.widthPx / ratio).coerceAtLeast(1f)
        }
        return end
    }

    private fun armAspectProbesLocked(pages: List<String>, window: WebtoonImageWindow?, prefetchEnabled: Boolean) {
        // Full prefetch learns sizes as it goes; ranged reads would compete for the same connection.
        if (prefetchEnabled || httpClient == null || window == null || window.aheadPx <= 0 || window.firstAheadIndex >= pages.size) {
            stopAspectProbesLocked()
            return
        }
        probeWindow = pages to window
        if (probeJob == null) {
            val token = ++probeToken
            probeJob = scope.launch(ioDispatcher) { runAspectProbes(token) }
        }
    }

    private fun stopAspectProbesLocked() {
        probeJob?.cancel()
        probeJob = null
        probeWindow = null
        probeToken += 1
    }

    private suspend fun runAspectProbes(token: Int) {
        while (true) {
            val urls = mutex.withLock {
                if (probeToken != token) return
                val (pages, window) = probeWindow ?: return
                // Resample after each batch so tiny panels extend the window even when scrolling is idle.
                val end = webtoonAheadEnd(pages, window, aspectRatiosByUrl)
                val batch = ArrayList<String>(MAX_PROBE_JOBS)
                for (i in window.firstAheadIndex until end) {
                    val url = pages[i]
                    if (url in probedUrls || url in aspectRatiosByUrl || url in batch || desiredKeys.any { it.url == url }) continue
                    batch.add(url)
                    if (batch.size == MAX_PROBE_JOBS) break
                }
                if (batch.isEmpty()) {
                    probeJob = null
                    return
                }
                batch
            }
            coroutineScope {
                for (url in urls) launch { probeAspectRatio(token, url) }
            }
        }
    }

    private suspend fun probeAspectRatio(token: Int, rawUrl: String) {
        val client = httpClient ?: return
        val header = try {
            if (allowInsecureHttp || isValidHttpsImageUrl(rawUrl)) readRemoteHeaderSize(client, ImageUrls.resolve(rawUrl)) else null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        mutex.withLock {
            if (probeToken != token) return
            if (probedUrls.size >= MAX_PROBED_URLS) probedUrls.clear()
            probedUrls.add(rawUrl)
            if (header != null && rawUrl !in aspectRatiosByUrl) {
                recordAspectRatioLocked(rawUrl, pageAspectRatio(header.width, header.height))
            }
        }
    }

    /**
     * `shortcut: one ranged read of [PROBE_BYTES]`; a JPEG whose metadata precedes the frame header by
     * more than that keeps its unknown ratio and its default placeholder, as it had before probing.
     * A server that ignores the range is abandoned after the same bytes, so the probe never pulls a
     * whole page.
     */
    private suspend fun readRemoteHeaderSize(client: HttpClient, resolvedUrl: String): ImageHeaderSize? =
        client.prepareGet(resolvedUrl) {
            header(HttpHeaders.Range, "bytes=0-${PROBE_BYTES - 1}")
        }.execute { response ->
            if (response.status.value !in 200..299) return@execute null
            val body = response.bodyAsChannel()
            val bytes = ByteArray(PROBE_BYTES)
            var read = 0
            while (read < bytes.size) {
                val n = body.readAvailable(bytes, read, bytes.size - read)
                if (n <= 0) break
                read += n
            }
            if (read <= 0) null else imageHeaderSize(if (read == bytes.size) bytes else bytes.copyOf(read))
        }

    /** Pages the queue holds beyond the chapter on screen, so a boundary never starts cold. */
    private fun diskAheadExtraCount(nextChapterId: String?, nextChapterPages: List<String>?): Int =
        if (nextChapterId != null) nextChapterPages?.size ?: 0 else 0

    private suspend fun runDiskAhead(
        token: Int,
        gen: Long,
        chapterId: String,
        pages: List<String>,
        nextChapterId: String?,
        nextChapterPages: List<String>?,
        fromIndex: Int,
    ) {
        val total = pages.size + diskAheadExtraCount(nextChapterId, nextChapterPages)
        var cursor = fromIndex
        var chunkSize = 1
        try {
            while (cursor < total) {
                if (generation != gen) return
                if (diskAheadShouldYield()) {
                    delay(DISK_AHEAD_YIELD_MS)
                    continue
                }
                // Chunks grow 1, 2, 2… so the first page gets the connection to itself.
                val end = minOf(cursor + chunkSize - 1, total - 1)
                coroutineScope {
                    for (i in cursor..end) {
                        val next = i - pages.size
                        val nextUrl = if (next >= 0) nextChapterPages?.getOrNull(next) else null
                        if (next < 0) {
                            launch { fetchDiskAheadPage(token, gen, chapterId, i, pages[i]) }
                        } else if (nextUrl != null && nextChapterId != null) {
                            launch { fetchDiskAheadPage(token, gen, nextChapterId, next, nextUrl) }
                        }
                    }
                }
                cursor = end + 1
                chunkSize = (chunkSize + 1).coerceAtMost(MAX_DISK_AHEAD_JOBS)
                mutex.withLock { if (diskAheadToken == token) diskAheadCursor = cursor }
            }
        } finally {
            mutex.withLock {
                if (diskAheadToken == token) {
                    diskAheadJob = null
                    diskAheadCursor = maxOf(diskAheadCursor, cursor)
                }
            }
        }
    }

    private suspend fun fetchDiskAheadPage(
        token: Int,
        gen: Long,
        chapterId: String,
        index: Int,
        rawUrl: String,
    ) {
        val resolvedUrl = ImageUrls.resolve(rawUrl)
        val skip = mutex.withLock {
            generation != gen ||
                diskAheadToken != token ||
                desiredKeys.any { it.url == rawUrl } ||
                states.keys.any { it.url == rawUrl } ||
                resolvedUrl in failedDiskAheadUrls
        }
        if (skip) return
        if (diskAheadNearLimit()) return
        val onDisk = probeDiskEntry(resolvedUrl)
        if (onDisk != null) {
            recordDiskAheadMetadata(chapterId, index, rawUrl, resolvedUrl, onDisk)
            return
        }
        val request = ImageRequest.Builder(platformContext)
            .data(resolvedUrl)
            .size(1, 1)
            .memoryCachePolicy(CachePolicy.DISABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .apply { extras.set(READER_PAGE_IMAGE_EXTRA, true) }
            .build()
        try {
            // The body lands in the disk cache; the tiny bitmap it decodes to is dropped here.
            imageLoader.execute(request)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            mutex.withLock { failedDiskAheadUrls.add(resolvedUrl) }
            return
        }
        recordDiskAheadMetadata(chapterId, index, rawUrl, resolvedUrl, probeDiskEntry(resolvedUrl))
    }

    /**
     * Reads the size out of the file just downloaded, so the page's placeholder has the right height
     * before it is ever decoded, and books the bytes so the cache budget can evict them like any other
     * cached page — the evictor only knows what the ledger told it.
     */
    private suspend fun recordDiskAheadMetadata(
        chapterId: String,
        index: Int,
        rawUrl: String,
        resolvedUrl: String,
        entry: DiskEntry?,
    ) {
        val header = entry?.header ?: return
        mutex.withLock { recordAspectRatioLocked(rawUrl, pageAspectRatio(header.width, header.height)) }
        val bytes = entry.bytes
        if (bytes != null && bytes > 0L) {
            onPageImageCached?.invoke(chapterId, index, rawUrl, resolvedUrl, bytes, header.width, header.height)
        }
    }

    /**
     * One snapshot per page yields both the header bytes for the aspect ratio and the entry's encoded
     * size, and is closed before the caller suspends again. Null means the page is not on disk yet.
     */
    private suspend fun probeDiskEntry(key: String): DiskEntry? =
        kotlinx.coroutines.withContext(ioDispatcher) {
            val cache = imageLoader.diskCache ?: return@withContext null
            val snap = runCatching { cache.openSnapshot(key) }.getOrNull() ?: return@withContext null
            snap.use { snapshot ->
                // A file this reader cannot parse still counts as cached, just without a ratio.
                val header = runCatching {
                    // okio Source is not closeable through use() on every target.
                    val source = cache.fileSystem.source(snapshot.data)
                    try {
                        val buffer = Buffer()
                        source.read(buffer, HEADER_PROBE_BYTES)
                        imageHeaderSize(buffer.readByteArray())
                    } finally {
                        source.close()
                    }
                }.getOrNull()
                DiskEntry(
                    header = header,
                    bytes = cache.fileSystem.metadataOrNull(snapshot.data)?.size,
                )
            }
        }

    private suspend fun diskAheadNearLimit(): Boolean = kotlinx.coroutines.withContext(ioDispatcher) {
        val cache = imageLoader.diskCache ?: return@withContext false
        // The Coil cap is 8 GiB; the limit the user set is what actually gets enforced.
        val budget = diskBudgetBytes?.invoke()?.takeIf { it > 0L } ?: cache.maxSize
        budget > 0L && cache.size >= budget - (budget / 10L)
    }

    private fun shouldScheduleLocked(key: ReaderImageKey, isSpeculative: Boolean): Boolean {
        if (key in failedKeys) return false
        val current = states[key]
        if (current == null || current is PageImageState.Idle) {
            return key !in activeJobs
        }
        if (hdTilesEnabled && key in hdWindowKeys && current is PageImageState.Ready &&
            key in needsHdUpgrade && key !in hdJobs && key !in failedHdKeys
        ) {
            return true
        }
        return false
    }

    private suspend fun scheduleNextLockedCycle() {
        mutex.withLock {
            val gen = generation
            val ordered = lastPlan
            val centerKey = hdWindowKeys.firstOrNull()
            fun centerNeedsHdSlot(): Boolean {
                if (!hdTilesEnabled || centerKey == null) return false
                if (centerKey !in desiredKeys || centerKey in hdJobs || centerKey in failedKeys || centerKey in failedHdKeys) {
                    return false
                }
                val st = states[centerKey]
                return st !is PageImageState.Ready || centerKey in needsHdUpgrade
            }
            fun canLaunchHdJob(key: ReaderImageKey): Boolean {
                val limit = if (key == centerKey) {
                    MAX_HD_JOBS
                } else {
                    MAX_HD_JOBS - (if (centerNeedsHdSlot()) 1 else 0)
                }
                return hdJobs.size < limit
            }
            for (task in ordered) {
                if (task.key !in desiredKeys) continue
                if (states[task.key] == null) {
                    val cached = tileCache.get(task.key)
                    if (cached != null) {
                        tileCache.remove(task.key)
                        states[task.key] = cached
                        continue
                    }
                    val decoded = pageCache.remove(task.key)
                    if (decoded != null) {
                        states[task.key] = decoded
                        if (hdTilesEnabled && isHdSizeEligible(task.key, decoded.widthPx, decoded.heightPx)) {
                            needsHdUpgrade.add(task.key)
                        }
                    }
                }
                if (!shouldScheduleLocked(task.key, task.isSpeculative)) continue
                val isUpgrade = states[task.key] is PageImageState.Ready
                if (isUpgrade) {
                    if (!canLaunchHdJob(task.key)) continue
                    val ready = states[task.key] as? PageImageState.Ready ?: continue
                    val useCache = cacheEnabled
                    val diskKey = hdDiskKeys.remove(task.key)
                    launchHdTileJobLocked(
                        key = task.key,
                        startGen = gen,
                        cacheEnabled = useCache,
                        diskCacheKey = diskKey,
                        currentWidthPx = ready.widthPx,
                    )
                    continue
                }
                if (activeJobs.size >= MAX_ACTIVE_JOBS) continue
                if (task.isSpeculative) {
                    val runningSpec = activeJobs.values.count { it.isSpeculative }
                    if (runningSpec >= MAX_SPECULATIVE_JOBS) continue
                }
                if (!allowInsecureHttp && !isValidHttpsImageUrl(task.key.url)) {
                    states[task.key] = PageImageState.Error("Invalid image URL", is403Or404 = false)
                    failedKeys.add(task.key)
                    continue
                }
                if (!task.isSpeculative || task.key in hdWindowKeys) {
                    val cachedImage = imageLoader.memoryCache
                        ?.get(MemoryCache.Key(task.key.memoryCacheKey()))
                        ?.image
                    if (cachedImage != null && cachedImage.width > 0 && cachedImage.height > 0) {
                        states[task.key] = PageImageState.Ready(
                            image = cachedImage,
                            widthPx = cachedImage.width,
                            heightPx = cachedImage.height,
                            hdTiles = emptyList(),
                        )
                        recordAspectRatioLocked(task.key.url, pageAspectRatio(cachedImage.width, cachedImage.height))
                        if (hdTilesEnabled && isHdSizeEligible(task.key, cachedImage.width, cachedImage.height)) {
                            needsHdUpgrade.add(task.key)
                            if (task.key in hdWindowKeys && task.key !in failedHdKeys && canLaunchHdJob(task.key)) {
                                launchHdTileJobLocked(
                                    key = task.key,
                                    startGen = gen,
                                    cacheEnabled = cacheEnabled,
                                    diskCacheKey = hdDiskKeys.remove(task.key),
                                    currentWidthPx = cachedImage.width,
                                )
                            }
                        }
                        continue
                    }
                }
                states[task.key] = PageImageState.Loading
                val useCache = cacheEnabled
                val job = scope.launch {
                    runImageRequest(task.key, gen, useCache)
                }
                activeJobs[task.key] = RunningJob(
                    key = task.key,
                    isSpeculative = task.isSpeculative,
                    job = job,
                )
            }
            publishStatesLocked()
        }
    }

    private fun launchHdTileJobLocked(
        key: ReaderImageKey,
        startGen: Long,
        cacheEnabled: Boolean,
        diskCacheKey: String?,
        currentWidthPx: Int,
    ) {
        if (key in hdJobs) return
        val slot = slotByKey[key]
        val job = scope.launch {
            runHdTileDecode(
                key = key,
                startGen = startGen,
                slot = slot,
                cacheEnabled = cacheEnabled,
                diskCacheKey = diskCacheKey,
                currentWidthPx = currentWidthPx,
            )
        }
        hdJobs[key] = job
    }

    private suspend fun runHdTileDecode(
        key: ReaderImageKey,
        startGen: Long,
        slot: ReaderPageSlot?,
        cacheEnabled: Boolean,
        diskCacheKey: String?,
        currentWidthPx: Int,
    ) {
        var tiles: List<ImageBitmap> = emptyList()
        var cancelled = false
        var errored = false
        val localPath = if (slot != null) localPagePathResolver?.invoke(slot.chapterId, slot.index) else null
        val resolvedUrl = ImageUrls.resolve(key.url)
        try {
            tiles = if (localPath != null) {
                decodeHdWebtoonTiles(
                    source = localPath,
                    maxWidthPx = key.targetWidth,
                    currentRenderedWidthPx = currentWidthPx,
                    maxSingleHeightPx = key.targetHeight,
                    httpClient = httpClient,
                )
            } else {
                val resolvedDiskKey = diskCacheKey ?: if (cacheEnabled) resolvedUrl else null
                // The decode switches to the io dispatcher itself; only the snapshot open needs the hop.
                val snap = if (resolvedDiskKey != null) {
                    withContext(ioDispatcher) { imageLoader.diskCache?.openSnapshot(resolvedDiskKey) }
                } else {
                    null
                }
                if (snap != null) {
                    snap.use {
                        decodeHdWebtoonTiles(
                            source = it.data.toString(),
                            maxWidthPx = key.targetWidth,
                            currentRenderedWidthPx = currentWidthPx,
                            maxSingleHeightPx = key.targetHeight,
                            httpClient = httpClient,
                        )
                    }
                } else {
                    decodeHdWebtoonTiles(
                        source = resolvedUrl,
                        maxWidthPx = key.targetWidth,
                        currentRenderedWidthPx = currentWidthPx,
                        maxSingleHeightPx = key.targetHeight,
                        httpClient = httpClient,
                    )
                }
            }
        } catch (e: CancellationException) {
            cancelled = true
            throw e
        } catch (_: Throwable) {
            errored = true
            tiles = emptyList()
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                mutex.withLock {
                    hdJobs.remove(key)
                    var committed = false
                    if (tiles.isNotEmpty() && hdTilesEnabled && generation == startGen && key in desiredKeys) {
                        val current = states[key]
                        if (current is PageImageState.Ready) {
                            states[key] = current.copy(image = null, hdTiles = tiles)
                            needsHdUpgrade.remove(key)
                            committed = true
                            publishStatesLocked()
                        }
                    }
                    // Cancelled decodes stay marked so the next cycle relaunches them; finished
                    // failures are not retried on every plan update.
                    if (!committed && !cancelled) {
                        needsHdUpgrade.remove(key)
                        if (errored) failedHdKeys.add(key)
                    }
                }
            }
        }
        scheduleNextLockedCycle()
    }

    private suspend fun runImageRequest(
        key: ReaderImageKey,
        startGen: Long,
        cacheEnabled: Boolean,
    ) {
        var outcome: PageImageState? = null
        var diskCacheKeyForUpgrade: String? = null
        var readyAspectRatio: Float? = null
        val slot = mutex.withLock { slotByKey[key] }
        val localPath = if (slot != null) localPagePathResolver?.invoke(slot.chapterId, slot.index) else null
        val resolvedUrl = ImageUrls.resolve(key.url)
        try {
            val requestBuilder = ImageRequest.Builder(platformContext)
                .size(key.targetWidth, key.targetHeight)
                .scale(Scale.FIT)
                .precision(Precision.INEXACT)
                .memoryCacheKey(key.memoryCacheKey())
            if (localPath != null) {
                requestBuilder
                    .data(localPath)
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .memoryCachePolicy(CachePolicy.ENABLED)
            } else {
                val cachePolicy = if (cacheEnabled) CachePolicy.ENABLED else CachePolicy.DISABLED
                requestBuilder
                    .data(resolvedUrl)
                    .diskCachePolicy(cachePolicy)
                    .memoryCachePolicy(cachePolicy)
                requestBuilder.extras.set(READER_PAGE_IMAGE_EXTRA, true)
            }
            val request = requestBuilder.build()
            outcome = when (val result = imageLoader.execute(request)) {
                is SuccessResult -> {
                    val img = result.image
                    if (img.width > 0 && img.height > 0) {
                        readyAspectRatio = pageAspectRatio(img.width, img.height)
                    }
                    if (localPath == null && cacheEnabled && slot != null &&
                        result.dataSource != DataSource.MEMORY &&
                        (result.diskCacheKey != null || result.dataSource == DataSource.NETWORK || result.dataSource == DataSource.DISK)
                    ) {
                        val diskKey = result.diskCacheKey ?: resolvedUrl
                        val lookup = diskSizeLookup
                        val bytes = if (lookup != null) {
                            kotlinx.coroutines.withContext(ioDispatcher) {
                                lookup.invoke(diskKey)
                            }
                        } else {
                            null
                        }
                        if (bytes != null && bytes > 0L) {
                            onPageImageCached?.invoke(
                                slot.chapterId,
                                slot.index,
                                key.url,
                                diskKey,
                                bytes,
                                img.width,
                                img.height,
                            )
                        }
                    }
                    diskCacheKeyForUpgrade = result.diskCacheKey
                    PageImageState.Ready(
                        image = img,
                        widthPx = img.width.coerceAtLeast(1),
                        heightPx = img.height.coerceAtLeast(1),
                        hdTiles = emptyList(),
                    )
                }
                is ErrorResult -> {
                    val t = result.throwable
                    if (t is CancellationException) throw t
                    val code = (t as? HttpException)?.response?.code
                    val is403Or404 = code == 403 || code == 404
                    val msg = if (code != null) "Page failed to load ($code)" else "Page failed to load"
                    PageImageState.Error(msg, is403Or404 = is403Or404)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val code = (t as? HttpException)?.response?.code
            val is403Or404 = code == 403 || code == 404
            outcome = PageImageState.Error("Page failed to load", is403Or404 = is403Or404)
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                mutex.withLock {
                    activeJobs.remove(key)
                    val finalOutcome = outcome
                    val ratio = readyAspectRatio
                    if (finalOutcome is PageImageState.Ready && ratio != null) {
                        recordAspectRatioLocked(key.url, ratio)
                    }
                    if (finalOutcome != null && generation == startGen && key in desiredKeys) {
                        states[key] = finalOutcome
                        if (finalOutcome is PageImageState.Error) {
                            failedKeys.add(key)
                        } else if (finalOutcome is PageImageState.Ready &&
                            hdTilesEnabled &&
                            isHdSizeEligible(key, finalOutcome.widthPx, finalOutcome.heightPx)
                        ) {
                            needsHdUpgrade.add(key)
                            if (diskCacheKeyForUpgrade != null) {
                                hdDiskKeys[key] = diskCacheKeyForUpgrade
                            }
                        }
                    } else if (states[key] is PageImageState.Loading) {
                        states.remove(key)
                    }
                    publishStatesLocked()
                }
            }
        }
        scheduleNextLockedCycle()
    }

    /** A resized bucket makes the keys the old plan held unreachable: drop what Coil still holds for them. */
    private fun purgeResizedMemoryCacheKeysLocked() {
        // A retained page of the old size can never be re-seeded, so it only wastes RAM.
        pageCache.clear()
        val cache = imageLoader.memoryCache ?: return
        for (key in states.keys) cache.remove(MemoryCache.Key(key.memoryCacheKey()))
        for (key in tileCache.keys) cache.remove(MemoryCache.Key(key.memoryCacheKey()))
    }

    private fun publishStatesLocked() {
        rebuildPerKeyStatesLocked()
        updateLiveTileStatsLocked()
        if (lastPublishedStates != states) {
            val snapshot = LinkedHashMap(states)
            lastPublishedStates = snapshot
            _pageStates.value = snapshot
        }
    }

    // Reuses registered flows so each page keeps one stable StateFlow across publishes. The map is
    // only rebuilt when a key joins or leaves it; otherwise the flows are updated in place.
    private fun rebuildPerKeyStatesLocked() {
        val current = perKeyStates
        if (perKeyKeysChangedLocked(current)) {
            val next = HashMap<ReaderImageKey, MutableStateFlow<PageImageState>>(
                maxOf(current.size, states.size + desiredKeys.size + tileCache.keys.size),
            )
            for ((key, flow) in current) {
                if (key in states || key in desiredKeys || key in tileCache.keys || flow.subscriptionCount.value > 0) {
                    next[key] = flow
                } else {
                    flow.value = PageImageState.Idle
                }
            }
            for (key in states.keys) {
                next.getOrPut(key) { MutableStateFlow(PageImageState.Idle) }
            }
            for (key in desiredKeys) {
                next.getOrPut(key) { MutableStateFlow(PageImageState.Idle) }
            }
            for (key in tileCache.keys) {
                next.getOrPut(key) { MutableStateFlow(PageImageState.Idle) }
            }
            perKeyStates = next
            _perKeyRegistryVersion.value += 1
        }
        for ((key, flow) in perKeyStates) {
            flow.value = states[key] ?: PageImageState.Idle
        }
    }

    private fun perKeyKeysChangedLocked(current: Map<ReaderImageKey, MutableStateFlow<PageImageState>>): Boolean {
        for ((key, flow) in current) {
            if (key in states || key in desiredKeys || key in tileCache.keys) continue
            if (flow.subscriptionCount.value > 0) continue
            return true
        }
        for (key in states.keys) if (key !in current) return true
        for (key in desiredKeys) if (key !in current) return true
        for (key in tileCache.keys) if (key !in current) return true
        return false
    }

    // Single choke point: every mutation of `states` calls publishStatesLocked.
    private fun updateLiveTileStatsLocked() {
        var pages = 0
        var tiles = 0
        var bytes = 0L
        for (state in states.values) {
            val ready = state as? PageImageState.Ready ?: continue
            if (ready.hdTiles.isEmpty()) continue
            pages++
            tiles += ready.hdTiles.size
            for (tile in ready.hdTiles) {
                bytes += tile.width.toLong() * tile.height.toLong() * 4L
            }
        }
        // Cached tiles count too; a key displayed and cached at once is counted once.
        for ((key, ready) in tileCache.entriesView) {
            if (key in states) continue
            pages++
            tiles += ready.hdTiles.size
            for (tile in ready.hdTiles) {
                bytes += tile.width.toLong() * tile.height.toLong() * 4L
            }
        }
        val next = ReaderLiveTileStats(pages = pages, tiles = tiles, estimatedBytes = bytes)
        if (_liveTiles.value != next) _liveTiles.value = next
    }

    private fun recordAspectRatioLocked(url: String, ratio: Float) {
        val previous = aspectRatiosByUrl.remove(url)
        aspectRatiosByUrl[url] = ratio
        if (previous == ratio) return
        while (aspectRatiosByUrl.size > MAX_ASPECT_RATIO_ENTRIES) {
            val iter = aspectRatiosByUrl.entries.iterator()
            if (!iter.hasNext()) break
            iter.next()
            iter.remove()
        }
        aspectRatios = LinkedHashMap(aspectRatiosByUrl)
        _aspectRatioVersion.value += 1
    }
}

/** RGBA bytes of the decoded HD tile set, so the LRU charges what the tiles really hold. */
private fun tileBytes(ready: PageImageState.Ready): Long {
    var bytes = 0L
    for (tile in ready.hdTiles) bytes += tile.width.toLong() * tile.height.toLong() * 4L
    return bytes
}

/** RGBA bytes of the base image; an HD-committed page keeps none of it. */
private fun pageBytes(ready: PageImageState.Ready): Long =
    if (ready.image == null) 0L else ready.widthPx.toLong() * ready.heightPx.toLong() * 4L

/**
 * LRU of decoded images, bounded by their estimated pixel bytes, so a page that scrolls off keeps
 * its pixels cached instead of re-decoding on the way back. Recency is tracked by insertion order
 * in a plain [LinkedHashMap] (the access-order constructor is JVM-only). An entry weighing zero
 * bytes ([tileBytes] without tiles, [pageBytes] on an HD-only page) is not retained.
 */
private class DecodedImageCache(
    private val budgetBytes: Long,
    private val bytesOf: (PageImageState.Ready) -> Long,
) {
    private val entries = LinkedHashMap<ReaderImageKey, PageImageState.Ready>()
    private var totalBytes = 0L

    // Insertion order is recency: hits are removed and reinserted as most-recently-used.
    fun get(key: ReaderImageKey): PageImageState.Ready? {
        val value = entries.remove(key) ?: return null
        entries[key] = value
        return value
    }

    fun put(key: ReaderImageKey, ready: PageImageState.Ready) {
        val bytes = bytesOf(ready)
        if (bytes <= 0L) return
        entries.remove(key)?.let { totalBytes -= bytesOf(it) }
        entries[key] = ready
        totalBytes += bytes
        trim()
    }

    fun remove(key: ReaderImageKey): PageImageState.Ready? {
        val removed = entries.remove(key) ?: return null
        totalBytes -= bytesOf(removed)
        return removed
    }

    fun clear() {
        entries.clear()
        totalBytes = 0L
    }

    val keys: Set<ReaderImageKey> get() = entries.keys
    val entriesView: Map<ReaderImageKey, PageImageState.Ready> get() = entries
    val stats: Pair<Int, Long> get() = entries.size to totalBytes

    private fun trim() {
        while (totalBytes > budgetBytes && entries.isNotEmpty()) {
            val eldest = entries.keys.first()
            totalBytes -= bytesOf(entries.remove(eldest)!!)
        }
    }
}

/** Header probe budget: room for any single JPEG APPn segment that precedes the frame header. */
private const val HEADER_PROBE_BYTES = 131_072L

/** Pages from the start of a list that cover one screen at [widthPx]; at least one. */
internal fun pagesInOneScreen(
    pages: List<String>,
    widthPx: Int,
    screenPx: Int,
    ratios: Map<String, Float>,
    maxPages: Int,
): Int {
    var covered = 0f
    var count = 0
    while (count < maxPages && count < pages.size && covered < screenPx) {
        val ratio = ratios[pages[count]] ?: WEBTOON_PLACEHOLDER_RATIO
        covered += (widthPx / ratio).coerceAtLeast(1f)
        count++
    }
    return count.coerceAtLeast(1)
}

/** First page kept above the viewport: one screen's worth, one page when sizes are still unknown. */
internal fun webtoonBehindStart(
    pages: List<String>,
    firstVisibleIndex: Int,
    widthPx: Int,
    behindPx: Int,
    ratios: Map<String, Float>,
    maxPages: Int,
): Int {
    var start = firstVisibleIndex
    val limit = maxOf(0, start - maxPages)
    var remaining = behindPx.toFloat()
    // The first step is unconditional: the page straddling the viewport top is always kept, whatever it measures.
    while (start > limit && (start == firstVisibleIndex || remaining > 0f)) {
        val ratio = ratios[pages[start - 1]] ?: WEBTOON_PLACEHOLDER_RATIO
        remaining -= (widthPx / ratio).coerceAtLeast(1f)
        start--
    }
    return start
}
