package com.masfana.fanacumik.platform

import coil3.PlatformContext
import coil3.disk.DiskCache
import com.masfana.fanacumik.data.HistoryStore
import com.masfana.fanacumik.data.SettingsStore
import com.masfana.fanacumik.data.createReadingHistoryStore
import com.masfana.fanacumik.data.createSettingsStore
import com.masfana.fanacumik.vm.MangaAppViewModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.http.Url
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

/**
 * The close hook every host calls on shutdown — `prepareForClose()` (desktop window close, Android
 * `onDestroy`) and the `flushActiveCheckpoint()` the desktop close dialog retries on. The checkpoint
 * handler is registered by the shell at startup, so these tests drive the entry the platform calls and
 * assert the handler is reached, that a failing flush does not escape the hook, and that the boolean
 * the dialog reacts to is the handler's.
 */
class CloseHookTest {

    private val tempDir: File = Files.createTempDirectory("fana-close-hook").toFile()
    private val started = mutableListOf<AppServices>()

    /** Real SQLite/DataStore services over a temp dir; the API origin refuses connections. */
    private fun services(): AppServices =
        AppServices(platform = TestPlatform(tempDir), platformContext = PlatformContext.INSTANCE).also { started += it }

    @AfterTest
    fun tearDown() {
        runBlocking {
            // Stop the services' own work first: close() closes the store before cancelling its scope,
            // which would otherwise surface "ReadingHistory has been closed" from the teardown path.
            started.forEach { services ->
                services.scope.cancel()
                runCatching { services.close() }
            }
        }
        tempDir.deleteRecursively()
    }

    @Test
    fun `prepareForClose reaches the registered checkpoint handler once`() = runBlocking {
        val services = services()
        var calls = 0
        services.activeFlushCheckpoint = { calls++; true }

        services.prepareForClose()

        assertEquals(1, calls, "the close hook must flush the registered checkpoint")
    }

    @Test
    fun `a failing flush does not escape the close hook`() = runBlocking {
        val services = services()
        services.activeFlushCheckpoint = { throw IOException("disk gone") }

        // The host hooks (desktop window close, android onDestroy) are not allowed to crash the app;
        // a failed flush surfaces through flushActiveCheckpoint() instead.
        services.prepareForClose()
    }

    @Test
    fun `flushActiveCheckpoint reports the handler result to the close dialog`() = runBlocking {
        val services = services()
        services.activeFlushCheckpoint = { true }
        assertTrue(services.flushActiveCheckpoint())

        services.activeFlushCheckpoint = { false }
        assertFalse(services.flushActiveCheckpoint(), "a rejected write must reach the retry dialog")
    }

    @Test
    fun `prepareForClose without a reader open is a no-op`() = runBlocking {
        val services = services()
        // No handler registered yet: the shell only registers it when it builds the reader.
        services.prepareForClose()
        assertTrue(services.flushActiveCheckpoint(), "nothing pending is a successful flush")
    }

    @Test
    fun `the shell registers the checkpoint handler on startup`() = runBlocking {
        val services = services()
        assertNull(services.activeFlushCheckpoint, "nothing registers a handler before the shell exists")

        // Building the shell is what wires `activeFlushCheckpoint` to the reader; without it the platform
        // close hooks above would be inert.
        MangaAppViewModel(services, PlatformContext.INSTANCE)

        val handler = assertNotNull(services.activeFlushCheckpoint, "the shell must register the checkpoint handler")
        assertTrue(handler(), "a shell with no reader session has nothing to flush")
    }
}

/** A filesystem platform over a temp dir: real SQLite history and real DataStore settings, no UI. */
private class TestPlatform(private val root: File) : AppPlatform {
    private val dataDir = File(root, "data")
    override val isAndroid: Boolean = false
    override val isDesktop: Boolean = true
    override val dataDirPath: String = dataDir.absolutePath
    override val cacheDirPath: String = File(root, "cache").absolutePath
    override val defaultFullscreen: Boolean = false
    override val defaultKeepScreenOn: Boolean = false

    override fun ensureDirectories() {
        File(dataDirPath).mkdirs()
        File(cacheDirPath).mkdirs()
    }

    // Nothing in these tests may leave the machine: a refused origin keeps the shell's prefetch failed.
    override val apiOrigin: Url get() = Url("http://127.0.0.1:1/")

    override fun createHttpClient(): HttpClient = HttpClient(OkHttp)
    override fun observeUnmeteredNetwork(): Flow<Boolean> = flowOf(true)
    override fun createDiskCache(name: String, maxSizeBytes: Long): DiskCache? = null
    override fun createHistoryStore(dbPath: String): HistoryStore = createReadingHistoryStore(dbPath)
    override fun createSettingsStore(scope: CoroutineScope): SettingsStore = createSettingsStore(dataDirPath, scope)
}