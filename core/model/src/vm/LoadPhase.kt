package com.masfana.fanacumik.vm

// Local reads finish in a few ms; hold spinner briefly so pull gesture visibly completes.
public const val MIN_REFRESH_SPINNER_MS: Long = 350L
public const val HISTORY_PULL_COOLDOWN_MS: Long = 60_000L
public const val HISTORY_PASSIVE_SYNC_TTL_MS: Long = 3_600_000L
public const val RATE_LIMIT_COOLDOWN_MS: Long = 60_000L

/**
 * One list-load phase per screen, so a screen cannot report two loads at once. Starting a newer
 * load supersedes the older one, which is what the paging generations already enforce on results.
 */
public enum class LoadPhase {
    IDLE,
    INITIAL,
    REFRESHING,
    APPENDING,
    LOADING_MORE,
}
