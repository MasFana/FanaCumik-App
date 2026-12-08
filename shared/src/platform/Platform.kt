package com.masfana.fanacumik.platform

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform

internal expect fun currentTimeMillis(): Long

/** Dispatchers.IO is JVM/Android-only; web uses Default (single-threaded event loop). */
internal expect val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher
