package com.masfana.fanacumik.vm

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A history load-more is its own phase, so paging cannot report a refresh at the same time. */
class HistoryLoadPhaseTest {

    @Test
    fun `history load-more is its own phase and not a refresh`() {
        val state = HistoryUiState(phase = LoadPhase.LOADING_MORE)

        assertTrue(state.isLoadingMore)
        assertFalse(state.isLoading)
        assertFalse(state.isRefreshing)
    }
}
