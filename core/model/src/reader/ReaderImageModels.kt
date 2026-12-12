package com.masfana.fanacumik.reader

data class ReaderImageKey(
    val url: String,
    val targetWidth: Int,
    val targetHeight: Int,
) {
    // Keys sit in several maps; cache the hash the data class would recompute on every lookup.
    private val keyHash: Int = 31 * (31 * url.hashCode() + targetWidth) + targetHeight

    override fun hashCode(): Int = keyHash

    fun memoryCacheKey(): String = "img|w=$targetWidth|h=$targetHeight|$url"
}

data class ReaderPageSlot(
    val chapterId: String,
    val index: Int,
)

/** Decoded HD tiles currently held in RAM by the controller. Distinct from the encoded disk cache. */
data class ReaderLiveTileStats(
    val pages: Int,
    val tiles: Int,
    /** Estimate at 4 bytes per pixel (ARGB8888). */
    val estimatedBytes: Long,
) {
    companion object {
        val EMPTY = ReaderLiveTileStats(pages = 0, tiles = 0, estimatedBytes = 0L)
    }
}

data class ImageTargetSize(
    val width: Int,
    val height: Int,
)

data class WebtoonImageWindow(
    val firstAheadIndex: Int,
    val widthPx: Int,
    val aheadPx: Int,
    val behindPx: Int = 0,
)

data class ImageHeaderSize(val width: Int, val height: Int) {
    val aspectRatio: Float get() = width.toFloat() / height.toFloat()
}
