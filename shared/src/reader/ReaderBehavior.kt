package com.masfana.fanacumik.reader

import com.masfana.fanacumik.data.Chapter
import kotlin.math.roundToInt

internal class ChromeVisibilityTracker {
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
internal fun shouldHoldAutoScrollForNextSlot(
    nextSlotPending: Boolean,
    remainingReadyPx: Float,
    runwayPx: Float,
): Boolean = nextSlotPending && remainingReadyPx <= runwayPx

internal class WebtoonAutoScrollStepper {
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

internal fun computePagedAutoScrollDelayMs(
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

internal data class WebtoonVisibleItemMetrics(
    val index: Int,
    val offsetPx: Int,
    val sizePx: Int,
    val isReady: Boolean,
)

internal data class CapturedCheckpointPosition(
    val pageIndex: Int,
    val offsetFraction: Float,
)

internal fun captureWebtoonCheckpoint(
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

internal fun computeRestoreScrollOffsetPx(
    offsetFraction: Float,
    measuredItemHeightPx: Int,
): Int {
    if (measuredItemHeightPx <= 1 || !offsetFraction.isFinite()) return 0
    val clamped = offsetFraction.coerceIn(0f, 0.9999f)
    return (clamped * measuredItemHeightPx).roundToInt().coerceIn(0, measuredItemHeightPx - 1)
}

/** Body of one chapter inside the continuous webtoon list. */
internal sealed interface SegmentContent {
    /** Pages already on screen, if any, stay readable while a retry runs. */
    data class Loading(val previousPages: List<String> = emptyList()) : SegmentContent
    data class Ready(val pages: List<String>) : SegmentContent
    data class Failed(val message: String) : SegmentContent
    data object Unavailable : SegmentContent
}

internal data class ReaderChapterSegment(
    val chapterIndex: Int,
    val chapter: Chapter,
    val content: SegmentContent = SegmentContent.Loading(),
) {
    val pages: List<String>
        get() = when (val c = content) {
            is SegmentContent.Ready -> c.pages
            is SegmentContent.Loading -> c.previousPages
            else -> emptyList()
        }
    val isLoading: Boolean get() = content is SegmentContent.Loading
    val error: String? get() = (content as? SegmentContent.Failed)?.message
    val isUnavailable: Boolean get() = content is SegmentContent.Unavailable
}

internal sealed interface WebtoonFlatItem {
    data class Page(
        val segmentIndex: Int,
        val chapterIndex: Int,
        val chapter: Chapter,
        val pageIndex: Int,
        val pageCount: Int,
        val url: String,
    ) : WebtoonFlatItem

    data class Divider(
        val prevChapter: Chapter,
        val nextSegment: ReaderChapterSegment,
    ) : WebtoonFlatItem

    data class EndFooter(
        val lastChapter: Chapter,
    ) : WebtoonFlatItem
}

internal fun buildWebtoonFlatItems(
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

internal fun resolveWebtoonScrollTarget(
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
