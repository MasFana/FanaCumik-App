package com.masfana.fanacumik.catalog

import com.masfana.fanacumik.data.Chapter
import com.masfana.fanacumik.data.HistoryCheckpoint

fun formatChapterNumber(number: Double): String {
    val asLong = number.toLong()
    return if (number == asLong.toDouble()) asLong.toString() else number.toString()
}

fun formatChapterLabel(chapter: Chapter): String {
    val numText = formatChapterNumber(chapter.number)
    val rawTitle = chapter.title.trim()
    return when {
        rawTitle.isEmpty() -> "Chapter $numText"
        rawTitle.equals("Chapter $numText", ignoreCase = true) ||
                rawTitle.equals("Ch. $numText", ignoreCase = true) ||
                rawTitle.equals(numText, ignoreCase = true) -> "Chapter $numText"

        rawTitle.startsWith("Chapter $numText", ignoreCase = true) -> rawTitle
        else -> "Chapter $numText · $rawTitle"
    }
}

fun formatHistoryChapterProgress(entry: HistoryCheckpoint): String {
    val num = entry.chapterNumber
    val total = entry.chapterTotal
    if (num != null && num >= 0.0) {
        val numText = formatChapterNumber(num)
        // A total below the chapter number means the two came from different chapter listings, so
        // print the chapter alone instead of an impossible "Ch. 590/46".
        val base = if (total != null && total >= num) "Ch. $numText/$total" else "Ch. $numText"
        val rawTitle = entry.chapterTitle.trim()
        val isRedundant = rawTitle.isEmpty() ||
            rawTitle.equals("Chapter $numText", ignoreCase = true) ||
            rawTitle.equals("Ch. $numText", ignoreCase = true) ||
            rawTitle.equals(numText, ignoreCase = true)
        return if (isRedundant) base else "$base · $rawTitle"
    }
    return entry.chapterTitle
}

fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${((kb * 10).toInt() / 10.0)} KB"
    val mb = kb / 1024.0
    return "${((mb * 10).toInt() / 10.0)} MB"
}

private const val DAY_MS = 86_400_000L

fun historyBucket(updatedAtMs: Long, nowMs: Long): String {
    val todayDay = nowMs / DAY_MS
    val entryDay = updatedAtMs / DAY_MS
    val dayDiff = todayDay - entryDay
    return when {
        dayDiff <= 0L -> "Today"
        dayDiff == 1L -> "Yesterday"
        dayDiff <= 8L -> "Previous 7 days"
        else -> "Older"
    }
}

fun formatRelativeTime(updatedAtMs: Long, nowMs: Long): String {
    val diffMs = (nowMs - updatedAtMs).coerceAtLeast(0L)
    val seconds = diffMs / 1000L
    if (seconds < 60L) return "just now"
    val minutes = seconds / 60L
    if (minutes < 60L) return "${minutes}m ago"
    val hours = minutes / 60L
    if (hours < 24L) return "${hours}h ago"
    val days = hours / 24L
    return "${days}d ago"
}
