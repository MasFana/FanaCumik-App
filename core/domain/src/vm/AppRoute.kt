package com.masfana.fanacumik.vm

import com.masfana.fanacumik.data.MangaKey

/** The shell's back stack. Features publish routes through their injected navigation callbacks. */
public sealed interface AppRoute {
    public data object Sources : AppRoute
    public data class Browse(val sourceId: String) : AppRoute
    public data object History : AppRoute
    public data class Details(val mangaKey: MangaKey) : AppRoute
    public data class Reader(val mangaKey: MangaKey) : AppRoute
    public data object CacheManager : AppRoute
}
