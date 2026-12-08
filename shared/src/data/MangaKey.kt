package com.masfana.fanacumik.data

/** Identifies one series inside one source. Shared by the reader, the cache index and history. */
internal data class MangaKey(
    val sourceId: String,
    val mangaId: String,
)
