package com.masfana.fanacumik.cache

import com.masfana.fanacumik.platform.ioDispatcher
import java.io.File
import kotlinx.coroutines.withContext

internal actual fun createLocalStorageBridge(
    dataDirPath: String,
    cacheDirPath: String,
): LocalStorageBridge = JvmAndroidLocalStorageBridge(dataDirPath)

private class JvmAndroidLocalStorageBridge(
    dataDirPath: String,
) : LocalStorageBridge {
    private val dataDir = File(dataDirPath)
    private val baseLocalDir = File(dataDir, LOCAL_CHAPTERS_DIR_NAME)
    private val baseCanonical: File by lazy { baseLocalDir.canonicalFile }

    override val supportsDisk: Boolean = true

    override fun localChapterRelDir(sourceId: String, mangaId: String, chapterId: String): String =
        "${safePathSegment(sourceId)}/${safePathSegment(mangaId)}/${safePathSegment(chapterId)}"

    override fun localMangaRelDir(sourceId: String, mangaId: String): String =
        "${safePathSegment(sourceId)}/${safePathSegment(mangaId)}"

    override suspend fun pruneDanglingLocalFiles(
        activeChapterRelDirs: Set<String>,
        expectedFilesByRelDir: Map<String, Set<String>>,
        protectedRelDirs: Set<String>,
    ): Int = withContext(ioDispatcher) {
        var deletedCount = 0
        runCatching {
            val legacyFiles = arrayOf(
                File(dataDir, LEGACY_CACHE_INDEX_FILE_NAME),
                File(dataDir, "$LEGACY_CACHE_INDEX_FILE_NAME.tmp"),
                File(dataDir, CACHE_INDEX_FILE_NAME),
                File(dataDir, "$CACHE_INDEX_FILE_NAME.tmp"),
            )
            for (legacy in legacyFiles) {
                if (legacy.isFile && legacy.delete()) {
                    deletedCount += 1
                }
            }
            if (!baseLocalDir.isDirectory) return@runCatching
            val sourceDirs = baseLocalDir.listFiles() ?: return@runCatching
            for (sourceDir in sourceDirs) {
                if (!sourceDir.isDirectory) {
                    if ((sourceDir.name == SERIES_METADATA_FILE_NAME || sourceDir.name.endsWith(".tmp")) &&
                        sourceDir.delete()
                    ) {
                        deletedCount += 1
                    }
                    continue
                }
                val mangaDirs = sourceDir.listFiles() ?: continue
                for (mangaDir in mangaDirs) {
                    if (!mangaDir.isDirectory) {
                        if ((mangaDir.name == SERIES_METADATA_FILE_NAME || mangaDir.name.endsWith(".tmp")) &&
                            mangaDir.delete()
                        ) {
                            deletedCount += 1
                        }
                        continue
                    }
                    val entries = mangaDir.listFiles() ?: continue
                    for (entry in entries) {
                        if (!entry.isDirectory) {
                            if ((entry.name == SERIES_METADATA_FILE_NAME || entry.name.endsWith(".tmp")) &&
                                entry.delete()
                            ) {
                                deletedCount += 1
                            }
                            continue
                        }
                        val relDir = "${sourceDir.name}/${mangaDir.name}/${entry.name}"
                        if (relDir in protectedRelDirs) continue

                        val hasComplete = File(entry, ".complete").isFile
                        if (!hasComplete || relDir !in activeChapterRelDirs) {
                            if (entry.deleteRecursively()) {
                                deletedCount += 1
                            }
                            continue
                        }

                        val expectedFiles = expectedFilesByRelDir[relDir].orEmpty()
                        val files = entry.listFiles() ?: continue
                        for (file in files) {
                            if (file.isDirectory) {
                                if (file.deleteRecursively()) deletedCount += 1
                                continue
                            }
                            val name = file.name
                            val keep = (name == ".complete" || name == "manifest.json" || name in expectedFiles) &&
                                !name.endsWith(".tmp") &&
                                name != SERIES_METADATA_FILE_NAME
                            if (!keep && file.delete()) {
                                deletedCount += 1
                            }
                        }
                        pruneEmptyParents(entry)
                    }
                    pruneEmptyParents(mangaDir)
                }
                pruneEmptyParents(sourceDir)
            }
        }
        deletedCount
    }

    override suspend fun writeLocalFile(relativePath: String, bytes: ByteArray): Boolean = withContext(ioDispatcher) {
        val target = resolveUnderBase(relativePath) ?: return@withContext false
        runCatching {
            atomicWriteBytes(target, bytes)
            true
        }.getOrDefault(false)
    }

    override suspend fun readLocalText(relativePath: String): String? = withContext(ioDispatcher) {
        val target = resolveUnderBase(relativePath) ?: return@withContext null
        runCatching {
            if (target.isFile) target.readText(Charsets.UTF_8) else null
        }.getOrNull()
    }

    override suspend fun readLocalBytes(relativePath: String): ByteArray? = withContext(ioDispatcher) {
        val target = resolveUnderBase(relativePath) ?: return@withContext null
        runCatching {
            if (target.isFile) target.readBytes() else null
        }.getOrNull()
    }

    override suspend fun copyFileToLocal(sourceAbsPath: String, destRelativePath: String): Long =
        withContext(ioDispatcher) {
            val src = File(sourceAbsPath)
            if (!src.isFile) return@withContext 0L
            val dest = resolveUnderBase(destRelativePath) ?: return@withContext 0L
            runCatching {
                dest.parentFile?.mkdirs()
                val tmp = File(dest.parentFile, "${dest.name}.tmp")
                src.inputStream().use { input ->
                    tmp.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                replaceWithTmp(tmp, dest)
                if (dest.isFile) dest.length() else 0L
            }.getOrDefault(0L)
        }

    override suspend fun deleteLocalPath(relativePath: String): Boolean = withContext(ioDispatcher) {
        val target = resolveUnderBase(relativePath) ?: return@withContext false
        runCatching {
            if (!target.exists()) return@runCatching false
            val deleted = target.deleteRecursively()
            if (deleted) {
                pruneEmptyParents(target.parentFile)
            }
            deleted
        }.getOrDefault(false)
    }

    override suspend fun clearAllLocalFiles() {
        withContext(ioDispatcher) {
            runCatching {
                if (baseLocalDir.exists()) {
                    baseLocalDir.deleteRecursively()
                }
            }
        }
    }

    override fun resolveLocalFileUri(relativePath: String): String? {
        val target = resolveUnderBase(relativePath) ?: return null
        return if (target.isFile) target.toURI().toString() else null
    }

    override fun resolveLocalFilePath(relativePath: String): String? {
        val target = resolveUnderBase(relativePath) ?: return null
        return if (target.isFile) target.absolutePath else null
    }

    override suspend fun scanLocalChapters(): List<LocalChapterDiskRecord> = withContext(ioDispatcher) {
        if (!baseLocalDir.isDirectory) return@withContext emptyList()
        val results = ArrayList<LocalChapterDiskRecord>()
        val sourceDirs = baseLocalDir.listFiles() ?: return@withContext emptyList()
        for (sourceDir in sourceDirs) {
            if (!sourceDir.isDirectory) continue
            val mangaDirs = sourceDir.listFiles() ?: continue
            for (mangaDir in mangaDirs) {
                if (!mangaDir.isDirectory) continue
                val chapterDirs = mangaDir.listFiles() ?: continue
                for (chapterDir in chapterDirs) {
                    if (!chapterDir.isDirectory) continue
                    val files = chapterDir.listFiles() ?: continue
                    var manifestText: String? = null
                    var isComplete = false
                    var totalBytes = 0L
                    var updatedAtMs = chapterDir.lastModified()
                    val fileSizes = LinkedHashMap<String, Long>()

                    for (file in files) {
                        if (!file.isFile) continue
                        val name = file.name
                        if (name.endsWith(".tmp")) continue
                        val len = file.length()
                        totalBytes += len
                        val mod = file.lastModified()
                        if (mod > updatedAtMs) updatedAtMs = mod

                        when (name) {
                            "manifest.json" -> {
                                manifestText = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                            }
                            ".complete" -> {
                                isComplete = true
                            }
                            else -> {
                                fileSizes[name] = len
                            }
                        }
                    }

                    if (manifestText != null || fileSizes.isNotEmpty()) {
                        results.add(
                            LocalChapterDiskRecord(
                                relDir = "${sourceDir.name}/${mangaDir.name}/${chapterDir.name}",
                                manifestText = manifestText,
                                isComplete = isComplete,
                                totalBytes = totalBytes,
                                fileSizesByName = fileSizes,
                                updatedAtMs = updatedAtMs,
                            ),
                        )
                    }
                }
            }
        }
        results
    }

    private fun resolveUnderBase(relativePath: String): File? {
        if (relativePath.isBlank()) return null
        val cleaned = relativePath.replace('\\', '/').trimStart('/')
        if (cleaned.isEmpty()) return null
        val candidate = File(baseLocalDir, cleaned)
        val basePath = baseCanonical.path
        val candPath = runCatching { candidate.canonicalFile.path }.getOrNull() ?: return null
        if (!candPath.startsWith(basePath + File.separator)) return null
        return candidate
    }

    private fun atomicWriteBytes(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        replaceWithTmp(tmp, target)
    }

    private fun replaceWithTmp(tmp: File, target: File) {
        if (tmp.renameTo(target)) return
        if (target.exists()) {
            target.delete()
        }
        if (tmp.renameTo(target)) return
        tmp.copyTo(target, overwrite = true)
        tmp.delete()
    }

    private fun pruneEmptyParents(startDir: File?) {
        var dir = startDir
        while (dir != null) {
            val canonical = runCatching { dir.canonicalFile }.getOrNull() ?: break
            if (canonical == baseCanonical) break
            val children = dir.list()
            if (children == null || children.isNotEmpty()) break
            if (!dir.delete()) break
            dir = dir.parentFile
        }
    }

    private companion object {
        const val LOCAL_CHAPTERS_DIR_NAME = "local-chapters"
        const val LEGACY_CACHE_INDEX_FILE_NAME = "cache-index.json"
        const val CACHE_INDEX_FILE_NAME = "cache-index-v1.json"
        const val SERIES_METADATA_FILE_NAME = "series.json"
    }
}
