package com.masfana.fanacumik.vm

import com.masfana.fanacumik.catalog.formatChapterNumber
import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.HistoryCheckpoint
import com.masfana.fanacumik.reader.ReaderChapterSegment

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
