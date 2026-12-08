package com.masfana.fanacumik.data

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.browser.localStorage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Reader settings persisted to `localStorage` as tagged JSON (DataStore has no web filesystem). */
internal class LocalStorageSettingsStore(
    private val storageKey: String = STORAGE_KEY,
) : SettingsStore {
    private val mutex = Mutex()
    private val state: MutableStateFlow<Preferences> by lazy {
        MutableStateFlow(readPreferences(storageKey))
    }

    override val data: Flow<Preferences> = flow { emitAll(state) }

    override suspend fun edit(block: (MutablePreferences) -> Unit) = mutex.withLock {
        val current = state.value
        val mutable = current.toMutablePreferences()
        block(mutable)
        val updated = mutable.toPreferences()
        if (updated == current) return@withLock
        state.value = updated
        runCatching { localStorage.setItem(storageKey, encodePreferences(updated)) }
        Unit
    }

    private companion object {
        const val STORAGE_KEY = "fana-cumik/settings-v1"
    }
}

private fun readPreferences(storageKey: String): Preferences {
    val raw = runCatching { localStorage.getItem(storageKey) }.getOrNull()
    if (raw.isNullOrBlank()) return emptyPreferences()
    val root = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return emptyPreferences()
    val mutable = mutablePreferencesOf()
    root.forEach { (name, element) ->
        val entry = element as? JsonObject ?: return@forEach
        val type = (entry["t"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
        val value = entry["v"] ?: return@forEach
        when (type) {
            "b" -> (value as? JsonPrimitive)?.contentOrNull?.let {
                mutable[booleanPreferencesKey(name)] = it.toBoolean()
            }
            "i" -> (value as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.let {
                mutable[intPreferencesKey(name)] = it
            }
            "l" -> (value as? JsonPrimitive)?.contentOrNull?.toLongOrNull()?.let {
                mutable[longPreferencesKey(name)] = it
            }
            "f" -> (value as? JsonPrimitive)?.contentOrNull?.toFloatOrNull()?.let {
                mutable[floatPreferencesKey(name)] = it
            }
            "d" -> (value as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.let {
                mutable[doublePreferencesKey(name)] = it
            }
            "s" -> (value as? JsonPrimitive)?.contentOrNull?.let {
                mutable[stringPreferencesKey(name)] = it
            }
            "ss" -> (value as? JsonArray)?.let { array ->
                mutable[stringSetPreferencesKey(name)] = array
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    .toSet()
            }
        }
    }
    return mutable.toPreferences()
}

private fun encodePreferences(preferences: Preferences): String = buildJsonObject {
    preferences.asMap().forEach { (key, value) ->
        put(key.name, encodePreferenceValue(value))
    }
}.toString()

private fun encodePreferenceValue(value: Any) = buildJsonObject {
    when (value) {
        is Boolean -> { put("t", "b"); put("v", value.toString()) }
        is Int -> { put("t", "i"); put("v", value.toString()) }
        is Long -> { put("t", "l"); put("v", value.toString()) }
        is Float -> { put("t", "f"); put("v", value.toString()) }
        is Double -> { put("t", "d"); put("v", value.toString()) }
        is String -> { put("t", "s"); put("v", value) }
        is Set<*> -> {
            put("t", "ss")
            putJsonArray("v") { value.forEach { add(it?.toString() ?: "") } }
        }
        else -> { put("t", "s"); put("v", value.toString()) }
    }
}