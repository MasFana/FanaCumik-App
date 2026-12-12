package com.masfana.fanacumik.vm

import com.masfana.fanacumik.app.UiNotifications
import com.masfana.fanacumik.cache.CacheSnapshot
import com.masfana.fanacumik.data.DnsProvider
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.domain.AppEnvironment
import com.masfana.fanacumik.reader.ImageScaleType
import com.masfana.fanacumik.reader.ReaderMode
import com.masfana.fanacumik.reader.ReaderSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsSheetUiState(
    val open: Boolean = false,
    val showPerMangaMode: Boolean = false,
    val cacheSizeBytes: Long? = null,
    val clearingCache: Boolean = false,
)

class SettingsViewModel(
    private val env: AppEnvironment,
    private val defaultFullscreen: Boolean,
    private val defaultKeepScreenOn: Boolean,
    private val routes: () -> List<AppRoute>,
    private val readerMangaKey: () -> MangaKey?,
    private val onAutoNextDisabled: () -> Unit,
    private val cancelImageSpeculation: () -> Unit,
    private val showReaderChrome: () -> Unit,
    private val combinedCacheSizeBytes: suspend () -> Long,
    private val inspectCacheSnapshot: suspend () -> CacheSnapshot,
    private val clearAutoCacheFiles: suspend () -> Result<Unit>,
    private val setCachePolicyState: (
        cacheEnabled: Boolean,
        maxCacheSizeMb: Int,
        clearCacheOnClose: Boolean,
    ) -> Unit,
    private val enforceCacheBudget: suspend () -> Unit,
    private val cacheManagerHasSnapshot: () -> Boolean,
    private val setCacheManagerSnapshot: (CacheSnapshot) -> Unit,
) {

    private val _settings = MutableStateFlow(ReaderSettings(fullscreen = defaultFullscreen, keepScreenOn = defaultKeepScreenOn))

    init {
        env.scope.launch {
            env.settings.settings.collect { loaded ->
                _settings.value = loaded
            }
        }
    }

    val settings: StateFlow<ReaderSettings> = _settings.asStateFlow()

    private val _settingsSheet = MutableStateFlow(SettingsSheetUiState())

    val settingsSheet: StateFlow<SettingsSheetUiState> = _settingsSheet.asStateFlow()

    val settingsNotices = UiNotifications()

    fun setAutoNext(enabled: Boolean) {
        if (!enabled) {
            onAutoNextDisabled()
        }
        env.scope.launch { env.settings.setAutoNext(enabled) }
    }

    fun setPrefetch(enabled: Boolean) {
        env.scope.launch {
            env.settings.setPrefetch(enabled)
            if (!enabled) {
                cancelImageSpeculation()
            }
        }
    }

    fun setAutoScrollSeconds(seconds: Int) {
        env.scope.launch { env.settings.setAutoScrollSeconds(seconds) }
    }

    fun setImageScaleType(type: ImageScaleType) {
        env.scope.launch { env.settings.setImageScaleType(type) }
    }

    // The resolver reads DnsConfig per new connection, so these apply without rebuilding clients.
    fun setDnsEnabled(enabled: Boolean) {
        env.scope.launch { env.settings.setDnsEnabled(enabled) }
    }

    fun setDnsProvider(provider: DnsProvider) {
        env.scope.launch { env.settings.setDnsProvider(provider) }
    }

    fun setDnsCustomEndpoints(endpoints: List<String>) {
        env.scope.launch { env.settings.setDnsCustomEndpoints(endpoints) }
    }

    fun setAutoHideControls(enabled: Boolean) {
        env.scope.launch {
            env.settings.setAutoHideControls(enabled)
            if (!enabled) {
                showReaderChrome()
            }
        }
    }

    fun setReduceMotion(enabled: Boolean) {
        env.scope.launch { env.settings.setReduceMotion(enabled) }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        env.scope.launch { env.settings.setKeepScreenOn(enabled) }
    }

    fun setFullscreen(enabled: Boolean) {
        env.scope.launch { env.settings.setFullscreen(enabled) }
    }

    fun setCacheEnabled(enabled: Boolean) {
        env.scope.launch {
            env.settings.setCacheEnabled(enabled)
            setCachePolicyState(
                enabled,
                _settings.value.maxCacheSizeMb,
                _settings.value.clearCacheOnClose,
            )
        }
    }

    fun setClearCacheOnClose(enabled: Boolean) {
        env.scope.launch {
            env.settings.setClearCacheOnClose(enabled)
            setCachePolicyState(
                _settings.value.cacheEnabled,
                _settings.value.maxCacheSizeMb,
                enabled,
            )
        }
    }

    fun setDataSaver(enabled: Boolean) {
        env.scope.launch { env.settings.setDataSaver(enabled) }
    }

    fun setMaxCacheSizeMb(sizeMb: Int) {
        env.scope.launch {
            env.settings.setMaxCacheSizeMb(sizeMb)
            setCachePolicyState(
                _settings.value.cacheEnabled,
                sizeMb,
                _settings.value.clearCacheOnClose,
            )
            enforceCacheBudget()
            if (_settingsSheet.value.open) {
                val size = combinedCacheSizeBytes()
                _settingsSheet.update { it.copy(cacheSizeBytes = size) }
            }
            if (routes().lastOrNull() == AppRoute.CacheManager || cacheManagerHasSnapshot()) {
                val snap = inspectCacheSnapshot()
                setCacheManagerSnapshot(snap)
            }
        }
    }

    fun toggleFullscreenFromShortcut() {
        if (routes().lastOrNull() !is AppRoute.Reader) return
        setFullscreen(!_settings.value.fullscreen)
    }

    fun setReaderMode(mode: ReaderMode) {
        val key = readerMangaKey() ?: return
        env.scope.launch { env.settings.setReaderMode(key, mode) }
    }

    fun clearAutoCaches() = clearCaches()

    fun clearCaches() {
        env.scope.launch {
            _settingsSheet.update { it.copy(clearingCache = true) }
            var feedback = "Could not clear cache."
            try {
                if (clearAutoCacheFiles().isSuccess) {
                    feedback = "Auto-cache cleared. Saved offline chapters kept."
                }
                val newSize = runCatching { combinedCacheSizeBytes() }
                    .getOrElse { _settingsSheet.value.cacheSizeBytes ?: 0L }
                _settingsSheet.update { it.copy(cacheSizeBytes = newSize) }
                if (cacheManagerHasSnapshot()) {
                    val snap = runCatching { inspectCacheSnapshot() }.getOrNull()
                    if (snap != null) {
                        setCacheManagerSnapshot(snap)
                    }
                }
            } finally {
                _settingsSheet.update { it.copy(clearingCache = false) }
                settingsNotices.show(feedback)
            }
        }
    }

    fun openSettingsSheet(fromReader: Boolean, lastKnownCacheBytes: Long?) {
        val lastKnownBytes = _settingsSheet.value.cacheSizeBytes
            ?: lastKnownCacheBytes
        _settingsSheet.value = SettingsSheetUiState(
            open = true,
            showPerMangaMode = fromReader,
            cacheSizeBytes = lastKnownBytes,
        )
        env.scope.launch {
            val size = combinedCacheSizeBytes()
            _settingsSheet.update { it.copy(cacheSizeBytes = size) }
        }
    }

    fun closeSettingsSheet() {
        _settingsSheet.update { it.copy(open = false) }
    }

    fun settingsSheetCacheBytes(): Long? = _settingsSheet.value.cacheSizeBytes

    fun setSettingsSheetCacheBytes(bytes: Long) {
        _settingsSheet.update { it.copy(cacheSizeBytes = bytes) }
    }

}
