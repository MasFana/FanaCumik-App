package com.masfana.fanacumik.reader

import com.masfana.fanacumik.data.Chapter

/** Body of one chapter inside the continuous webtoon list. */
sealed interface SegmentContent {
    /** Pages already on screen, if any, stay readable while a retry runs. */
    data class Loading(val previousPages: List<String> = emptyList()) : SegmentContent
    data class Ready(val pages: List<String>) : SegmentContent
    data class Failed(val message: String) : SegmentContent
    data object Unavailable : SegmentContent
}

data class ReaderChapterSegment(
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

sealed interface WebtoonFlatItem {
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

data class WebtoonVisibleItemMetrics(
    val index: Int,
    val offsetPx: Int,
    val sizePx: Int,
    val isReady: Boolean,
)

data class CapturedCheckpointPosition(
    val pageIndex: Int,
    val offsetFraction: Float,
)
