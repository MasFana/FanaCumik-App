package com.masfana.fanacumik.data

import kotlin.concurrent.Volatile

/**
 * The choice in force, read by the platform resolver on every new connection: toggling DNS or
 * switching provider needs no client rebuild. [revision] bumps on a real change so the resolver
 * drops its cached answers.
 */
object DnsConfig {
    @Volatile
    var settings: DnsSettings = DnsSettings()
        private set

    @Volatile
    var revision: Long = 0L
        private set

    fun update(next: DnsSettings) {
        if (next == settings) return
        settings = next
        revision++
    }
}
