package com.masfana.fanacumik.data

fun HistoryCheckpoint.normalized(): HistoryCheckpoint {
    val safeCount = pageCount.coerceAtLeast(1)
    val safeFraction = if (offsetFraction.isFinite()) offsetFraction.coerceIn(0f, 0.9999f) else 0f
    return copy(
        pageCount = safeCount,
        pageIndex = pageIndex.coerceIn(0, safeCount - 1),
        offsetFraction = safeFraction,
    )
}

val LATEST_CHECKPOINT_COMPARATOR: Comparator<HistoryCheckpoint> =
    compareByDescending<HistoryCheckpoint> { it.updatedAtMs }.thenBy { it.chapterId }

fun Collection<HistoryCheckpoint>.latestCheckpoint(): HistoryCheckpoint? =
    minWithOrNull(LATEST_CHECKPOINT_COMPARATOR)
