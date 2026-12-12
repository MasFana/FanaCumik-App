package com.masfana.fanacumik.reader

import kotlin.test.Test
import kotlin.test.assertEquals

class WebtoonBehindTest {
    private val pages = List(6) { "p$it" }
    private val shortPages = pages.associateWith { 720f / 300f }

    @Test
    fun `keeps a screen of pages above the viewport`() {
        val start = webtoonBehindStart(
            pages = pages,
            firstVisibleIndex = 4,
            widthPx = 720,
            behindPx = 1000,
            ratios = shortPages,
            maxPages = 64,
        )
        assertEquals(0, start)
    }

    @Test
    fun `unknown sizes fall back to the single page above`() {
        val start = webtoonBehindStart(
            pages = pages,
            firstVisibleIndex = 4,
            widthPx = 720,
            behindPx = 1000,
            ratios = emptyMap(),
            maxPages = 64,
        )
        assertEquals(3, start)
    }

    @Test
    fun `stops at the first page`() {
        val start = webtoonBehindStart(
            pages = pages,
            firstVisibleIndex = 2,
            widthPx = 720,
            behindPx = 100_000,
            ratios = emptyMap(),
            maxPages = 64,
        )
        assertEquals(0, start)
    }

    @Test
    fun `a zero budget still keeps the page above`() {
        val start = webtoonBehindStart(
            pages = pages,
            firstVisibleIndex = 4,
            widthPx = 720,
            behindPx = 0,
            ratios = shortPages,
            maxPages = 64,
        )
        assertEquals(3, start)
    }

    @Test
    fun `one screen of short pages is five, of unknown ones two`() {
        assertEquals(
            5,
            pagesInOneScreen(
                pages = pages,
                widthPx = 720,
                screenPx = 1280,
                ratios = shortPages,
                maxPages = 64,
            ),
        )
        assertEquals(
            2,
            pagesInOneScreen(
                pages = pages,
                widthPx = 720,
                screenPx = 1280,
                ratios = emptyMap(),
                maxPages = 64,
            ),
        )
        assertEquals(
            1,
            pagesInOneScreen(
                pages = pages,
                widthPx = 720,
                screenPx = 0,
                ratios = emptyMap(),
                maxPages = 64,
            ),
        )
    }

    @Test
    fun `page budget clamps the walk`() {
        val start = webtoonBehindStart(
            pages = pages,
            firstVisibleIndex = 4,
            widthPx = 720,
            behindPx = 100_000,
            ratios = shortPages,
            maxPages = 2,
        )
        assertEquals(2, start)
    }
}