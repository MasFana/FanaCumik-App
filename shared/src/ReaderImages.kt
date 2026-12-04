package com.masfana.fanacumik

import androidx.compose.ui.graphics.ImageBitmap
import coil3.EventListener
import coil3.Extras
import coil3.decode.DataSource
import coil3.Image
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.network.HttpException
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import io.ktor.client.HttpClient
import coil3.size.Precision
import coil3.size.Scale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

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

internal expect suspend fun decodeHdWebtoonTiles(
    source: String,
    maxWidthPx: Int,
    currentRenderedWidthPx: Int,
    maxSingleHeightPx: Int,
    httpClient: HttpClient? = null,
): List<ImageBitmap>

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
) {
    companion object {
        const val MAX_ACTIVE_JOBS = 2
        const val MAX_SPECULATIVE_JOBS = 1
        private const val MAX_ASPECT_RATIO_ENTRIES = 256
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
    private val failedKeys = HashSet<ReaderImageKey>()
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
    private var lastTargetSize: ImageTargetSize? = null
    private var lastPrefetchEnabled: Boolean = false
    private var lastNextChapterId: String? = null
    private var lastNextChapterFirstPageUrl: String? = null
    private val aspectRatiosByUrl = LinkedHashMap<String, Float>()
    @Volatile
    private var aspectRatios: Map<String, Float> = emptyMap()

    private val _pageStates = MutableStateFlow<Map<ReaderImageKey, PageImageState>>(emptyMap())
    private var cacheEnabled: Boolean = true
    val pageStates: StateFlow<Map<ReaderImageKey, PageImageState>> = _pageStates.asStateFlow()

    fun cachedAspectRatio(url: String): Float? = aspectRatios[url]

    suspend fun updatePlan(
        chapterId: String,
        pages: List<String>,
        visibleIndices: List<Int>,
        viewportCenterIndex: Float,
        targetSize: ImageTargetSize,
        prefetchEnabled: Boolean,
        nextChapterId: String?,
        nextChapterFirstPageUrl: String?,
        cacheEnabled: Boolean = true,
    ) {
        mutex.withLock {
            if (currentChapterId == chapterId &&
                lastPlanPages === pages &&
                lastVisibleIndices == visibleIndices &&
                lastTargetSize == targetSize &&
                lastPrefetchEnabled == prefetchEnabled &&
                lastNextChapterId == nextChapterId &&
                lastNextChapterFirstPageUrl == nextChapterFirstPageUrl &&
                this.cacheEnabled == cacheEnabled
            ) {
                return
            }
        }
        val tasks = ArrayList<PlannedTask>()
        val seenKeys = HashSet<ReaderImageKey>()
        val slotAssignments = HashMap<ReaderImageKey, ReaderPageSlot>()

        if (pages.isNotEmpty() && visibleIndices.isNotEmpty()) {
            val sortedVisible = visibleIndices
                .filter { it in pages.indices }
                .distinct()
                .sortedBy { kotlin.math.abs(it - viewportCenterIndex) }

            var prio = 0
            for (idx in sortedVisible) {
                val key = ReaderImageKey(pages[idx], targetSize.width, targetSize.height)
                if (seenKeys.add(key)) {
                    slotAssignments[key] = ReaderPageSlot(chapterId, idx)
                    tasks.add(PlannedTask(key, isSpeculative = false, priority = prio++))
                }
            }

            if (prefetchEnabled) {
                val maxVisible = sortedVisible.max()
                val minVisible = sortedVisible.min()
                val speculativeIndices = buildList {
                    for (offset in 1..2) {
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

        if (prefetchEnabled && nextChapterId != null && nextChapterFirstPageUrl != null) {
            val key = ReaderImageKey(nextChapterFirstPageUrl, targetSize.width, targetSize.height)
            if (seenKeys.add(key)) {
                slotAssignments[key] = ReaderPageSlot(nextChapterId, 0)
                tasks.add(PlannedTask(key, isSpeculative = true, priority = 10_000))
            }
        }

        val jobsToCancel = ArrayList<Job>()
        mutex.withLock {
            if (currentChapterId == chapterId &&
                desiredKeys == seenKeys &&
                lastPlan == tasks &&
                tasks.none { !it.isSpeculative && shouldScheduleLocked(it.key, isSpeculative = false) }
            ) {
                return
            }
            if (currentChapterId != chapterId) {
                currentChapterId = chapterId
                retryManifestRefreshedSlots.clear()
                failedKeys.removeAll { it !in seenKeys }
            }
            this.cacheEnabled = cacheEnabled
            lastPlanPages = pages
            lastVisibleIndices = if (visibleIndices.isEmpty()) emptyList() else ArrayList(visibleIndices)
            lastTargetSize = targetSize
            lastPrefetchEnabled = prefetchEnabled
            lastNextChapterId = nextChapterId
            lastNextChapterFirstPageUrl = nextChapterFirstPageUrl
            desiredKeys = seenKeys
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

            // Remove completed/errored entries outside desired slots (keep only in Coil cache)
            val stateIter = states.keys.iterator()
            while (stateIter.hasNext()) {
                val k = stateIter.next()
                if (k !in desiredKeys) {
                    stateIter.remove()
                    failedKeys.remove(k)
                    needsHdUpgrade.remove(k)
                    hdDiskKeys.remove(k)
                }
            }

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
                if (k !in desiredKeys) {
                    hdIter.remove()
                    jobsToCancel.add(job)
                }
            }

            // If foreground needs a slot and a speculative job is occupying capacity, cancel speculative
            val pendingFgCount = tasks.count { !it.isSpeculative && shouldScheduleLocked(it.key, isSpeculative = false) }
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
            val stateIter = states.keys.iterator()
            while (stateIter.hasNext()) {
                val k = stateIter.next()
                if (k !in desiredKeys) {
                    stateIter.remove()
                    failedKeys.remove(k)
                    needsHdUpgrade.remove(k)
                    hdDiskKeys.remove(k)
                }
            }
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
            needsHdUpgrade.remove(currentKey)
            needsHdUpgrade.remove(resolvedKey)
            hdDiskKeys.remove(currentKey)
            hdDiskKeys.remove(resolvedKey)
            states.remove(currentKey)
            states.remove(resolvedKey)
            if (resolvedKey != currentKey) {
                desiredKeys = (desiredKeys - currentKey) + resolvedKey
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
    }

    suspend fun cancelAllAndClearState() {
        val jobsToCancel: List<Job>
        mutex.withLock {
            generation += 1L
            lastPlanPages = null
            lastPlan = emptyList()
            desiredKeys = emptySet()
            jobsToCancel = activeJobs.values.map { it.job } + hdJobs.values
            activeJobs.clear()
            hdJobs.clear()
            needsHdUpgrade.clear()
            hdDiskKeys.clear()
            retryManifestRefreshedSlots.clear()
            slotByKey.clear()
            states.clear()
            publishStatesLocked()
        }
        for (job in jobsToCancel) {
            job.cancelAndJoin()
        }
    }

    private fun shouldScheduleLocked(key: ReaderImageKey, isSpeculative: Boolean): Boolean {
        if (key in failedKeys) return false
        val current = states[key]
        if (current == null || current is PageImageState.Idle) {
            return key !in activeJobs
        }
        if (!isSpeculative && current is PageImageState.Ready && key in needsHdUpgrade && key !in hdJobs) {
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
            for (task in ordered) {
                if (task.key !in desiredKeys) continue
                if (!shouldScheduleLocked(task.key, task.isSpeculative)) continue
                val isUpgrade = !task.isSpeculative && states[task.key] is PageImageState.Ready
                if (isUpgrade) {
                    val ready = states[task.key] as? PageImageState.Ready ?: continue
                    needsHdUpgrade.remove(task.key)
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
                states[task.key] = PageImageState.Loading
                val useCache = cacheEnabled
                val initialSpeculative = task.isSpeculative
                val job = scope.launch {
                    runImageRequest(task.key, gen, useCache, initialSpeculative)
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
        val localPath = if (slot != null) localPagePathResolver?.invoke(slot.chapterId, slot.index) else null
        val resolvedUrl = ImageUrls.resolve(key.url)
        try {
            val sourceForHd = localPath ?: run {
                val resolvedDiskKey = diskCacheKey ?: if (cacheEnabled) resolvedUrl else null
                if (resolvedDiskKey != null) {
                    imageLoader.diskCache?.openSnapshot(resolvedDiskKey)?.use { snap -> snap.data.toString() }
                } else {
                    null
                }
            } ?: resolvedUrl
            tiles = decodeHdWebtoonTiles(
                source = sourceForHd,
                maxWidthPx = key.targetWidth,
                currentRenderedWidthPx = currentWidthPx,
                maxSingleHeightPx = key.targetHeight,
                httpClient = httpClient,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            tiles = emptyList()
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                mutex.withLock {
                    hdJobs.remove(key)
                    if (tiles.isNotEmpty() && generation == startGen && key in desiredKeys) {
                        val current = states[key]
                        if (current is PageImageState.Ready) {
                            states[key] = current.copy(image = null, hdTiles = tiles)
                            publishStatesLocked()
                        }
                    }
                }
            }
        }
    }

    private suspend fun runImageRequest(
        key: ReaderImageKey,
        startGen: Long,
        cacheEnabled: Boolean,
        initialSpeculative: Boolean,
    ) {
        var outcome: PageImageState? = null
        var wantHdUpgrade = false
        var diskCacheKeyForUpgrade: String? = null
        var readyAspectRatio: Float? = null
        var readyWidthPx = 1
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
                        readyAspectRatio = (img.width.toFloat() / img.height.toFloat()).coerceIn(0.05f, 5f)
                    }
                    if (localPath == null && cacheEnabled && slot != null &&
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
                    wantHdUpgrade = key.targetHeight >= 2048 &&
                        img.width > 0 &&
                        (img.height >= (key.targetHeight - 2) || img.width >= (key.targetWidth - 2))
                    if (wantHdUpgrade) {
                        diskCacheKeyForUpgrade = result.diskCacheKey
                    }
                    readyWidthPx = img.width.coerceAtLeast(1)
                    PageImageState.Ready(
                        image = img,
                        widthPx = readyWidthPx,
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
                    val running = activeJobs.remove(key)
                    val currentlySpeculative = running?.isSpeculative ?: initialSpeculative
                    val finalOutcome = outcome
                    val ratio = readyAspectRatio
                    if (finalOutcome is PageImageState.Ready && ratio != null) {
                        recordAspectRatioLocked(key.url, ratio)
                    }
                    if (finalOutcome != null && generation == startGen && key in desiredKeys) {
                        states[key] = finalOutcome
                        if (finalOutcome is PageImageState.Error) {
                            failedKeys.add(key)
                        } else if (finalOutcome is PageImageState.Ready && wantHdUpgrade) {
                            if (currentlySpeculative) {
                                needsHdUpgrade.add(key)
                                if (diskCacheKeyForUpgrade != null) {
                                    hdDiskKeys[key] = diskCacheKeyForUpgrade
                                }
                            } else {
                                launchHdTileJobLocked(
                                    key = key,
                                    startGen = startGen,
                                    cacheEnabled = cacheEnabled,
                                    diskCacheKey = diskCacheKeyForUpgrade,
                                    currentWidthPx = readyWidthPx,
                                )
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
        if (lastPublishedStates == states) return
        val snapshot = LinkedHashMap(states)
        lastPublishedStates = snapshot
        _pageStates.value = snapshot
    }

    private fun recordAspectRatioLocked(url: String, ratio: Float) {
        aspectRatiosByUrl.remove(url)
        aspectRatiosByUrl[url] = ratio
        while (aspectRatiosByUrl.size > MAX_ASPECT_RATIO_ENTRIES) {
            val iter = aspectRatiosByUrl.entries.iterator()
            if (!iter.hasNext()) break
            iter.next()
            iter.remove()
        }
        aspectRatios = LinkedHashMap(aspectRatiosByUrl)
    }
}
