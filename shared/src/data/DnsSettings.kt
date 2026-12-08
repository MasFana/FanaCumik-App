package com.masfana.fanacumik.data

import kotlin.concurrent.Volatile

/**
 * DoH providers offered in Settings. Every endpoint answers Google/Cloudflare-style JSON DNS
 * (`?name=&type=A` with `accept: application/dns-json`); Quad9 only speaks the RFC 8484 wire
 * format and is therefore not offered.
 */
internal enum class DnsProvider(val id: String, val label: String, val endpoints: List<String>) {
    /** IP literals: still resolvable when the device resolver is hijacked or offline. */
    CLOUDFLARE(
        "cloudflare",
        "Cloudflare",
        listOf("https://1.1.1.1/dns-query", "https://1.0.0.1/dns-query"),
    ),
    GOOGLE("google", "Google", listOf("https://dns.google/resolve")),
    ADGUARD("adguard", "AdGuard", listOf("https://dns.adguard-dns.com/resolve")),
    CUSTOM("custom", "Custom", emptyList());

    companion object {
        fun fromId(id: String?): DnsProvider = entries.firstOrNull { it.id == id } ?: CLOUDFLARE
    }
}

internal const val MAX_DNS_ENDPOINTS = 4

internal data class DnsSettings(
    val enabled: Boolean = false,
    val provider: DnsProvider = DnsProvider.CLOUDFLARE,
    val customEndpoints: List<String> = emptyList(),
) {
    /** Endpoints in use; empty means nothing usable is configured and the device resolver is used. */
    val endpoints: List<String>
        get() = if (provider == DnsProvider.CUSTOM) customEndpoints else provider.endpoints
}

/** Keeps user input to https DoH endpoints: trimmed, deduplicated, at most [MAX_DNS_ENDPOINTS]. */
internal fun parseDnsEndpoints(raw: String?): List<String> =
    raw?.lineSequence()
        ?.map(String::trim)
        ?.filter { it.startsWith("https://") }
        ?.distinct()
        ?.take(MAX_DNS_ENDPOINTS)
        ?.toList()
        .orEmpty()

/**
 * The choice in force, read by the platform resolver on every new connection: toggling DNS or
 * switching provider needs no client rebuild. [revision] bumps on a real change so the resolver
 * drops its cached answers.
 */
internal object DnsConfig {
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
