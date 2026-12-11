package com.masfana.fanacumik.reader

import androidx.compose.ui.graphics.ImageBitmap
import coil3.EventListener
import coil3.Extras
import coil3.Image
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
import okio.Buffer

internal val READER_PAGE_IMAGE_EXTRA = Extras.Key(default = false)

internal data class ReaderImageKey(
    val url: String,
    val targetWidth: Int,
    val targetHeight: Int,
) {
    // Keys sit in several maps; cache the hash the data class would recompute on every lookup.
    private val keyHash: Int = 31 * (31 * url.hashCode() + targetWidth) + targetHeight

    override fun hashCode(): Int = keyHash

    fun memoryCacheKey(): String = "img|w=$targetWidth|h=$targetHeight|$url"
}

internal data class ReaderPageSlot(
    val chapterId: String,
    val index: Int,
)

internal sealed interface PageImageState {
    data object Idle : PageImageState
    data object Loading : PageImageState
    data class Ready(
        val image: Image?,
        val widthPx: Int,
        val heightPx: Int,
        val hdTiles: List<ImageBitmap> = emptyList(),
    ) : PageImageState

    data class Error(
        val message: String,
        val is403Or404: Boolean,
    ) : PageImageState
}

/** Decoded HD tiles currently held in RAM by the controller. Distinct from the encoded disk cache. */
internal data class ReaderLiveTileStats(
    val pages: Int,
    val tiles: Int,
    /** Estimate at 4 bytes per pixel (ARGB8888). */
    val estimatedBytes: Long,
) {
    companion object {
        val EMPTY = ReaderLiveTileStats(pages = 0, tiles = 0, estimatedBytes = 0L)
    }
}

internal data class ImageTargetSize(
    val width: Int,
    val height: Int,
)

internal fun computeBucketedImageSize(
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    mode: ReaderMode,
): ImageTargetSize {
    val safeW = viewportWidthPx.coerceAtLeast(128)
    val safeH = viewportHeightPx.coerceAtLeast(128)
    val bucketW = (((safeW + 127) / 128) * 128).coerceIn(128, 2048)
    val maxAreaHeight = (4_194_304 / bucketW).coerceIn(128, 4096)
    val targetH = when (mode) {
        ReaderMode.WEBTOON -> maxAreaHeight
        ReaderMode.PAGED_RTL, ReaderMode.PAGED_LTR -> {
            val bucketH = (((safeH + 127) / 128) * 128).coerceAtLeast(128)
            minOf(maxAreaHeight, bucketH)
        }
    }
    return ImageTargetSize(width = bucketW, height = targetH)
}

internal class ReaderImageController(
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

        /** Index range the decode window already covers below the viewport. */
        private const val DISK_AHEAD_WINDOW = 3
        private const val DISK_AHEAD_YIELD_MS = 25L
        /** Pages past the viewport whose pixel size is read from a ranged request, and how far ahead. */
        private const val PROBE_START_OFFSET = 1
        private const val PROBE_WINDOW = 40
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

    private val mutex = Mutex()
    private val activeJobs = LinkedHashMap<ReaderImageKey, RunningJob>()
    private val hdJobs = LinkedHashMap<ReaderImageKey, Job>()
    private val states = LinkedHashMap<ReaderImageKey, PageImageState>()
    private val tileCache = DecodedTileCache(decodedTileCacheBudgetBytes())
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
    private var lastViewportCenterIndex: Float = Float.NaN
    private var lastHdTilesEnabled: Boolean = false
    private var hdWindowKeys: LinkedHashSet<ReaderImageKey> = LinkedHashSet()
    private var lastTargetSize: ImageTargetSize? = null
    private var lastPrefetchEnabled: Boolean = false
    private var lastNextChapterId: String? = null
    private var lastNextChapterPages: List<String>? = null
    private var diskAheadJob: Job? = null
    private var diskAheadToken: Int = 0
    private var probeJob: Job? = null
    private var probeToken: Int = 0
    private var probeCursor: Int = 0
    private var probeChapterId: String? = null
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
    ) {
        mutex.withLock {
            // A plan older than the last applied one is dropped here, before it builds any task.
            if (sequence <= lastAppliedSequence) return
            if (currentChapterId == chapterId &&
                lastPlanPages === pages &&
                lastVisibleIndices == visibleIndices &&
                lastViewportCenterIndex == viewportCenterIndex &&
                lastTargetSize == targetSize &&
                lastPrefetchEnabled == prefetchEnabled &&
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
                val speculativeIndices = buildList {
                    for (offset in 1..3) {
                        val f = maxVisible + offset
                        if (f in pages.indices) add(f)
                    }
                    val b = minVisible - 1
                    if (b in pages.indices) add(b)
                }
                for (idx in speculativeIndices) {
                    val key = ReaderImageKey(pages[idx], targetSize.width, targetSize.height)
                    if (seenKeys.add(key)) {
                        slotAssignments[key] = ReaderPageSlot(chapterId, idx)
                        tasks.add(PlannedTask(key, isSpeculative = true, priority = prio++))
                    }
                }
            }
        }

        val nextPage1Url = nextChapterPages?.firstOrNull()
        if (prefetchEnabled && nextChapterId != null && nextPage1Url != null) {
            val key = ReaderImageKey(nextPage1Url, targetSize.width, targetSize.height)
            if (seenKeys.add(key)) {
                slotAssignments[key] = ReaderPageSlot(nextChapterId, 0)
                tasks.add(PlannedTask(key, isSpeculative = true, priority = 10_000))
            }
        }

        val jobsToCancel = ArrayList<Job>()
        mutex.withLock {
            if (sequence <= lastAppliedSequence) return
            lastAppliedSequence = sequence
            if (currentChapterId == chapterId &&
                desiredKeys == seenKeys &&
                lastPlan == tasks &&
                hdWindowKeys == nextHdWindowKeys &&
                tasks.none { shouldScheduleLocked(it.key, it.isSpeculative) }
            ) {
                lastViewportCenterIndex = viewportCenterIndex
                lastHdTilesEnabled = hdTilesEnabled
                armDiskAheadLocked(chapterId, lastPlanPages ?: pages, lastNextChapterId, lastNextChapterPages, generation)
                armAspectProbesLocked(chapterId, lastPlanPages ?: pages, visibleIndices, prefetchEnabled, generation)
                return
            }
            if (currentChapterId != chapterId) {
                currentChapterId = chapterId
                retryManifestRefreshedSlots.clear()
                failedKeys.removeAll { it !in seenKeys }
                failedHdKeys.removeAll { it !in seenKeys }
            }
            this.cacheEnabled = cacheEnabled
            lastPlanPages = pages
            lastVisibleIndices = if (visibleIndices.isEmpty()) emptyList() else ArrayList(visibleIndices)
            lastViewportCenterIndex = viewportCenterIndex
            lastTargetSize = targetSize
            lastPrefetchEnabled = prefetchEnabled
            lastNextChapterId = nextChapterId
            lastNextChapterPages = nextChapterPages
            lastHdTilesEnabled = hdTilesEnabled
            desiredKeys = seenKeys
            hdWindowKeys = nextHdWindowKeys
            lastPlan = tasks
            slotByKey.putAll(slotAssignments)
            slotByKey.keys.retainAll(desiredKeys + activeJobs.keys + hdJobs.keys)

            // Promote in-flight speculative jobs that became foreground
            val fgKeys = tasks.filter { !it.isSpeculative }.map { it.key }.toSet()
            for ((k, running) in activeJobs) {
                if (k in fgKeys) {
                    running.isSpeculative = false
                }
            }

            // Remove entries outside desired slots; decoded tiles go to the LRU, not the bin
            val stateIter = states.entries.iterator()
            while (stateIter.hasNext()) {
                val (k, v) = stateIter.next()
                if (k !in desiredKeys) {
                    if (v is PageImageState.Ready && v.hdTiles.isNotEmpty()) tileCache.put(k, v)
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
            armDiskAheadLocked(chapterId, pages, nextChapterId, nextChapterPages, generation)
            armAspectProbesLocked(chapterId, pages, visibleIndices, prefetchEnabled, generation)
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
    suspend fun cancelInFlightKeepDisplayedReady() {
        val jobsToCancel: List<Job>
        mutex.withLock {
            generation += 1L
            lastPlanPages = null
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

    private fun diskAheadStartIndex(total: Int): Int {
        if (total <= 0) return 0
        val maxVisible = lastVisibleIndices.maxOrNull() ?: return total
        return (maxVisible + DISK_AHEAD_WINDOW + 1).coerceIn(0, total)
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
    ) {
        val total = pages.size + diskAheadExtraCount(nextChapterId, nextChapterPages)
        if (!lastPrefetchEnabled || !cacheEnabled || total <= 0) {
            stopDiskAheadLocked()
            return
        }
        // At a chapter boundary the window has no pages left to cover, so the queue starts at the next
        // chapter's first page; desiredKeys already owns page one there, so it is fetched only once.
        val start = minOf(diskAheadStartIndex(total), pages.size)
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

    /**
     * Reads the pixel size of the pages just past the viewport with a ranged request, so a webtoon
     * placeholder reserves the page's real height and the strip stops jumping when the page lands.
     * Webtoon only: the paged reader draws a whole page per screen and its placeholder is the viewport.
     * Prefetch only: the queue that fills the cache records each page's size as it lands, so probing
     * beside it would just add ranged requests competing with those downloads. With prefetch off
     * (mobile data), nothing else fetches ahead and this is the only way the size is known in time.
     */
    private fun armAspectProbesLocked(
        chapterId: String,
        pages: List<String>,
        visibleIndices: List<Int>,
        prefetchEnabled: Boolean,
        gen: Long,
    ) {
        if (prefetchEnabled || !hdTilesEnabled || httpClient == null) {
            stopAspectProbesLocked()
            return
        }
        val start = (visibleIndices.maxOrNull() ?: return) + PROBE_START_OFFSET
        if (probeChapterId != chapterId) {
            stopAspectProbesLocked()
            probeChapterId = chapterId
            probeCursor = start
        } else if (start > probeCursor) {
            // Pages behind the viewport were already probed on the way down.
            probeCursor = start
        }
        if (probeJob == null && probeCursor <= pages.lastIndex) {
            val token = ++probeToken
            val from = probeCursor
            probeJob = scope.launch { runAspectProbes(token, gen, pages, from) }
        }
    }

    private fun stopAspectProbesLocked() {
        probeJob?.cancel()
        probeJob = null
        probeToken += 1
    }

    private suspend fun runAspectProbes(token: Int, gen: Long, pages: List<String>, from: Int) {
        val limit = minOf(pages.size, from + PROBE_WINDOW)
        var cursor = from
        try {
            while (cursor < limit) {
                if (generation != gen) return
                val end = minOf(cursor + MAX_PROBE_JOBS - 1, limit - 1)
                coroutineScope {
                    for (i in cursor..end) {
                        val url = pages[i]
                        val known = mutex.withLock {
                            url in probedUrls || aspectRatiosByUrl.containsKey(url) || states.keys.any { it.url == url }
                        }
                        if (!known) launch { probeAspectRatio(token, gen, url) }
                    }
                }
                cursor = end + 1
                mutex.withLock { if (probeToken == token) probeCursor = cursor }
            }
        } finally {
            mutex.withLock {
                if (probeToken == token) {
                    probeJob = null
                    probeCursor = maxOf(probeCursor, cursor)
                }
            }
        }
    }

    private suspend fun probeAspectRatio(token: Int, gen: Long, rawUrl: String) {
        val client = httpClient ?: return
        if (!allowInsecureHttp && !isValidHttpsImageUrl(rawUrl)) return
        val header = runCatching { readRemoteHeaderSize(client, ImageUrls.resolve(rawUrl)) }.getOrNull()
        mutex.withLock {
            if (probeToken != token || generation != gen) return@withLock
            if (probedUrls.size >= MAX_PROBED_URLS) probedUrls.clear()
            probedUrls.add(rawUrl)
            // A page already decoded recorded its own ratio; its placeholder is exact either way.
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
        val cached = kotlinx.coroutines.withContext(ioDispatcher) {
            runCatching { imageLoader.diskCache?.openSnapshot(resolvedUrl)?.use { true } ?: false }
                .getOrDefault(false)
        }
        if (cached) {
            recordDiskAheadMetadata(chapterId, index, rawUrl, resolvedUrl)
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
        recordDiskAheadMetadata(chapterId, index, rawUrl, resolvedUrl)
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
    ) {
        val header = readDiskHeaderSize(resolvedUrl) ?: return
        mutex.withLock { recordAspectRatioLocked(rawUrl, pageAspectRatio(header.width, header.height)) }
        val bytes = diskSizeLookup?.let { lookup ->
            kotlinx.coroutines.withContext(ioDispatcher) { lookup.invoke(resolvedUrl) }
        }
        if (bytes != null && bytes > 0L) {
            onPageImageCached?.invoke(chapterId, index, rawUrl, resolvedUrl, bytes, header.width, header.height)
        }
    }

    private suspend fun readDiskHeaderSize(key: String): ImageHeaderSize? =
        kotlinx.coroutines.withContext(ioDispatcher) {
            val cache = imageLoader.diskCache ?: return@withContext null
            runCatching {
                cache.openSnapshot(key)?.use { snap ->
                    // okio Source is not closeable through use() on every target.
                    val source = cache.fileSystem.source(snap.data)
                    val probe = try {
                        val buffer = Buffer()
                        source.read(buffer, HEADER_PROBE_BYTES)
                        buffer.readByteArray()
                    } finally {
                        source.close()
                    }
                    imageHeaderSize(probe)
                }
            }.getOrNull()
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
            val ordered = lastPlan.sortedWith(
                compareBy<PlannedTask> { it.isSpeculative }.thenBy { it.priority },
            )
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
            tiles = kotlinx.coroutines.withContext(ioDispatcher) {
                if (localPath != null) {
                    decodeHdWebtoonTiles(
                        source = localPath,
                        maxWidthPx = key.targetWidth,
                        currentRenderedWidthPx = currentWidthPx,
                        maxSingleHeightPx = key.targetHeight,
                        httpClient = httpClient,
                    )
                } else {
                    val resolvedDiskKey = diskCacheKey ?: if (cacheEnabled) resolvedUrl else null
                    val snap = if (resolvedDiskKey != null) {
                        imageLoader.diskCache?.openSnapshot(resolvedDiskKey)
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

    private fun publishStatesLocked() {
        rebuildPerKeyStatesLocked()
        updateLiveTileStatsLocked()
        if (lastPublishedStates != states) {
            val snapshot = LinkedHashMap(states)
            lastPublishedStates = snapshot
            _pageStates.value = snapshot
        }
    }

    // Reuses registered flows so each page keeps one stable StateFlow across publishes.
    private fun rebuildPerKeyStatesLocked() {
        val current = perKeyStates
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
        for ((key, flow) in next) {
            flow.value = states[key] ?: PageImageState.Idle
        }
        val keysChanged = next.keys != current.keys
        perKeyStates = next
        if (keysChanged) {
            _perKeyRegistryVersion.value += 1
        }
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
        if (previous != ratio) _aspectRatioVersion.value += 1
        while (aspectRatiosByUrl.size > MAX_ASPECT_RATIO_ENTRIES) {
            val iter = aspectRatiosByUrl.entries.iterator()
            if (!iter.hasNext()) break
            iter.next()
            iter.remove()
        }
        aspectRatios = LinkedHashMap(aspectRatiosByUrl)
    }
}

/**
 * LRU of decoded HD tile sets, bounded by estimated pixel bytes, so a page that scrolls off keeps
 * its tiles cached instead of re-decoding on the way back. Recency is tracked by insertion order
 * in a plain [LinkedHashMap] (the access-order constructor is JVM-only).
 */
private class DecodedTileCache(private val budgetBytes: Long) {
    private val entries = LinkedHashMap<ReaderImageKey, PageImageState.Ready>()
    private var totalBytes = 0L

    private fun bytesOf(ready: PageImageState.Ready): Long {
        var bytes = 0L
        for (tile in ready.hdTiles) bytes += tile.width.toLong() * tile.height.toLong() * 4L
        return bytes
    }

    // Insertion order is recency: hits are removed and reinserted as most-recently-used.
    fun get(key: ReaderImageKey): PageImageState.Ready? {
        val value = entries.remove(key) ?: return null
        entries[key] = value
        return value
    }

    fun put(key: ReaderImageKey, ready: PageImageState.Ready) {
        if (ready.hdTiles.isEmpty()) return
        entries.remove(key)?.let { totalBytes -= bytesOf(it) }
        entries[key] = ready
        totalBytes += bytesOf(ready)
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

internal data class ImageHeaderSize(val width: Int, val height: Int) {
    val aspectRatio: Float get() = width.toFloat() / height.toFloat()
}

/** A source can slice a page into a sliver a few pixels tall; an unbounded ratio would reserve
 *  absurd space in the strip, so the placeholder and the recorded size share these bounds. */
private const val MIN_PAGE_ASPECT_RATIO = 0.05f
private const val MAX_PAGE_ASPECT_RATIO = 30f

internal fun pageAspectRatio(widthPx: Int, heightPx: Int): Float =
    (widthPx.toFloat() / heightPx.toFloat()).coerceIn(MIN_PAGE_ASPECT_RATIO, MAX_PAGE_ASPECT_RATIO)

/**
 * Reads the pixel size out of a PNG or JPEG header only. EXIF rotation is not applied, so a rotated
 * source keeps its unrotated ratio until its own decode records the real one. Other formats give null.
 */
internal fun imageHeaderSize(bytes: ByteArray): ImageHeaderSize? {
    if (bytes.size >= 24 &&
        bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
    ) {
        return sizeOrNull(readIntBe(bytes, 16), readIntBe(bytes, 20))
    }
    if (bytes.size >= 4 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) {
        var i = 2
        while (i + 1 < bytes.size) {
            if (bytes[i] != 0xFF.toByte()) {
                i += 1
                continue
            }
            val marker = bytes[i + 1].toInt() and 0xFF
            // A fill byte is the prefix of the real marker that follows it.
            if (marker == 0xFF) {
                i += 1
                continue
            }
            // Standalone markers carry no payload, so there is no length to skip.
            if (marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD8) {
                i += 2
                continue
            }
            if (marker == 0xD9 || marker == 0xDA) return null
            if (i + 3 >= bytes.size) return null
            // JPEG fields are 16 bit, unlike the 32 bit PNG fields.
            val length = readShortBe(bytes, i + 2)
            if (length < 2) return null
            // Any SOFn frame header, except DHT (C4), JPG (C8) and DAC (CC).
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                if (i + 9 >= bytes.size) return null
                return sizeOrNull(readShortBe(bytes, i + 7), readShortBe(bytes, i + 5))
            }
            i += 2 + length
        }
    }
    return null
}

private fun readShortBe(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

private fun readIntBe(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0xFF) shl 24) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
        (bytes[offset + 3].toInt() and 0xFF)

private fun sizeOrNull(width: Int, height: Int): ImageHeaderSize? =
    if (width > 0 && height > 0) ImageHeaderSize(width, height) else null
