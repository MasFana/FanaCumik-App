package com.masfana.fanacumik.data

import kotlinx.coroutines.CoroutineScope

/**
 * Platform storage factories. The implementations (`ReadingHistory`, the DataStore/localStorage
 * settings stores) stay internal to `core/database`, so consumers build them through here.
 */
public expect fun createReadingHistoryStore(dbPath: String): HistoryStore

public expect fun createSettingsStore(dataDirPath: String, scope: CoroutineScope): SettingsStore
