package com.masfana.fanacumik.reader

import kotlin.math.abs

fun computeBucketedImageSize(
    viewportWidthPx: Int,
    viewportHeightPx: Int,
    mode: ReaderMode,
): ImageTargetSize {
    val safeW = viewportWidthPx.coerceAtLeast(128)
    val safeH = viewportHeightPx.coerceAtLeast(128)
    val bucketW = (((safeW + 127) / 128) * 128).coerceIn(128, 2048)
    val maxAreaHeight = (4_194_304 / bucketW).coerceIn(128, 4096)
    val targetH = when (mode) {
        ReaderMode.WEBTOON -> maxAreaHeight
        ReaderMode.PAGED_RTL, ReaderMode.PAGED_LTR -> {
            val bucketH = (((safeH + 127) / 128) * 128).coerceAtLeast(128)
            minOf(maxAreaHeight, bucketH)
        }
    }
    return ImageTargetSize(width = bucketW, height = targetH)
}

const val WEBTOON_LOOK_AHEAD_SCREENS = 2
const val PAGED_AHEAD_PAGES = 2
const val WEBTOON_PLACEHOLDER_RATIO = 2f / 3f
/** Data saver keeps the window one screen below the viewport; otherwise the full look-ahead applies. */
fun lookAheadScreens(dataSaver: Boolean): Int = if (dataSaver) 1 else WEBTOON_LOOK_AHEAD_SCREENS
/**
 * Whether the next chapter is worth resolving from the first page on: Full needs its page list for
 * the disk crawl, auto-next needs its first screen decoded, and 1 screen fetches nothing extra.
 */
fun shouldPrefetchNextChapter(
    prefetch: Boolean,
    dataSaver: Boolean,
    autoNext: Boolean,
    hasNext: Boolean,
): Boolean = prefetch && hasNext && (!dataSaver || autoNext)

/** Exclusive end of the pages loaded ahead of [maxVisible] in paged mode. */
fun pagedAheadEnd(maxVisible: Int, pageCount: Int, dataSaver: Boolean): Int =
    (maxVisible + (if (dataSaver) 1 else PAGED_AHEAD_PAGES) + 1).coerceAtMost(pageCount)

// Limit placeholder height for extremely tall originals without rounding up short slices.
private const val MIN_PAGE_ASPECT_RATIO = 0.05f

fun pageAspectRatio(widthPx: Int, heightPx: Int): Float =
    (widthPx.toFloat() / heightPx.toFloat()).coerceAtLeast(MIN_PAGE_ASPECT_RATIO)

// shortcut: EXIF rotation and unsupported formats use the decoded size; add header support when needed before decode.
fun imageHeaderSize(bytes: ByteArray): ImageHeaderSize? =
    pngHeaderSize(bytes)
        ?: jpegHeaderSize(bytes)
        ?: webpHeaderSize(bytes)
        ?: gifHeaderSize(bytes)
        ?: bmpHeaderSize(bytes)

private fun pngHeaderSize(bytes: ByteArray): ImageHeaderSize? {
    if (bytes.size < 24 || readIntBe(bytes, 0) != 0x89504E47.toInt() || readIntBe(bytes, 4) != 0x0D0A1A0A) return null
    if (readIntBe(bytes, 8) != 13 || !asciiAt(bytes, 12, "IHDR")) return null
    return sizeOrNull(readIntBe(bytes, 16), readIntBe(bytes, 20))
}

private fun jpegHeaderSize(bytes: ByteArray): ImageHeaderSize? {
    if (bytes.size >= 4 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) {
        var i = 2
        while (i + 1 < bytes.size) {
            if (bytes[i] != 0xFF.toByte()) {
                i += 1
                continue
            }
            val marker = bytes[i + 1].toInt() and 0xFF
            // A fill byte is the prefix of the real marker that follows it.
            if (marker == 0xFF) {
                i += 1
                continue
            }
            // Standalone markers carry no payload, so there is no length to skip.
            if (marker == 0x00 || marker == 0x01 || marker in 0xD0..0xD8) {
                i += 2
                continue
            }
            if (marker == 0xD9 || marker == 0xDA) return null
            if (i + 3 >= bytes.size) return null
            // JPEG fields are 16 bit, unlike the 32 bit PNG fields.
            val length = readShortBe(bytes, i + 2)
            if (length < 2) return null
            // Any SOFn frame header, except DHT (C4), JPG (C8) and DAC (CC).
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                if (length < 8 || i + 9 >= bytes.size) return null
                return sizeOrNull(readShortBe(bytes, i + 7), readShortBe(bytes, i + 5))
            }
            i += 2 + length
        }
    }
    return null
}

private fun webpHeaderSize(bytes: ByteArray): ImageHeaderSize? {
    if (bytes.size < 20 || !asciiAt(bytes, 0, "RIFF") || !asciiAt(bytes, 8, "WEBP")) return null
    val riffEnd = (readIntLe(bytes, 4).toLong() and 0xFFFFFFFFL) + 8
    val available = minOf(bytes.size.toLong(), riffEnd).toInt()
    var offset = 12
    while (offset <= available - 8) {
        val payload = offset + 8
        val size = readIntLe(bytes, offset + 4).toLong() and 0xFFFFFFFFL
        val next = payload + size + (size and 1L)
        if (next > riffEnd) return null
        val prefixLength = minOf(size, (available - payload).toLong())
        when {
            asciiAt(bytes, offset, "VP8X") -> {
                if (prefixLength < 10) return null
                return sizeOrNull(readInt24Le(bytes, payload + 4) + 1, readInt24Le(bytes, payload + 7) + 1)
            }
            asciiAt(bytes, offset, "VP8 ") -> {
                if (prefixLength < 10 || bytes[payload].toInt() and 1 != 0) return null
                if (bytes[payload + 3] != 0x9D.toByte() || bytes[payload + 4] != 0x01.toByte() ||
                    bytes[payload + 5] != 0x2A.toByte()
                ) return null
                return sizeOrNull(readShortLe(bytes, payload + 6) and 0x3FFF, readShortLe(bytes, payload + 8) and 0x3FFF)
            }
            asciiAt(bytes, offset, "VP8L") -> {
                if (prefixLength < 5 || bytes[payload] != 0x2F.toByte()) return null
                val bits = readIntLe(bytes, payload + 1)
                if (bits ushr 29 != 0) return null
                return sizeOrNull((bits and 0x3FFF) + 1, ((bits ushr 14) and 0x3FFF) + 1)
            }
        }
        if (next > available) return null
        offset = next.toInt()
    }
    return null
}

private fun gifHeaderSize(bytes: ByteArray): ImageHeaderSize? {
    if (bytes.size < 10) return null
    if (!asciiAt(bytes, 0, "GIF87a") && !asciiAt(bytes, 0, "GIF89a")) return null
    return sizeOrNull(readShortLe(bytes, 6), readShortLe(bytes, 8))
}

private fun bmpHeaderSize(bytes: ByteArray): ImageHeaderSize? {
    if (bytes.size < 22 || !asciiAt(bytes, 0, "BM")) return null
    val dibSize = readIntLe(bytes, 14)
    return when {
        dibSize == 12 -> sizeOrNull(readShortLe(bytes, 18), readShortLe(bytes, 20))
        // A top-down bitmap stores a negative height, but its width must still be positive.
        dibSize >= 40 && bytes.size >= 26 -> sizeOrNull(readIntLe(bytes, 18), abs(readIntLe(bytes, 22)))
        else -> null
    }
}

private fun asciiAt(bytes: ByteArray, offset: Int, text: String): Boolean {
    if (offset > bytes.size - text.length) return false
    for (i in text.indices) {
        if (bytes[offset + i] != text[i].code.toByte()) return false
    }
    return true
}

private fun readShortLe(bytes: ByteArray, offset: Int): Int =
    (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

private fun readIntLe(bytes: ByteArray, offset: Int): Int =
    (bytes[offset].toInt() and 0xFF) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 3].toInt() and 0xFF) shl 24)

private fun readInt24Le(bytes: ByteArray, offset: Int): Int =
    (bytes[offset].toInt() and 0xFF) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 16)

private fun readShortBe(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

private fun readIntBe(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0xFF) shl 24) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
        (bytes[offset + 3].toInt() and 0xFF)

private fun sizeOrNull(width: Int, height: Int): ImageHeaderSize? =
    if (width > 0 && height > 0) ImageHeaderSize(width, height) else null
