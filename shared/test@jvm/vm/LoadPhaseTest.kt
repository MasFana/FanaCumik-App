package com.masfana.fanacumik.vm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Each screen keeps one list-load phase, so the busy flags the UI reads are projections of it and
 * can never report two loads at once.
 */
class LoadPhaseTest {

    @Test
    fun `browse reports exactly one load per phase`() {
        val phases = mapOf(
            LoadPhase.IDLE to Triple(false, false, false),
            LoadPhase.INITIAL to Triple(true, false, false),
            LoadPhase.REFRESHING to Triple(false, true, false),
            LoadPhase.APPENDING to Triple(false, false, true),
        )
        for ((phase, expected) in phases) {
            val state = BrowseUiState(phase = phase)
            assertEquals(expected, Triple(state.isInitialLoading, state.isRefreshing, state.isAppending), "phase $phase")
        }
    }

    @Test
    fun `history load-more is its own phase and not a refresh`() {
        val state = HistoryUiState(phase = LoadPhase.LOADING_MORE)

        assertTrue(state.isLoadingMore)
        assertFalse(state.isLoading)
        assertFalse(state.isRefreshing)
    }

    @Test
    fun `details selection with an empty set still counts as select mode`() {
        val active = DetailsUiState(selection = ChapterSelection.Active(emptySet()))
        assertTrue(active.selectingChapters)
        assertEquals(emptySet(), active.selectedChapterIds)

        val none = DetailsUiState(selection = ChapterSelection.None)
        assertFalse(none.selectingChapters)
        assertEquals(emptySet(), none.selectedChapterIds)
    }

    @Test
    fun `details selection exposes the chosen ids`() {
        val state = DetailsUiState(selection = ChapterSelection.Active(setOf("1", "2")))

        assertTrue(state.selectingChapters)
        assertEquals(setOf("1", "2"), state.selectedChapterIds)
    }

    @Test
    fun `details idle is neither loading nor refreshing`() {
        val state = DetailsUiState()

        assertEquals(LoadPhase.IDLE, state.phase)
        assertFalse(state.isLoading)
        assertFalse(state.isRefreshing)
        assertFalse(state.selectingChapters)
    }
}