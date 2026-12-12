package com.masfana.fanacumik.vm

import com.masfana.fanacumik.domain.AppEnvironment
import com.masfana.fanacumik.domain.CatalogRepository
import com.masfana.fanacumik.domain.DownloadRepository
import com.masfana.fanacumik.domain.HistoryRepository
import com.masfana.fanacumik.domain.SettingsRepository
import com.masfana.fanacumik.platform.AppServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/** The one adapter that turns the app's service locator into the ports the features see. */
internal class AppServicesEnvironment(
    private val services: AppServices,
    override val scope: CoroutineScope,
) : AppEnvironment {
    override val history: HistoryRepository get() = services.history
    override val catalog: CatalogRepository get() = services.repository
    override val downloads: DownloadRepository get() = services.cacheManager
    override val settings: SettingsRepository get() = services.preferences
    override val isUnmeteredNetwork: StateFlow<Boolean> get() = services.isUnmeteredNetwork
    override fun resolveLocalFileUri(relPath: String): String? =
        services.localStorageBridge.resolveLocalFileUri(relPath)
}
