package com.masfana.fanacumik.data

import kotlinx.serialization.Serializable

object CachedImageCategory {
    const val PAGE = "PAGE"
    const val COVER = "COVER"
    const val METADATA = "METADATA"
    const val OTHER = "OTHER"
}

@Serializable
data class MangaManifestRecord(
    val sourceId: String,
    val mangaId: String,
    val title: String,
    val coverUrl: String,
    val description: String = "",
    val authors: List<String> = emptyList(),
    val status: String = "",
    val genres: List<String> = emptyList(),
    val updatedAtMs: Long,
)

@Serializable
data class ChapterManifestRecord(
    val sourceId: String,
    val mangaId: String,
    val chapterId: String,
    val chapterTitle: String,
    val chapterNumber: Double,
    val sortOrder: Int,
    val pageUrls: List<String>,
    val pageCount: Int,
    val updatedAtMs: Long,
)

@Serializable
data class CachedImageRecord(
    val diskKey: String,
    val sourceId: String,
    val mangaId: String,
    val chapterId: String,
    val pageIndex: Int,
    val url: String,
    val category: String, // "PAGE", "COVER", "METADATA", "OTHER"
    val bytes: Long,
    val widthPx: Int,
    val heightPx: Int,
    val isLocal: Boolean,
    val localRelPath: String?,
    val cachedAtMs: Long,
    val label: String = "",
    val subtitle: String = "",
)

@Serializable
data class ChapterUrlDiff(
    val chapterId: String,
    val removedOrChangedDiskKeys: List<String>,
    val removedLocalRelPaths: List<String>,
)

@Serializable
data class SeriesSyncResult(
    val removedChapterIds: List<String>,
    val removedDiskKeys: List<String>,
    val removedLocalRelPaths: List<String>,
)

@Serializable
data class DanglingPruneResult(
    val prunedImageRows: Int,
    val prunedChapterRows: Int,
    val prunedMangaRows: Int,
)

data class CachedImageByteTotals(
    val localBytes: Long,
    val autoBytes: Long,
    val metadataBytes: Long,
)
