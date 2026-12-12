package com.masfana.fanacumik.vm

import com.masfana.fanacumik.domain.HistoryRepository

/**
 * A download with no reading yet writes a History row so the chapter is reachable; deleting the saved
 * files would leave it pointing at nothing, so drop the row while it is still unread.
 * Passing null chapter ids drops every unread row of the series (used when the whole series is deleted).
 */
suspend fun dropUnreadHistory(
    history: HistoryRepository,
    sourceId: String,
    mangaId: String,
    chapterIds: Set<String>?,
) {
    val entries = runCatching { history.entriesForManga(sourceId, mangaId) }.getOrNull().orEmpty()
    for ((chapterId, row) in entries) {
        if (chapterIds != null && chapterId !in chapterIds) continue
        if (row.completed || row.pageIndex > 0 || row.offsetFraction > 0f) continue
        runCatching { history.deleteEntry(sourceId, mangaId, chapterId) }
    }
}

/**
 * Bulk cleanup for a full saved-chapters wipe: only unread rows can describe a downloaded chapter.
 * Newest first, which is where a download's row always sits (it is written when the file finishes).
 */
suspend fun dropAllUnreadHistory(history: HistoryRepository) {
    val rows = runCatching { history.listRecent(limit = 500) }.getOrNull().orEmpty()
    for (row in rows) {
        if (row.completed || row.pageIndex > 0 || row.offsetFraction > 0f) continue
        runCatching { history.deleteEntry(row.sourceId, row.mangaId, row.chapterId) }
    }
}
