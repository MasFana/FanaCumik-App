package com.masfana.fanacumik.vm

import com.masfana.fanacumik.data.Chapter
import kotlin.test.Test
import kotlin.test.assertEquals

class ChapterCountTest {
    private fun chapter(id: String, number: Double, title: String = "Chapter $number") =
        Chapter(id = id, title = title, number = number, date = "", ago = "")

    @Test
    fun `the total is the latest chapter number, partial listing included`() {
        assertEquals(290, chapterTotalFor(listOf(chapter("a", 288.0), chapter("b", 289.0), chapter("c", 290.0))))
    }

    @Test
    fun `a chapter re-listed under a fresh id does not raise the total`() {
        val chapters = listOf(
            chapter("canvas-309-5", 309.0),
            chapter("canvas-309", 309.0),
            chapter("canvas-308", 308.0),
        )

        assertEquals(309, chapterTotalFor(chapters))
    }

    @Test
    fun `a prologue at chapter 0 adds the chapter it introduces`() {
        val chapters = listOf(
            chapter("canvas-0-1", 0.0),
            chapter("canvas-0", 0.0),
            chapter("canvas-1", 1.0),
            chapter("canvas-303", 303.0),
        )

        assertEquals(304, chapterTotalFor(chapters))
    }

    @Test
    fun `a trailing decimal chapter rounds the total up`() {
        assertEquals(291, chapterTotalFor(listOf(chapter("a", 290.0), chapter("b", 290.5))))
    }

    @Test
    fun `a catalog with no numbered chapter counts its chapters`() {
        val chapters = listOf(
            chapter("a", 0.0, title = "Prologue"),
            chapter("b", 0.0, title = "Bonus"),
        )

        assertEquals(2, chapterTotalFor(chapters))
    }

    @Test
    fun `an empty catalog has no total`() {
        assertEquals(0, chapterTotalFor(emptyList()))
    }

    @Test
    fun `a chapter re-listed under a fresh id counts once`() {
        val chapters = listOf(
            chapter("canvas-281-5", 281.0),
            chapter("canvas-281", 281.0),
            chapter("canvas-282", 282.0),
        )

        assertEquals(2, countDistinctChapters(chapters))
    }

    @Test
    fun `a decimal chapter is its own chapter`() {
        val chapters = listOf(
            chapter("a", 2.0),
            chapter("b", 2.3),
            chapter("c", 2.3, title = "Chapter 2.3 extra"),
        )

        assertEquals(2, countDistinctChapters(chapters))
    }

    @Test
    fun `an unnumbered chapter is counted by its title`() {
        val chapters = listOf(
            chapter("a", 0.0, title = "Prologue"),
            chapter("b", 0.0, title = " prologue "),
            chapter("c", 0.0, title = "Bonus"),
        )

        assertEquals(2, countDistinctChapters(chapters))
    }

    @Test
    fun `chapter 0 listed twice under two ids counts once`() {
        val chapters = listOf(
            chapter("canvas-0-1", 0.0, title = "Chapter 0"),
            chapter("canvas-0", 0.0, title = "Chapter 0"),
            chapter("canvas-1", 1.0),
        )

        assertEquals(2, countDistinctChapters(chapters))
    }

    @Test
    fun `a named prologue stays its own chapter next to chapter 0`() {
        val chapters = listOf(
            chapter("a", 0.0, title = "Chapter 0"),
            chapter("b", 0.0, title = "Prologue"),
            chapter("c", 1.0),
        )

        assertEquals(3, countDistinctChapters(chapters))
    }

    @Test
    fun `an entry with neither number nor title counts on its own`() {
        assertEquals(2, countDistinctChapters(listOf(chapter("a", 0.0, ""), chapter("b", 0.0, ""))))
    }

    @Test
    fun `an empty catalog is zero`() {
        assertEquals(0, countDistinctChapters(emptyList()))
    }
}
