package com.masfana.fanacumik.vm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A restore request carries its own generation, so the state cannot hold a target without the
 * generation that made it a distinct key.
 */
class RestoreRequestTest {

    @Test
    fun `first restore request starts at generation one`() {
        val request = ReaderUiState().nextRestore(pageIndex = 3, offsetFraction = 0.5f, isRereadPending = false)

        assertEquals(1L, request.generation)
        assertEquals(3, request.pageIndex)
        assertEquals(0.5f, request.offsetFraction)
        assertFalse(request.isRereadPending)
    }

    @Test
    fun `each request bumps the generation`() {
        val first = ReaderUiState().nextRestore(pageIndex = 1, offsetFraction = 0f, isRereadPending = false)
        val second = ReaderUiState(restore = first).nextRestore(pageIndex = 1, offsetFraction = 0f, isRereadPending = false)

        assertEquals(first.generation + 1, second.generation)
    }

    @Test
    fun `reread pending is carried on the request`() {
        val request = ReaderUiState().nextRestore(pageIndex = 0, offsetFraction = 0f, isRereadPending = true)

        assertTrue(request.isRereadPending)
    }

    @Test
    fun `clearing the request clears the generation with it`() {
        val state = ReaderUiState().copy(
            restore = ReaderUiState().nextRestore(pageIndex = 2, offsetFraction = 0f, isRereadPending = false),
        ).copy(restore = null)

        assertEquals(null, state.restore)
    }
}