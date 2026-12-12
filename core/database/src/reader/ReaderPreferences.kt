package com.masfana.fanacumik.reader

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.masfana.fanacumik.data.DnsProvider
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.data.SettingsStore
import com.masfana.fanacumik.data.parseDnsEndpoints
import com.masfana.fanacumik.domain.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.io.IOException

class ReaderPreferences(
    private val store: SettingsStore,
    private val defaultFullscreen: Boolean,
    private val defaultKeepScreenOn: Boolean,
) : SettingsRepository {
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
        val DATA_SAVER = booleanPreferencesKey("data_saver")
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

    override val settings: Flow<ReaderSettings> = safeData.map { prefs ->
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
            dataSaver = prefs[Keys.DATA_SAVER] ?: true,
            imageScaleType = ImageScaleType.entries.getOrElse(prefs[Keys.IMAGE_SCALE_TYPE] ?: 0) { ImageScaleType.FIT_SCREEN },
            dnsEnabled = prefs[Keys.DNS_ENABLED] ?: true,
            dnsProvider = DnsProvider.fromId(prefs[Keys.DNS_PROVIDER]),
            dnsCustomEndpoints = parseDnsEndpoints(prefs[Keys.DNS_CUSTOM_ENDPOINTS]),
        )
    }

    override fun readerModeFor(mangaKey: MangaKey): Flow<ReaderMode> {
        val key = modeKey(mangaKey)
        return safeData.map { prefs ->
            val raw = prefs[key]
            ReaderMode.entries.firstOrNull { it.name == raw } ?: ReaderMode.WEBTOON
        }
    }

    override suspend fun setAutoNext(enabled: Boolean) {
        store.edit { it[Keys.AUTO_NEXT] = enabled }
    }

    override suspend fun setPrefetch(enabled: Boolean) {
        store.edit { it[Keys.PREFETCH] = enabled }
    }

    override suspend fun setAutoScrollSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(ReaderSettings.AUTO_SCROLL_MIN_SECONDS, ReaderSettings.AUTO_SCROLL_MAX_SECONDS)
        store.edit { it[Keys.AUTO_SCROLL_SECONDS] = clamped }
    }

    override suspend fun setAutoHideControls(enabled: Boolean) {
        store.edit { it[Keys.AUTO_HIDE_CONTROLS] = enabled }
    }

    override suspend fun setReduceMotion(enabled: Boolean) {
        store.edit { it[Keys.REDUCE_MOTION] = enabled }
    }

    override suspend fun setKeepScreenOn(enabled: Boolean) {
        store.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    }

    override suspend fun setFullscreen(enabled: Boolean) {
        store.edit { it[Keys.FULLSCREEN] = enabled }
    }

    override suspend fun setLastSourceId(sourceId: String) {
        store.edit { it[Keys.LAST_SOURCE_ID] = sourceId }
    }

    override suspend fun setCacheEnabled(enabled: Boolean) {
        store.edit { it[Keys.CACHE_ENABLED] = enabled }
    }

    override suspend fun setMaxCacheSizeMb(sizeMb: Int) {
        val clamped = sizeMb.coerceIn(ReaderSettings.MAX_CACHE_SIZE_MIN_MB, ReaderSettings.MAX_CACHE_SIZE_MAX_MB)
        store.edit { it[Keys.MAX_CACHE_SIZE_MB] = clamped }
    }

    override suspend fun setClearCacheOnClose(enabled: Boolean) {
        store.edit { it[Keys.CLEAR_CACHE_ON_CLOSE] = enabled }
    }

    override suspend fun setDataSaver(enabled: Boolean) {
        store.edit { it[Keys.DATA_SAVER] = enabled }
    }

    override suspend fun setReaderMode(mangaKey: MangaKey, mode: ReaderMode) {
        store.edit { it[modeKey(mangaKey)] = mode.name }
    }

    override suspend fun setImageScaleType(type: ImageScaleType) {
        store.edit { it[Keys.IMAGE_SCALE_TYPE] = type.ordinal }
    }

    override suspend fun setDnsEnabled(enabled: Boolean) {
        store.edit { it[Keys.DNS_ENABLED] = enabled }
    }

    override suspend fun setDnsProvider(provider: DnsProvider) {
        store.edit { it[Keys.DNS_PROVIDER] = provider.id }
    }

    override suspend fun setDnsCustomEndpoints(endpoints: List<String>) {
        store.edit { it[Keys.DNS_CUSTOM_ENDPOINTS] = endpoints.joinToString("\n") }
    }

    private fun modeKey(mangaKey: MangaKey) =
        stringPreferencesKey("mode_${mangaKey.sourceId.length}_${mangaKey.sourceId}_${mangaKey.mangaId}")

}
