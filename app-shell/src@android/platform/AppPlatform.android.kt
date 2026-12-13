package com.masfana.fanacumik.platform

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import coil3.compose.LocalPlatformContext
import coil3.disk.DiskCache
import com.masfana.fanacumik.data.HistoryStore
import com.masfana.fanacumik.data.SettingsStore
import com.masfana.fanacumik.data.createReadingHistoryStore
import com.masfana.fanacumik.data.createSettingsStore
import io.ktor.client.HttpClient
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okio.Path.Companion.toPath

private class AndroidAppPlatform(
    private val appContext: Context,
) : AppPlatform {
    override val isAndroid: Boolean = true
    override val dataDirPath: String = appContext.filesDir.absolutePath
    override val cacheDirPath: String = appContext.cacheDir.absolutePath
    override val defaultFullscreen: Boolean = true
    override val defaultKeepScreenOn: Boolean = true
    // A quarter of the heap, never above the old fixed cap: low-RAM devices get a smaller bitmap cache.
    override val memoryCacheMaxBytes: Long =
        (Runtime.getRuntime().maxMemory() / 4).coerceAtMost(96L * 1024L * 1024L)

    override fun ensureDirectories() {
        File(dataDirPath).mkdirs()
        File(cacheDirPath).mkdirs()
    }

    private val okHttpClient: OkHttpClient = buildAppOkHttpClient()

    override fun createHttpClient(): HttpClient = createAppHttpClient(okHttpClient)

    override fun observeMemoryTrim(): Flow<Unit> = callbackFlow {
        val callback = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) trySend(Unit)
            }

            @Suppress("OVERRIDE_DEPRECATION")
            override fun onLowMemory() {
                trySend(Unit)
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        }
        appContext.registerComponentCallbacks(callback)
        awaitClose { appContext.unregisterComponentCallbacks(callback) }
    }

    override fun observeUnmeteredNetwork(): Flow<Boolean> = callbackFlow {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            trySend(false)
            close()
            return@callbackFlow
        }

        fun checkCurrent(): Boolean {
            val active = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(active) ?: return false
            return isUnmeteredValidated(caps)
        }

        trySend(checkCurrent())

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // A network switch leaves pooled sockets dead and OkHttp does not observe Android network changes.
                okHttpClient.connectionPool.evictAll()
                trySend(checkCurrent())
            }

            override fun onLost(network: Network) {
                okHttpClient.connectionPool.evictAll()
                trySend(checkCurrent())
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                trySend(checkCurrent())
            }
        }

        val registered = runCatching {
            cm.registerDefaultNetworkCallback(callback)
            true
        }.getOrDefault(false)

        if (!registered) {
            trySend(false)
        }

        awaitClose {
            if (registered) {
                runCatching { cm.unregisterNetworkCallback(callback) }
            }
        }
    }.distinctUntilChanged()

    private fun isUnmeteredValidated(caps: NetworkCapabilities): Boolean {
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return hasInternet && unmetered
    }

    override fun createDiskCache(name: String, maxSizeBytes: Long): DiskCache? {
        ensureDirectories()
        return DiskCache.Builder()
            .directory(File(cacheDirPath, name).absolutePath.toPath())
            .maxSizeBytes(maxSizeBytes)
            .build()
    }

    override fun createHistoryStore(dbPath: String): HistoryStore = createReadingHistoryStore(dbPath)
    override fun createSettingsStore(scope: CoroutineScope): SettingsStore =
        createSettingsStore(dataDirPath, scope)
}

private object AndroidServicesHolder {
    @Volatile
    private var instance: AppServices? = null

    fun peekOrNull(): AppServices? = instance

    fun get(context: Context): AppServices {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: run {
                val appContext = context.applicationContext
                AppServices(
                    platform = AndroidAppPlatform(appContext),
                    platformContext = appContext,
                ).also { instance = it }
            }
        }
    }
}

fun clearAndroidAutoCacheOnDestroyIfEnabled(context: Context) {
    val services = AndroidServicesHolder.peekOrNull() ?: return
    if (services.shouldClearCacheOnClose()) {
        // onDestroy has no coroutine scope to launch on; block briefly to flush before teardown.
        runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(1500L) {
                services.prepareForClose()
            }
        }
    }
}

@Composable
internal actual fun rememberAppServices(): AppServices {
    val platformContext = LocalPlatformContext.current
    return remember(platformContext) {
        AndroidServicesHolder.get(platformContext)
    }
}
