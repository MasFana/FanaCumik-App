package com.masfana.fanacumik.data

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Immutable
@Serializable
data class HistoryCheckpoint(
    val sourceId: String,
    val mangaId: String,
    val chapterId: String,
    val mangaTitle: String,
    val chapterTitle: String,
    val pageIndex: Int,
    val pageCount: Int,
    val offsetFraction: Float,
    val completed: Boolean,
    val updatedAtMs: Long,
    val coverUrl: String = "",
    val chapterNumber: Double? = null,
    val chapterTotal: Int? = null,
    val chaptersSyncedAtMs: Long = 0L,
)

data class MangaChapterMetaUpdate(
    val sourceId: String,
    val mangaId: String,
    val chapterId: String? = null,
    val chapterTitle: String? = null,
    val chapterNumber: Double? = null,
    val chapterTotal: Int? = null,
    val syncedAtMs: Long = 0L,
    val coverUrl: String? = null,
)
