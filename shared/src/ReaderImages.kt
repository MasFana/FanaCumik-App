package com.masfana.fanacumik

import androidx.compose.ui.graphics.ImageBitmap
import coil3.EventListener
import coil3.Image
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.network.HttpException
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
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

internal data class ReaderImageKey(
    val url: String,
    val targetWidth: Int,
    val targetHeight: Int,
) {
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
        val image: Image,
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
    filePath: String,
    maxWidthPx: Int,
    currentRenderedWidthPx: Int,
    maxSingleHeightPx: Int,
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
) {
    companion object {
        const val MAX_ACTIVE_JOBS = 2
        const val MAX_SPECULATIVE_JOBS = 1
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
    private val states = LinkedHashMap<ReaderImageKey, PageImageState>()
    private val failedKeys = HashSet<ReaderImageKey>()
    private val retryManifestRefreshedSlots = HashSet<ReaderPageSlot>()
    private var desiredKeys: Set<ReaderImageKey> = emptySet()
    private var lastPlan: List<PlannedTask> = emptyList()
    private var currentChapterId: String? = null
    private var lastPublishedStates: Map<ReaderImageKey, PageImageState>? = null
    private var generation: Long = 0L

    private val _pageStates = MutableStateFlow<Map<ReaderImageKey, PageImageState>>(emptyMap())
    private var cacheEnabled: Boolean = true
    val pageStates: StateFlow<Map<ReaderImageKey, PageImageState>> = _pageStates.asStateFlow()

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
        this.cacheEnabled = cacheEnabled
        val tasks = ArrayList<PlannedTask>()
        val seenKeys = HashSet<ReaderImageKey>()

        if (pages.isNotEmpty() && visibleIndices.isNotEmpty()) {
            val sortedVisible = visibleIndices
                .filter { it in pages.indices }
                .distinct()
                .sortedBy { kotlin.math.abs(it - viewportCenterIndex) }

            var prio = 0
            for (idx in sortedVisible) {
                val key = ReaderImageKey(pages[idx], targetSize.width, targetSize.height)
                if (seenKeys.add(key)) {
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
                        tasks.add(PlannedTask(key, isSpeculative = true, priority = prio++))
                    }
                }
            }
        }

        if (prefetchEnabled && nextChapterId != null && nextChapterFirstPageUrl != null) {
            val key = ReaderImageKey(nextChapterFirstPageUrl, targetSize.width, targetSize.height)
            if (seenKeys.add(key)) {
                tasks.add(PlannedTask(key, isSpeculative = true, priority = 10_000))
            }
        }

        val jobsToCancel = ArrayList<Job>()
        mutex.withLock {
            if (currentChapterId == chapterId &&
                desiredKeys == seenKeys &&
                lastPlan == tasks &&
                tasks.none { !it.isSpeculative && shouldScheduleLocked(it.key) }
            ) {
                return
            }
            if (currentChapterId != chapterId) {
                currentChapterId = chapterId
                retryManifestRefreshedSlots.clear()
                failedKeys.removeAll { it !in seenKeys }
            }
            desiredKeys = seenKeys
            lastPlan = tasks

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

            // If foreground needs a slot and a speculative job is occupying capacity, cancel speculative
            val pendingFgCount = tasks.count { !it.isSpeculative && shouldScheduleLocked(it.key) }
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
            lastPlan = lastPlan.filter { !it.isSpeculative }
            desiredKeys = lastPlan.map { it.key }.toSet()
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
        mutex.withLock {
            failedKeys.remove(currentKey)
            failedKeys.remove(resolvedKey)
            states.remove(currentKey)
            states.remove(resolvedKey)
            if (resolvedKey != currentKey) {
                desiredKeys = (desiredKeys - currentKey) + resolvedKey
            } else {
                desiredKeys = desiredKeys + resolvedKey
            }
            if (lastPlan.none { it.key == resolvedKey }) {
                lastPlan = listOf(PlannedTask(resolvedKey, isSpeculative = false, priority = -1)) + lastPlan
            }
            publishStatesLocked()
        }
        scheduleNextLockedCycle()
    }
    suspend fun cancelInFlightKeepDisplayedReady() {
        val jobsToCancel: List<Job>
        mutex.withLock {
            generation += 1L
            jobsToCancel = activeJobs.values.map { it.job }
            activeJobs.clear()
            failedKeys.clear()
            retryManifestRefreshedSlots.clear()
            val iter = states.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.value !is PageImageState.Ready) {
                    iter.remove()
                }
            }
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
            lastPlan = emptyList()
            desiredKeys = emptySet()
            jobsToCancel = activeJobs.values.map { it.job }
            activeJobs.clear()
            failedKeys.clear()
            retryManifestRefreshedSlots.clear()
            states.clear()
            publishStatesLocked()
        }
        for (job in jobsToCancel) {
            job.cancelAndJoin()
        }
    }

    private fun shouldScheduleLocked(key: ReaderImageKey): Boolean {
        if (key in activeJobs) return false
        if (key in failedKeys) return false
        val current = states[key]
        return current == null || current is PageImageState.Idle
    }

    private suspend fun scheduleNextLockedCycle() {
        val toLaunch = ArrayList<Pair<PlannedTask, Long>>()
        mutex.withLock {
            val gen = generation
            val ordered = lastPlan.sortedWith(
                compareBy<PlannedTask> { it.isSpeculative }.thenBy { it.priority },
            )
            for (task in ordered) {
                if (activeJobs.size >= MAX_ACTIVE_JOBS) break
                if (task.key !in desiredKeys) continue
                if (!shouldScheduleLocked(task.key)) continue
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
                val job = scope.launch {
                    runImageRequest(task.key, gen, useCache)
                }
                activeJobs[task.key] = RunningJob(
                    key = task.key,
                    isSpeculative = task.isSpeculative,
                    job = job,
                )
                toLaunch.add(task to gen)
            }
            publishStatesLocked()
        }
    }

    private suspend fun runImageRequest(key: ReaderImageKey, startGen: Long, cacheEnabled: Boolean) {
        var outcome: PageImageState? = null
        try {
            val cachePolicy = if (cacheEnabled) CachePolicy.ENABLED else CachePolicy.DISABLED
            val request = ImageRequest.Builder(platformContext)
                .data(ImageUrls.resolve(key.url))
                .size(key.targetWidth, key.targetHeight)
                .scale(Scale.FIT)
                .precision(Precision.INEXACT)
                .memoryCacheKey(key.memoryCacheKey())
                .diskCachePolicy(cachePolicy)
                .memoryCachePolicy(cachePolicy)
                .build()
            outcome = when (val result = imageLoader.execute(request)) {
                is SuccessResult -> {
                    val img = result.image
                    val hdTiles = if (key.targetHeight >= 2048 && img.width < key.targetWidth) {
                        val diskKey = result.diskCacheKey
                        val filePath = if (diskKey != null) {
                            imageLoader.diskCache?.openSnapshot(diskKey)?.use { snap -> snap.data.toString() }
                        } else {
                            null
                        }
                        if (filePath != null) {
                            decodeHdWebtoonTiles(
                                filePath = filePath,
                                maxWidthPx = key.targetWidth,
                                currentRenderedWidthPx = img.width,
                                maxSingleHeightPx = key.targetHeight,
                            )
                        } else {
                            emptyList()
                        }
                    } else {
                        emptyList()
                    }
                    PageImageState.Ready(
                        image = img,
                        widthPx = img.width.coerceAtLeast(1),
                        heightPx = img.height.coerceAtLeast(1),
                        hdTiles = hdTiles,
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
                    if (finalOutcome != null && generation == startGen && key in desiredKeys) {
                        states[key] = finalOutcome
                        if (finalOutcome is PageImageState.Error) {
                            failedKeys.add(key)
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
}
