package com.masfana.fanacumik.data

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.flow.Flow

/**
 * Reader settings storage contract. Android & JVM use DataStore on disk, the web build uses
 * `localStorage` (see `src@wasmJs/AppPlatform.wasm.kt`).
 */
internal interface SettingsStore {
    val data: Flow<Preferences>

    suspend fun edit(block: (MutablePreferences) -> Unit)
}