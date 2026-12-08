package com.masfana.fanacumik.reader

import androidx.compose.runtime.Immutable
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.masfana.fanacumik.data.DnsProvider
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.data.SettingsStore
import com.masfana.fanacumik.data.parseDnsEndpoints
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.io.IOException

internal enum class ReaderMode(val label: String, val shortLabel: String) {
    WEBTOON("Webtoon (Scroll)", "Scroll"),
    PAGED_RTL("Paged (Right to Left)", "RTL"),
    PAGED_LTR("Paged (Left to Right)", "LTR"),
}

internal enum class ImageScaleType(val label: String) {
    FIT_SCREEN("Fit screen"),
    STRETCH("Stretch"),
    FIT_WIDTH("Fit width"),
    FIT_HEIGHT("Fit height"),
    ORIGINAL_SIZE("Original size"),
}

@Immutable
internal data class ReaderSettings(
    val autoNext: Boolean = false,
    val prefetch: Boolean = true,
    val autoScrollSeconds: Int = 12,
    val autoHideControls: Boolean = true,
    val reduceMotion: Boolean = false,
    val keepScreenOn: Boolean = true,
    val fullscreen: Boolean = false,
    val lastSourceId: String? = null,
    val cacheEnabled: Boolean = true,
    val maxCacheSizeMb: Int = 512,
    val clearCacheOnClose: Boolean = false,
    val cacheOnUnmeteredOnly: Boolean = false,
    val imageScaleType: ImageScaleType = ImageScaleType.FIT_SCREEN,
    val dnsEnabled: Boolean = false,
    val dnsProvider: DnsProvider = DnsProvider.CLOUDFLARE,
    val dnsCustomEndpoints: List<String> = emptyList(),
) {
    companion object {
        val AUTO_SCROLL_CHOICES = listOf(5, 8, 12, 20, 30)
        const val AUTO_SCROLL_MIN_SECONDS = 1
        const val AUTO_SCROLL_MAX_SECONDS = 300
        val MAX_CACHE_SIZE_CHOICES = listOf(128, 256, 512, 1024)
        const val MAX_CACHE_SIZE_MIN_MB = 32
        const val MAX_CACHE_SIZE_MAX_MB = 8192
    }
}

internal class ReaderPreferences(
    private val store: SettingsStore,
    private val defaultFullscreen: Boolean,
    private val defaultKeepScreenOn: Boolean,
) {
    private object Keys {
        val AUTO_NEXT = booleanPreferencesKey("auto_next")
        val PREFETCH = booleanPreferencesKey("prefetch")
        val AUTO_SCROLL_SECONDS = intPreferencesKey("auto_scroll_seconds")
        val AUTO_HIDE_CONTROLS = booleanPreferencesKey("auto_hide_controls")
        val REDUCE_MOTION = booleanPreferencesKey("reduce_motion")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val FULLSCREEN = booleanPreferencesKey("fullscreen")
        val LAST_SOURCE_ID = stringPreferencesKey("last_source_id")
        val CACHE_ENABLED = booleanPreferencesKey("cache_enabled")
        val MAX_CACHE_SIZE_MB = intPreferencesKey("max_cache_size_mb")
        val CLEAR_CACHE_ON_CLOSE = booleanPreferencesKey("clear_cache_on_close")
        val CACHE_ON_UNMETERED_ONLY = booleanPreferencesKey("cache_on_unmetered_only")
        val IMAGE_SCALE_TYPE = intPreferencesKey("image_scale_type")
        val DNS_ENABLED = booleanPreferencesKey("dns_enabled")
        val DNS_PROVIDER = stringPreferencesKey("dns_provider")
        val DNS_CUSTOM_ENDPOINTS = stringPreferencesKey("dns_custom_endpoints")
    }

    private val safeData: Flow<Preferences> = store.data.catch { error ->
        if (error is IOException) {
            emit(emptyPreferences())
        } else {
            throw error
        }
    }

    val settings: Flow<ReaderSettings> = safeData.map { prefs ->
        val speed = prefs[Keys.AUTO_SCROLL_SECONDS]
            ?.coerceIn(ReaderSettings.AUTO_SCROLL_MIN_SECONDS, ReaderSettings.AUTO_SCROLL_MAX_SECONDS)
            ?: 12
        val maxCacheSizeMb = prefs[Keys.MAX_CACHE_SIZE_MB]
            ?.coerceIn(ReaderSettings.MAX_CACHE_SIZE_MIN_MB, ReaderSettings.MAX_CACHE_SIZE_MAX_MB)
            ?: 512
        ReaderSettings(
            autoNext = prefs[Keys.AUTO_NEXT] ?: false,
            prefetch = prefs[Keys.PREFETCH] ?: true,
            autoScrollSeconds = speed,
            autoHideControls = prefs[Keys.AUTO_HIDE_CONTROLS] ?: true,
            reduceMotion = prefs[Keys.REDUCE_MOTION] ?: false,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: defaultKeepScreenOn,
            fullscreen = prefs[Keys.FULLSCREEN] ?: defaultFullscreen,
            lastSourceId = prefs[Keys.LAST_SOURCE_ID],
            cacheEnabled = prefs[Keys.CACHE_ENABLED] ?: true,
            maxCacheSizeMb = maxCacheSizeMb,
            clearCacheOnClose = prefs[Keys.CLEAR_CACHE_ON_CLOSE] ?: false,
            cacheOnUnmeteredOnly = prefs[Keys.CACHE_ON_UNMETERED_ONLY] ?: false,
            imageScaleType = ImageScaleType.entries.getOrElse(prefs[Keys.IMAGE_SCALE_TYPE] ?: 0) { ImageScaleType.FIT_SCREEN },
            dnsEnabled = prefs[Keys.DNS_ENABLED] ?: false,
            dnsProvider = DnsProvider.fromId(prefs[Keys.DNS_PROVIDER]),
            dnsCustomEndpoints = parseDnsEndpoints(prefs[Keys.DNS_CUSTOM_ENDPOINTS]),
        )
    }

    fun readerModeFor(mangaKey: MangaKey): Flow<ReaderMode> {
        val key = modeKey(mangaKey)
        return safeData.map { prefs ->
            val raw = prefs[key]
            ReaderMode.entries.firstOrNull { it.name == raw } ?: ReaderMode.WEBTOON
        }
    }

    suspend fun setAutoNext(enabled: Boolean) {
        store.edit { it[Keys.AUTO_NEXT] = enabled }
    }

    suspend fun setPrefetch(enabled: Boolean) {
        store.edit { it[Keys.PREFETCH] = enabled }
    }

    suspend fun setAutoScrollSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(ReaderSettings.AUTO_SCROLL_MIN_SECONDS, ReaderSettings.AUTO_SCROLL_MAX_SECONDS)
        store.edit { it[Keys.AUTO_SCROLL_SECONDS] = clamped }
    }

    suspend fun setAutoHideControls(enabled: Boolean) {
        store.edit { it[Keys.AUTO_HIDE_CONTROLS] = enabled }
    }

    suspend fun setReduceMotion(enabled: Boolean) {
        store.edit { it[Keys.REDUCE_MOTION] = enabled }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        store.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setFullscreen(enabled: Boolean) {
        store.edit { it[Keys.FULLSCREEN] = enabled }
    }

    suspend fun setLastSourceId(sourceId: String) {
        store.edit { it[Keys.LAST_SOURCE_ID] = sourceId }
    }

    suspend fun setCacheEnabled(enabled: Boolean) {
        store.edit { it[Keys.CACHE_ENABLED] = enabled }
    }

    suspend fun setMaxCacheSizeMb(sizeMb: Int) {
        val clamped = sizeMb.coerceIn(ReaderSettings.MAX_CACHE_SIZE_MIN_MB, ReaderSettings.MAX_CACHE_SIZE_MAX_MB)
        store.edit { it[Keys.MAX_CACHE_SIZE_MB] = clamped }
    }

    suspend fun setClearCacheOnClose(enabled: Boolean) {
        store.edit { it[Keys.CLEAR_CACHE_ON_CLOSE] = enabled }
    }

    suspend fun setCacheOnUnmeteredOnly(enabled: Boolean) {
        store.edit { it[Keys.CACHE_ON_UNMETERED_ONLY] = enabled }
    }

    suspend fun setReaderMode(mangaKey: MangaKey, mode: ReaderMode) {
        store.edit { it[modeKey(mangaKey)] = mode.name }
    }

    suspend fun setImageScaleType(type: ImageScaleType) {
        store.edit { it[Keys.IMAGE_SCALE_TYPE] = type.ordinal }
    }

    suspend fun setDnsEnabled(enabled: Boolean) {
        store.edit { it[Keys.DNS_ENABLED] = enabled }
    }

    suspend fun setDnsProvider(provider: DnsProvider) {
        store.edit { it[Keys.DNS_PROVIDER] = provider.id }
    }

    suspend fun setDnsCustomEndpoints(endpoints: List<String>) {
        store.edit { it[Keys.DNS_CUSTOM_ENDPOINTS] = endpoints.joinToString("\n") }
    }

    private fun modeKey(mangaKey: MangaKey) =
        stringPreferencesKey("mode_${mangaKey.sourceId.length}_${mangaKey.sourceId}_${mangaKey.mangaId}")

}
