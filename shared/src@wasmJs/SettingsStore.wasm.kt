package com.masfana.fanacumik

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
import kotlinx.coroutines.flow.Flow
import kotlinx.browser.localStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Reader settings persisted to `localStorage` as tagged JSON (DataStore has no web filesystem). */
internal class LocalStorageSettingsStore(
    private val storageKey: String = STORAGE_KEY,
) : SettingsStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow(readPreferences(storageKey, json))

    override val data: Flow<Preferences> = state

    override suspend fun edit(block: (MutablePreferences) -> Unit) {
        val mutable = state.value.toMutablePreferences()
        block(mutable)
        state.value = mutable
        runCatching { localStorage.setItem(storageKey, encodePreferences(json, mutable)) }
    }

    private companion object {
        const val STORAGE_KEY = "fana-cumik/settings-v1"
    }
}

private fun readPreferences(storageKey: String, json: Json): Preferences {
    val raw = runCatching { localStorage.getItem(storageKey) }.getOrNull()
    if (raw.isNullOrBlank()) return emptyPreferences()
    val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyPreferences()
    val mutable = mutablePreferencesOf()
    root.forEach { (name, element) ->
        val entry = runCatching { element.jsonObject }.getOrNull() ?: return@forEach
        val type = entry["t"]?.jsonPrimitive?.content ?: return@forEach
        val value = entry["v"] ?: return@forEach
        runCatching {
            when (type) {
                "b" -> mutable[booleanPreferencesKey(name)] = value.jsonPrimitive.content.toBoolean()
                "i" -> mutable[intPreferencesKey(name)] = value.jsonPrimitive.content.toInt()
                "l" -> mutable[longPreferencesKey(name)] = value.jsonPrimitive.content.toLong()
                "f" -> mutable[floatPreferencesKey(name)] = value.jsonPrimitive.content.toFloat()
                "d" -> mutable[doublePreferencesKey(name)] = value.jsonPrimitive.content.toDouble()
                "s" -> mutable[stringPreferencesKey(name)] = value.jsonPrimitive.content
                "ss" -> mutable[stringSetPreferencesKey(name)] =
                    value.jsonArray.map { it.jsonPrimitive.content }.toSet()
            }
        }
    }
    return mutable
}

private fun encodePreferences(json: Json, preferences: Preferences): String = buildJsonObject {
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