package com.masfana.fanacumik.domain

import com.masfana.fanacumik.data.ChapterPages

/** Local page provider a catalog repository consults before hitting the network. */
interface ChapterPagesSource {
    suspend fun localChapterPages(sourceId: String, mangaId: String, chapterId: String): ChapterPages?
}

/** Forces the pending throttled writes out; only the `localStorage` build coalesces writes. */
interface FlushableHistory {
    fun flushSync()
}
