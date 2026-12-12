package com.masfana.fanacumik.vm

import com.masfana.fanacumik.platform.currentTimeMillis
import kotlinx.coroutines.delay

/** Keeps a refresh spinner up for at least [MIN_REFRESH_SPINNER_MS] so a fast refresh does not flash. */
public suspend fun awaitMinSpinnerFloor(startedAtMs: Long) {
    val remaining = MIN_REFRESH_SPINNER_MS - (currentTimeMillis() - startedAtMs)
    if (remaining > 0L) delay(remaining)
}
