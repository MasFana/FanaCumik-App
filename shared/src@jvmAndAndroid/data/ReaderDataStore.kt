package com.masfana.fanacumik.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import okio.Path.Companion.toPath

internal fun createFileSettingsStore(filePath: String, scope: CoroutineScope): SettingsStore =
    DataStoreSettingsStore(
        PreferenceDataStoreFactory.createWithPath(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = CoroutineScope(scope.coroutineContext + Dispatchers.IO),
            produceFile = { filePath.toPath() },
        ),
    )

private class DataStoreSettingsStore(
    private val store: DataStore<Preferences>,
) : SettingsStore {
    override val data: Flow<Preferences> get() = store.data

    override suspend fun edit(block: (MutablePreferences) -> Unit) {
        store.updateData { prefs -> prefs.toMutablePreferences().apply(block) }
    }
}