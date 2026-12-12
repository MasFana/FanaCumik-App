package com.masfana.fanacumik.domain

import com.masfana.fanacumik.data.DnsProvider
import com.masfana.fanacumik.data.MangaKey
import com.masfana.fanacumik.reader.ImageScaleType
import com.masfana.fanacumik.reader.ReaderMode
import com.masfana.fanacumik.reader.ReaderSettings
import kotlinx.coroutines.flow.Flow

/** Reader settings; implemented by `core/database`'s `ReaderPreferences`. */
interface SettingsRepository {
    val settings: Flow<ReaderSettings>

    fun readerModeFor(mangaKey: MangaKey): Flow<ReaderMode>

    suspend fun setAutoNext(enabled: Boolean)

    suspend fun setPrefetch(enabled: Boolean)

    suspend fun setAutoScrollSeconds(seconds: Int)

    suspend fun setAutoHideControls(enabled: Boolean)

    suspend fun setReduceMotion(enabled: Boolean)

    suspend fun setKeepScreenOn(enabled: Boolean)

    suspend fun setFullscreen(enabled: Boolean)

    suspend fun setLastSourceId(sourceId: String)

    suspend fun setCacheEnabled(enabled: Boolean)

    suspend fun setMaxCacheSizeMb(sizeMb: Int)

    suspend fun setClearCacheOnClose(enabled: Boolean)

    suspend fun setDataSaver(enabled: Boolean)

    suspend fun setReaderMode(mangaKey: MangaKey, mode: ReaderMode)

    suspend fun setImageScaleType(type: ImageScaleType)

    suspend fun setDnsEnabled(enabled: Boolean)

    suspend fun setDnsProvider(provider: DnsProvider)

    suspend fun setDnsCustomEndpoints(endpoints: List<String>)
}
