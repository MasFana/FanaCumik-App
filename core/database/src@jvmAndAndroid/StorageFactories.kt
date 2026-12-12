package com.masfana.fanacumik.data

import kotlinx.coroutines.CoroutineScope

actual fun createReadingHistoryStore(dbPath: String): HistoryStore = ReadingHistory(dbPath)

actual fun createSettingsStore(dataDirPath: String, scope: CoroutineScope): SettingsStore =
    createFileSettingsStore("$dataDirPath/reader.preferences_pb", scope)
