package com.masfana.fanacumik.vm

import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.data.MangaKey

/** Everything one reader session starts from; built by whoever pushes [AppRoute.Reader]. */
data class ReaderSession(
    val mangaKey: MangaKey,
    val mangaTitle: String,
    val coverUrl: String,
    val chapters: List<Chapter>,
    val targetIndex: Int,
    val isReread: Boolean,
    val heroOriginKey: String?,
    val seedCheckpoint: HistoryCheckpoint?,
    val fallbackPages: List<String> = emptyList(),
    val hasAuthoritativeChapterList: Boolean = true,
)
