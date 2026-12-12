package com.masfana.fanacumik.reader

import androidx.compose.runtime.Immutable
import com.masfana.fanacumik.data.DnsProvider

enum class ReaderMode(val label: String, val shortLabel: String) {
    WEBTOON("Webtoon (Scroll)", "Scroll"),
    PAGED_RTL("Paged (Right to Left)", "RTL"),
    PAGED_LTR("Paged (Left to Right)", "LTR"),
}

enum class ImageScaleType(val label: String) {
    FIT_SCREEN("Fit screen"),
    STRETCH("Stretch"),
    FIT_WIDTH("Fit width"),
    FIT_HEIGHT("Fit height"),
    ORIGINAL_SIZE("Original size"),
}

@Immutable
data class ReaderSettings(
    val autoNext: Boolean = false,
    val prefetch: Boolean = true,
    val autoScrollSeconds: Int = 12,
    val autoHideControls: Boolean = true,
    val reduceMotion: Boolean = false,
    val keepScreenOn: Boolean = true,
    val fullscreen: Boolean = false,
    val lastSourceId: String? = null,
    val cacheEnabled: Boolean = true,
    val maxCacheSizeMb: Int = 512,
    val clearCacheOnClose: Boolean = false,
    /** Bounds image loading to the visible pages plus one screen either way, instead of the full look-ahead. */
    val dataSaver: Boolean = true,
    val imageScaleType: ImageScaleType = ImageScaleType.FIT_SCREEN,
    val dnsEnabled: Boolean = true,
    val dnsProvider: DnsProvider = DnsProvider.CLOUDFLARE,
    val dnsCustomEndpoints: List<String> = emptyList(),
) {
    companion object {
        val AUTO_SCROLL_CHOICES = listOf(5, 8, 12, 20, 30)
        const val AUTO_SCROLL_MIN_SECONDS = 1
        const val AUTO_SCROLL_MAX_SECONDS = 300
        val MAX_CACHE_SIZE_CHOICES = listOf(128, 256, 512, 1024)
        const val MAX_CACHE_SIZE_MIN_MB = 32
        const val MAX_CACHE_SIZE_MAX_MB = 8192
    }
}
