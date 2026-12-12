package com.masfana.fanacumik.data

/** Keeps user input to https DoH endpoints: trimmed, deduplicated, at most [MAX_DNS_ENDPOINTS]. */
fun parseDnsEndpoints(raw: String?): List<String> =
    raw?.lineSequence()
        ?.map(String::trim)
        ?.filter { it.startsWith("https://") }
        ?.distinct()
        ?.take(MAX_DNS_ENDPOINTS)
        ?.toList()
        .orEmpty()
