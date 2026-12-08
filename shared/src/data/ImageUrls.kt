package com.masfana.fanacumik.data


/**
 * Platform-installed image URL transform. The web build rewrites remote URLs onto its same-origin
 * image proxy (source CDNs send no CORS headers); native targets keep the URL unchanged.
 */
internal object ImageUrls {
    private var transform: (String) -> String = { it }

    fun install(resolver: (String) -> String) {
        transform = resolver
    }

    fun resolve(url: String): String = transform(url)
}
