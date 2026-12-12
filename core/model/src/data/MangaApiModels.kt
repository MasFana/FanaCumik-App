package com.masfana.fanacumik.data

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
data class Source(
    val id: String,
    val name: String,
)

@Serializable
data class SourcesPayload(
    val sources: List<Source>,
)

@Immutable
@Serializable
data class Manga(
    val id: String,
    val title: String,
    val cover: String,
    val sourceId: String,
)

@Immutable
@Serializable
data class Chapter(
    val id: String,
    val title: String,
    val number: Double,
    val date: String,
    val ago: String,
)

@Immutable
@Serializable
data class MangaDetails(
    val id: String,
    val title: String,
    val cover: String,
    val sourceId: String,
    val description: String,
    val authors: List<String>,
    val status: String,
    val genres: List<String>,
    val chapters: List<Chapter>,
)

@Serializable
data class ChapterPages(
    val id: String,
    val pages: List<String>,
)

@Serializable
data class ApiErrorBody(
    val error: String? = null,
    val status: Int? = null,
)
