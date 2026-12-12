package com.masfana.fanacumik.reader

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LookAheadPolicyTest {
    @Test
    fun `data saver keeps the look-ahead at one screen either way`() {
        assertEquals(1, lookAheadScreens(dataSaver = true))
        assertEquals(WEBTOON_LOOK_AHEAD_SCREENS, lookAheadScreens(dataSaver = false))
    }

    @Test
    fun `the next chapter is resolved for full, auto-next and neither`() {
        assertFalse(shouldPrefetchNextChapter(prefetch = false, dataSaver = false, autoNext = true, hasNext = true))
        assertTrue(shouldPrefetchNextChapter(prefetch = true, dataSaver = false, autoNext = false, hasNext = true))
        assertTrue(shouldPrefetchNextChapter(prefetch = true, dataSaver = true, autoNext = true, hasNext = true))
        assertFalse(shouldPrefetchNextChapter(prefetch = true, dataSaver = true, autoNext = false, hasNext = true))
        assertFalse(shouldPrefetchNextChapter(prefetch = true, dataSaver = false, autoNext = true, hasNext = false))
    }

    @Test
    fun `paged look-ahead end follows the data saver and the page count`() {
        // The last visible page is already loaded, so one page ahead ends the range at maxVisible + 2.
        assertEquals(3, pagedAheadEnd(maxVisible = 1, pageCount = 10, dataSaver = true))
        assertEquals(4, pagedAheadEnd(maxVisible = 1, pageCount = 10, dataSaver = false))
        assertEquals(10, pagedAheadEnd(maxVisible = 9, pageCount = 10, dataSaver = false))
        assertEquals(10, pagedAheadEnd(maxVisible = 9, pageCount = 10, dataSaver = true))
    }
}
