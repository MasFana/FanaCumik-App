package com.masfana.fanacumik.testing

import kotlinx.coroutines.delay

/**
 * Deterministic bounded wait for async assertions.
 *
 * `repeat(n) { if (ready) return@repeat; delay(20) }` looks like a poll loop but `return@repeat`
 * only skips one iteration, so the loop always burned its full wall-clock budget and failed on
 * slower CI runners. This waits until the condition holds and fails with a real message otherwise.
 */
internal suspend fun awaitCondition(
    description: String,
    timeoutMs: Long = 30_000L,
    pollMs: Long = 20L,
    condition: () -> Boolean,
) {
    val deadline = System.nanoTime() + timeoutMs * 1_000_000L
    while (!condition()) {
        if (System.nanoTime() > deadline) {
            throw AssertionError("Timed out after ${timeoutMs}ms waiting for: $description")
        }
        delay(pollMs)
    }
}