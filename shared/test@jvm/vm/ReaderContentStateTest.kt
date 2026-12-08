package com.masfana.fanacumik.vm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The reader keeps one chapter body state instead of a loading flag, a stale flag, an error string
 * and a page list that could disagree. These assertions pin the projections the UI reads.
 */
class ReaderContentStateTest {

    @Test
    fun `loading keeps the previous body readable and reports no error`() {
        val state = ReaderUiState(
            content = ChapterContent.Loading(previousPages = listOf("a", "b")),
        )

        assertEquals(listOf("a", "b"), state.pages)
        assertTrue(state.isLoadingManifest)
        assertNull(state.manifestError)
        assertFalse(state.isStaleManifest)
    }

    @Test
    fun `ready exposes the body and the saved-copy flag`() {
        val state = ReaderUiState(content = ChapterContent.Ready(pages = listOf("a"), isStale = true))

        assertEquals(listOf("a"), state.pages)
        assertTrue(state.isStaleManifest)
        assertFalse(state.isLoadingManifest)
        assertNull(state.manifestError)
    }

    @Test
    fun `empty is neither loading nor an error`() {
        val state = ReaderUiState(content = ChapterContent.Empty(isStale = true))

        assertEquals(emptyList(), state.pages)
        assertTrue(state.isStaleManifest)
        assertFalse(state.isLoadingManifest)
        assertNull(state.manifestError)
    }

    @Test
    fun `failed carries the message and no pages`() {
        val state = ReaderUiState(content = ChapterContent.Failed("Could not load chapter"))

        assertEquals(emptyList(), state.pages)
        assertEquals("Could not load chapter", state.manifestError)
        assertFalse(state.isLoadingManifest)
        assertFalse(state.isStaleManifest)
    }

    @Test
    fun `a fresh reader state is idle`() {
        val state = ReaderUiState()

        assertEquals(ChapterContent.Idle, state.content)
        assertEquals(emptyList(), state.pages)
        assertFalse(state.isLoadingManifest)
        assertFalse(state.isStaleManifest)
        assertNull(state.manifestError)
    }
}
