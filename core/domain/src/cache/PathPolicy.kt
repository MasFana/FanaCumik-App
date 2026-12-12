package com.masfana.fanacumik.cache

fun safePathSegment(raw: String): String {
    val cleaned = buildString(raw.length.coerceAtMost(48)) {
        var lastWasUnderscore = false
        for (ch in raw) {
            val ok = ch in 'A'..'Z' ||
                ch in 'a'..'z' ||
                ch in '0'..'9' ||
                ch == '.' ||
                ch == '_' ||
                ch == '-'
            val mapped = if (ok) ch else '_'
            if (mapped == '_') {
                if (!lastWasUnderscore && isNotEmpty()) {
                    append('_')
                    lastWasUnderscore = true
                }
            } else {
                append(mapped)
                lastWasUnderscore = false
            }
            if (length >= 48) break
        }
    }.trim('.', '_')
    val prefix = if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") "item" else cleaned
    return "${prefix}_${fnv1a32Hex(raw)}"
}

private fun fnv1a32Hex(input: String): String {
    var hash = 0x811c9dc5.toInt()
    for (byte in input.encodeToByteArray()) {
        hash = hash xor (byte.toInt() and 0xff)
        hash *= 0x01000193
    }
    return hash.toUInt().toString(16).padStart(8, '0')
}
