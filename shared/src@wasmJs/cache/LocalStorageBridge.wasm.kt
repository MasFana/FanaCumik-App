package com.masfana.fanacumik.cache

internal actual fun createLocalStorageBridge(
    dataDirPath: String,
    cacheDirPath: String,
): LocalStorageBridge = WasmLocalStorageBridge()

private class WasmLocalStorageBridge : LocalStorageBridge {
    override val supportsDisk: Boolean = false

    override fun localChapterRelDir(sourceId: String, mangaId: String, chapterId: String): String =
        "${safePathSegment(sourceId)}/${safePathSegment(mangaId)}/${safePathSegment(chapterId)}"

    override fun localMangaRelDir(sourceId: String, mangaId: String): String =
        "${safePathSegment(sourceId)}/${safePathSegment(mangaId)}"

    override suspend fun pruneDanglingLocalFiles(
        activeChapterRelDirs: Set<String>,
        expectedFilesByRelDir: Map<String, Set<String>>,
        protectedRelDirs: Set<String>,
    ): Int = 0

    override suspend fun writeLocalFile(relativePath: String, bytes: ByteArray): Boolean = false

    // No local store on wasm: the caller keeps its in-memory write path.
    override suspend fun openLocalFileSink(relativePath: String): LocalFileSink? = null

    override suspend fun readLocalText(relativePath: String): String? = null

    override suspend fun readLocalBytes(relativePath: String): ByteArray? = null

    override suspend fun localFileSize(relativePath: String): Long? = null

    override suspend fun listLocalDir(relativeDir: String): List<Pair<String, Long>> = emptyList()

    override suspend fun copyFileToLocal(sourceAbsPath: String, destRelativePath: String): Long = 0L

    override suspend fun deleteLocalPath(relativePath: String): Boolean = false

    override suspend fun clearAllLocalFiles() = Unit

    override fun resolveLocalFileUri(relativePath: String): String? = null

    override fun resolveLocalFilePath(relativePath: String): String? = null

    override suspend fun scanLocalChapters(): List<LocalChapterDiskRecord> = emptyList()
}
