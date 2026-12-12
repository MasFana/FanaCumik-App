package com.masfana.fanacumik.vm

import com.masfana.fanacumik.catalog.formatChapterNumber
import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.reader.ReaderChapterSegment
import kotlin.math.ceil

fun chapterHeroKey(sourceId: String, mangaId: String, chapterId: String): String =
    "chapter_title|$sourceId|$mangaId|$chapterId"

fun reconcileWebtoonSegments(
    segments: List<ReaderChapterSegment>,
    freshChapters: List<Chapter>,
): List<ReaderChapterSegment> {
    if (segments.isEmpty()) return emptyList()
    val indexById = HashMap<String, Int>(freshChapters.size)
    freshChapters.forEachIndexed { idx, ch -> indexById[ch.id] = idx }
    return segments.mapNotNull { seg ->
        val newIdx = indexById[seg.chapter.id] ?: return@mapNotNull null
        val fresh = freshChapters[newIdx]
        if (seg.chapterIndex == newIdx && seg.chapter == fresh) seg else seg.copy(chapterIndex = newIdx, chapter = fresh)
    }
}
fun deduplicateChapters(chapters: List<Chapter>): List<Chapter> {
    if (chapters.size <= 1) return chapters
    val seenIds = HashSet<String>(chapters.size)
    return chapters.filter { seenIds.add(it.id) }
}

/**
 * The fallback for a catalog whose chapters carry no number at all: how many chapters it lists.
 * Sources re-list a chapter under a fresh id (another upload of "Chapter 268"), which would make a
 * 291-chapter series look like it has 303, so the count is by chapter number and decimals (2.3) are
 * their own chapter. A chapter without a number is counted by its title, and an entry with neither
 * counts on its own.
 */
fun countDistinctChapters(chapters: List<Chapter>): Int {
    if (chapters.size <= 1) return chapters.size
    val seen = HashSet<String>(chapters.size)
    var unnamed = 0
    for (chapter in chapters) {
        val key = when {
            chapter.number > 0.0 -> "n${chapter.number}"
            chapter.title.isNotBlank() -> "t${chapter.title.trim().lowercase()}"
            else -> null
        }
        if (key == null) unnamed++ else seen.add(key)
    }
    return seen.size + unnamed
}

/**
 * The chapter total a row counts to, for "Ch. 64/290": the latest chapter number a source lists,
 * which stays right while a listing is partial and needs no de-duplication. A catalog that also
 * lists a chapter 0 (a prologue) has one chapter more than its newest number. A catalog with no
 * numbered chapter (named chapters only) falls back to [countDistinctChapters], so it is never 0.
 */
fun chapterTotalFor(chapters: List<Chapter>): Int {
    var latest = 0.0
    var prologue = false
    for (chapter in chapters) {
        val number = chapter.number
        if (number > latest) latest = number
        if (number == 0.0) prologue = true
    }
    if (latest < 1.0) return countDistinctChapters(chapters)
    return ceil(latest).toInt() + if (prologue) 1 else 0
}

private fun formatChapterBadge(chapter: Chapter): String =
    when {
        chapter.number > 0.0 -> "Ch. ${formatChapterNumber(chapter.number)}"
        chapter.title.isNotBlank() -> chapter.title.trim().take(18)
        else -> "chapter"
    }

fun resolveDetailsPrimaryAction(
    chapters: List<Chapter>,
    historyByChapterId: Map<String, HistoryCheckpoint>,
    latestForManga: HistoryCheckpoint?,
): Pair<DetailsPrimaryAction?, String?> {
    if (chapters.isEmpty()) return null to null
    if (latestForManga == null) {
        return DetailsPrimaryAction("Read first chapter", chapters.last(), isReread = false) to null
    }
    val idx = chapters.indexOfFirst { it.id == latestForManga.chapterId }
    if (idx < 0) {
        return DetailsPrimaryAction("Read first chapter", chapters.last(), isReread = false) to "Saved chapter is no longer available"
    }
    val currentChapter = chapters[idx]
    if (!latestForManga.completed) {
        return DetailsPrimaryAction("Resume ${formatChapterBadge(currentChapter)}", currentChapter, isReread = false) to null
    }
    val newerNeighbor = chapters.getOrNull(idx - 1)
    val isEligibleNext = newerNeighbor != null &&
        newerNeighbor.number > currentChapter.number &&
        historyByChapterId[newerNeighbor.id]?.completed != true
    return if (isEligibleNext) {
        DetailsPrimaryAction("Read next chapter", newerNeighbor, isReread = false) to null
    } else {
        DetailsPrimaryAction("Read again", currentChapter, isReread = true) to null
    }
}
