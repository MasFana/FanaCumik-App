package com.masfana.fanacumik.reader

import com.masfana.fanacumik.data.Chapter
import kotlin.math.roundToInt

class ChromeVisibilityTracker {
    private var forwardAccumPx = 0f
    private var backwardAccumPx = 0f

    fun reset() {
        forwardAccumPx = 0f
        backwardAccumPx = 0f
    }

    fun onWebtoonScrollDelta(
        deltaPx: Float,
        density: Float,
        autoHideEnabled: Boolean,
        suspended: Boolean,
        currentlyVisible: Boolean,
    ): Boolean {
        if (!autoHideEnabled || suspended || deltaPx == 0f) {
            if (suspended || !autoHideEnabled) reset()
            return currentlyVisible
        }
        val hideThresholdPx = 48f * density
        val revealThresholdPx = 32f * density
        return if (deltaPx > 0f) {
            backwardAccumPx = 0f
            forwardAccumPx += deltaPx
            if (forwardAccumPx >= hideThresholdPx) {
                forwardAccumPx = 0f
                false
            } else {
                currentlyVisible
            }
        } else {
            forwardAccumPx = 0f
            backwardAccumPx += -deltaPx
            if (backwardAccumPx >= revealThresholdPx) {
                backwardAccumPx = 0f
                true
            } else {
                currentlyVisible
            }
        }
    }

    fun onPagedTurn(
        logicalPageDelta: Int,
        autoHideEnabled: Boolean,
        suspended: Boolean,
        currentlyVisible: Boolean,
    ): Boolean {
        if (!autoHideEnabled || suspended || logicalPageDelta == 0) {
            return currentlyVisible
        }
        reset()
        return when {
            logicalPageDelta > 0 -> false
            logicalPageDelta < 0 -> true
            else -> currentlyVisible
        }
    }
}

/**
 * A next slot that is still loading holds the scroll only inside the last screenful of ready content:
 * stopping a full page early is what reads as a stall, while scrolling into an unloaded slot shows a blank.
 */
fun shouldHoldAutoScrollForNextSlot(
    nextSlotPending: Boolean,
    remainingReadyPx: Float,
    runwayPx: Float,
): Boolean = nextSlotPending && remainingReadyPx <= runwayPx

class WebtoonAutoScrollStepper {
    /** Fractional pixels are kept by [LazyListState], so a step is never truncated to whole pixels. */
    fun stepFrame(
        deltaNanos: Long,
        viewportHeightPx: Int,
        secondsPerScreen: Int,
        nextSlotLoading: Boolean,
    ): Float {
        if (nextSlotLoading || viewportHeightPx <= 0 || secondsPerScreen <= 0 || deltaNanos <= 0L) {
            return 0f
        }
        val clampedNanos = deltaNanos.coerceAtMost(50_000_000L)
        val pxPerSec = viewportHeightPx.toFloat() / secondsPerScreen.toFloat()
        return pxPerSec * (clampedNanos / 1_000_000_000f)
    }
}

fun computePagedAutoScrollDelayMs(
    baseSeconds: Int,
    imageWidthPx: Int,
    imageHeightPx: Int,
): Long {
    val clampedSeconds = baseSeconds.coerceIn(
        ReaderSettings.AUTO_SCROLL_MIN_SECONDS,
        ReaderSettings.AUTO_SCROLL_MAX_SECONDS,
    )
    if (imageWidthPx <= 0 || imageHeightPx <= 0) {
        return clampedSeconds * 1000L
    }
    val aspect = imageHeightPx.toFloat() / imageWidthPx.toFloat()
    val multiplier = when {
        imageWidthPx > imageHeightPx * 1.25f -> 1.5f
        aspect > 2.2f -> (aspect / 1.6f).coerceIn(1f, 3f)
        else -> 1f
    }
    return (clampedSeconds * 1000f * multiplier).toLong().coerceAtLeast(1000L)
}

fun captureWebtoonCheckpoint(
    visibleItems: List<WebtoonVisibleItemMetrics>,
    leadingEdgePx: Int = 0,
): CapturedCheckpointPosition? {
    if (visibleItems.isEmpty()) return null
    val leading = visibleItems.firstOrNull { item ->
        val bottom = item.offsetPx + item.sizePx
        bottom > leadingEdgePx
    } ?: visibleItems.first()
    if (!leading.isReady || leading.sizePx <= 0) return null
    val scrolledPast = (leadingEdgePx - leading.offsetPx).coerceAtLeast(0)
    val fraction = (scrolledPast.toFloat() / leading.sizePx.toFloat()).coerceIn(0f, 0.9999f)
    return CapturedCheckpointPosition(
        pageIndex = leading.index,
        offsetFraction = fraction,
    )
}

fun computeRestoreScrollOffsetPx(
    offsetFraction: Float,
    measuredItemHeightPx: Int,
): Int {
    if (measuredItemHeightPx <= 1 || !offsetFraction.isFinite()) return 0
    val clamped = offsetFraction.coerceIn(0f, 0.9999f)
    return (clamped * measuredItemHeightPx).roundToInt().coerceIn(0, measuredItemHeightPx - 1)
}

fun buildWebtoonFlatItems(
    segments: List<ReaderChapterSegment>,
    hasMoreChaptersAfterLast: Boolean,
): List<WebtoonFlatItem> = buildList {
    for ((segIdx, seg) in segments.withIndex()) {
        if (segIdx > 0) {
            add(
                WebtoonFlatItem.Divider(
                    prevChapter = segments[segIdx - 1].chapter,
                    nextSegment = seg,
                )
            )
        }
        for ((pageIdx, url) in seg.pages.withIndex()) {
            add(
                WebtoonFlatItem.Page(
                    segmentIndex = segIdx,
                    chapterIndex = seg.chapterIndex,
                    chapter = seg.chapter,
                    pageIndex = pageIdx,
                    pageCount = seg.pages.size,
                    url = url,
                )
            )
        }
    }
    if (segments.isNotEmpty() && !hasMoreChaptersAfterLast) {
        add(WebtoonFlatItem.EndFooter(lastChapter = segments.last().chapter))
    }
}

fun resolveWebtoonScrollTarget(
    flatItems: List<WebtoonFlatItem>,
    chapterIndex: Int,
    pageIndex: Int,
): Int {
    var firstInChapter = -1
    for ((index, item) in flatItems.withIndex()) {
        if (item is WebtoonFlatItem.Page && item.chapterIndex == chapterIndex) {
            if (item.pageIndex == pageIndex) return index
            if (firstInChapter == -1) firstInChapter = index
        }
    }
    return firstInChapter
}
