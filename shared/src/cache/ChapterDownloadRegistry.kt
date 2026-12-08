package com.masfana.fanacumik.cache

import com.masfana.fanacumik.data.MangaKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One owner for chapter downloads: the live jobs, the running or failed progress, and the finished
 * rows. A chapter sits in exactly one of the two published maps, so "downloaded" and "in progress"
 * can never both be true.
 */
internal class ChapterDownloadRegistry {
    private val jobMutex = Mutex()
    private val jobs = LinkedHashMap<ChapterDownloadKey, Job>()

    private val _completed =
        MutableStateFlow<Map<MangaKey, Map<String, ChapterDownloadProgress>>>(emptyMap())
    val completed: StateFlow<Map<MangaKey, Map<String, ChapterDownloadProgress>>> =
        _completed.asStateFlow()

    private val _progress =
        MutableStateFlow<Map<ChapterDownloadKey, ChapterDownloadProgress>>(emptyMap())
    val progress: StateFlow<Map<ChapterDownloadKey, ChapterDownloadProgress>> =
        _progress.asStateFlow()

    /** The job map is reachable only through [WithJobs], so every mutation holds the lock. */
    suspend fun <R> withJobs(block: suspend (WithJobs) -> R): R =
        jobMutex.withLock { block(WithJobs(jobs)) }

    inner class WithJobs internal constructor(private val map: LinkedHashMap<ChapterDownloadKey, Job>) {
        fun isLive(key: ChapterDownloadKey): Boolean = map[key]?.isActive == true

        fun put(key: ChapterDownloadKey, job: Job) {
            map[key] = job
        }

        fun removeIfCurrent(key: ChapterDownloadKey, job: Job) {
            if (map[key] === job) map.remove(key)
        }

        fun remove(key: ChapterDownloadKey): Job? = map.remove(key)

        fun removeMatching(mangaKey: MangaKey): List<Pair<String, Job>> {
            val matched = map.entries.filter { it.key.mangaKey == mangaKey }
            matched.forEach { map.remove(it.key) }
            return matched.map { it.key.chapterId to it.value }
        }

        fun takeAll(): List<Job> {
            val all = map.values.toList()
            map.clear()
            return all
        }

        fun liveKeys(): Set<ChapterDownloadKey> = map.keys.toSet()
    }

    fun completedFor(mangaKey: MangaKey): Map<String, ChapterDownloadProgress>? = _completed.value[mangaKey]

    fun publish(mangaKey: MangaKey, progress: ChapterDownloadProgress) {
        val key = ChapterDownloadKey(mangaKey, progress.chapterId)
        if (progress.isCompleted) {
            _completed.update { current ->
                val next = LinkedHashMap(current)
                val mangaChapters = LinkedHashMap(current[mangaKey].orEmpty())
                mangaChapters[progress.chapterId] = progress
                next[mangaKey] = mangaChapters
                next
            }
            _progress.update { it - key }
        } else {
            _progress.update { it + (key to progress) }
        }
    }

    /**
     * Bulk seed of the running map. It fills gaps only: an entry is added only when its key is not
     * already in [_progress] and its chapter is not already completed for that manga. A seed can
     * therefore neither clobber a newer counter nor bring a finished chapter back into the running
     * map.
     */
    fun publishAll(entries: Map<ChapterDownloadKey, ChapterDownloadProgress>) {
        if (entries.isEmpty()) return
        _progress.update { current ->
            val completed = _completed.value
            val additions = entries.filterKeys { key ->
                key !in current && completed[key.mangaKey]?.get(key.chapterId)?.isCompleted != true
            }
            if (additions.isEmpty()) current else current + additions
        }
    }

    fun clearProgress(mangaKey: MangaKey, chapterId: String) {
        _progress.update { it - ChapterDownloadKey(mangaKey, chapterId) }
    }

    fun removeChapter(mangaKey: MangaKey, chapterId: String) {
        _completed.update { current ->
            val existingMap = current[mangaKey] ?: return@update current
            if (chapterId !in existingMap) return@update current
            val next = LinkedHashMap(current)
            val mangaChapters = LinkedHashMap(existingMap)
            mangaChapters.remove(chapterId)
            if (mangaChapters.isEmpty()) next.remove(mangaKey) else next[mangaKey] = mangaChapters
            next
        }
        clearProgress(mangaKey, chapterId)
    }

    fun removeManga(mangaKey: MangaKey) {
        _completed.update { it - mangaKey }
        _progress.update { map -> map.filterKeys { it.mangaKey != mangaKey } }
    }

    fun mergeCompleted(entries: Map<MangaKey, Map<String, ChapterDownloadProgress>>) {
        if (entries.isEmpty()) return
        _completed.update { current -> current + entries }
    }

    fun editCompleted(transform: (Map<MangaKey, Map<String, ChapterDownloadProgress>>) -> Map<MangaKey, Map<String, ChapterDownloadProgress>>) {
        _completed.update(transform)
    }

    fun clear() {
        _completed.value = emptyMap()
        _progress.value = emptyMap()
    }
}