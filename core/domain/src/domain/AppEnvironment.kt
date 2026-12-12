package com.masfana.fanacumik.domain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/**
 * What a screen's state owner may reach: the four repositories, the connected-network flag, and the
 * shell's [scope], so a feature's work lives and dies with the shell it belongs to.
 */
interface AppEnvironment {
    val history: HistoryRepository
    val catalog: CatalogRepository
    val downloads: DownloadRepository
    val settings: SettingsRepository
    val isUnmeteredNetwork: StateFlow<Boolean>
    val scope: CoroutineScope
    fun resolveLocalFileUri(relPath: String): String?
}
