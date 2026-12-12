package com.masfana.fanacumik.platform

interface Platform {
    val name: String
}

expect fun getPlatform(): Platform

public expect fun currentTimeMillis(): Long

/** Dispatchers.IO is JVM/Android-only; web uses Default (single-threaded event loop). */
public expect val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher
