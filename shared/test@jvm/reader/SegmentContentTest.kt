package com.masfana.fanacumik.reader

import com.masfana.fanacumik.data.Chapter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A chapter inside the continuous webtoon list keeps one body state, so a segment cannot claim to
 * be loading and failed at once, and a retry keeps the pages already on screen.
 */
class SegmentContentTest {

    private val chapter = Chapter(
        id = "c1",
        title = "Chapter 1",
        number = 1.0,
        date = "",
        ago = "",
    )

    @Test
    fun `a new segment is loading with no pages`() {
        val segment = ReaderChapterSegment(chapterIndex = 0, chapter = chapter)

        assertTrue(segment.isLoading)
        assertEquals(emptyList(), segment.pages)
        assertNull(segment.error)
        assertFalse(segment.isUnavailable)
    }

    @Test
    fun `retry keeps the pages already on screen`() {
        val segment = ReaderChapterSegment(
            chapterIndex = 0,
            chapter = chapter,
            content = SegmentContent.Loading(previousPages = listOf("a", "b")),
        )

        assertTrue(segment.isLoading)
        assertEquals(listOf("a", "b"), segment.pages)
    }

    @Test
    fun `ready segments expose their pages and no error`() {
        val segment = ReaderChapterSegment(
            chapterIndex = 0,
            chapter = chapter,
            content = SegmentContent.Ready(listOf("a")),
        )

        assertEquals(listOf("a"), segment.pages)
        assertFalse(segment.isLoading)
        assertNull(segment.error)
    }

    @Test
    fun `failed segments carry the message`() {
        val segment = ReaderChapterSegment(
            chapterIndex = 0,
            chapter = chapter,
            content = SegmentContent.Failed("Could not load chapter"),
        )

        assertEquals("Could not load chapter", segment.error)
        assertEquals(emptyList(), segment.pages)
        assertFalse(segment.isLoading)
    }

    @Test
    fun `unavailable segments have no pages and no error`() {
        val segment = ReaderChapterSegment(
            chapterIndex = 0,
            chapter = chapter,
            content = SegmentContent.Unavailable,
        )

        assertTrue(segment.isUnavailable)
        assertEquals(emptyList(), segment.pages)
        assertNull(segment.error)
    }
}