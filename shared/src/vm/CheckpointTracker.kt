package com.masfana.fanacumik.vm

import com.masfana.fanacumik.data.HistoryCheckpoint
import kotlin.math.abs

/** One reader position on its way to the history store. */
internal class PendingCheckpoint(
    val sourceId: String,
    val mangaId: String,
    val chapterId: String,
    val mangaTitle: String,
    val coverUrl: String,
    val chapterTitle: String,
    val chapterNumber: Double,
    val chapterTotal: Int?,
    val chaptersSyncedAtMs: Long,
    val pageIndex: Int,
    val pageCount: Int,
    val offsetFraction: Float,
    val completed: Boolean,
    val scrollPx: Float,
    val clearGeneration: Long,
) {
    fun toHistoryCheckpoint(updatedAtMs: Long, coverFallback: String = ""): HistoryCheckpoint =
        HistoryCheckpoint(
            sourceId = sourceId,
            mangaId = mangaId,
            chapterId = chapterId,
            mangaTitle = mangaTitle,
            chapterTitle = chapterTitle,
            pageIndex = pageIndex,
            pageCount = pageCount,
            offsetFraction = offsetFraction,
            completed = completed,
            updatedAtMs = updatedAtMs,
            coverUrl = coverUrl.ifEmpty { coverFallback },
            chapterNumber = chapterNumber,
            chapterTotal = chapterTotal,
            chaptersSyncedAtMs = chaptersSyncedAtMs,
        )

    /** Everything the store would write for this position; equal signatures are the same row. */
    fun signature(): String =
        "$sourceId|$mangaId|$chapterId|$pageIndex|$pageCount|" +
            "${(offsetFraction * 1000).toInt()}|$completed|$chapterTotal|$chaptersSyncedAtMs"
}

/**
 * The checkpoint the reader has not persisted yet, plus what the store already holds. The flush rule
 * used to be inline in the view model: write the first position of a visit, then only after two
 * seconds and a moved page or scroll step, and never re-write an unchanged position.
 */
internal class CheckpointTracker {
    private var pending: PendingCheckpoint? = null
    private var lastSignature: String? = null
    private var lastAtMs: Long = 0L
    private var lastScrollPx: Float = 0f
    private var lastPageIndex: Int = -1
    var clearGeneration: Long = 0L
        private set

    val pendingCheckpoint: PendingCheckpoint? get() = pending
    val lastPersistedScrollPx: Float get() = lastScrollPx

    fun nextClearGeneration(): Long = ++clearGeneration

    /** Remembers [candidate] and reports whether it is due for an immediate write. */
    /** A completion for the chapter being read is final: later settle captures for it are discarded. */
    fun isSupersededByCompletion(candidate: PendingCheckpoint): Boolean {
        val current = pending ?: return false
        return current.completed && !candidate.completed && current.chapterId == candidate.chapterId
    }

    fun record(candidate: PendingCheckpoint, nowMs: Long, scrollThresholdPx: Float): Boolean {
        if (isSupersededByCompletion(candidate)) return false
        pending = candidate
        val firstForVisit = lastSignature == null
        val movedEnough = nowMs - lastAtMs >= PERIODIC_FLUSH_MS &&
            (candidate.pageIndex != lastPageIndex ||
                abs(candidate.scrollPx - lastScrollPx) >= scrollThresholdPx)
        return firstForVisit || movedEnough
    }

    fun setPending(candidate: PendingCheckpoint) {
        pending = candidate
    }

    fun isDuplicate(candidate: PendingCheckpoint): Boolean = candidate.signature() == lastSignature

    fun markPersisted(candidate: PendingCheckpoint, nowMs: Long) {
        lastSignature = candidate.signature()
        lastAtMs = nowMs
        lastPageIndex = candidate.pageIndex
        lastScrollPx = candidate.scrollPx
    }

    /** Forgets the unflushed position and what was persisted, optionally restarting the throttle. */
    fun clear(resetPosition: Boolean = false) {
        pending = null
        lastSignature = null
        if (resetPosition) {
            lastPageIndex = -1
            lastScrollPx = 0f
        }
    }

    fun takePending(): PendingCheckpoint? {
        val snapshot = pending
        pending = null
        lastSignature = null
        return snapshot
    }

    companion object {
        const val PERIODIC_FLUSH_MS: Long = 2_000L
    }
}