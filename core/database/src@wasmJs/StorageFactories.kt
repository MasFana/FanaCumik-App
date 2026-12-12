package com.masfana.fanacumik.data

import kotlinx.coroutines.CoroutineScope

actual fun createReadingHistoryStore(dbPath: String): HistoryStore = ReadingHistory()

actual fun createSettingsStore(dataDirPath: String, scope: CoroutineScope): SettingsStore =
    LocalStorageSettingsStore()
