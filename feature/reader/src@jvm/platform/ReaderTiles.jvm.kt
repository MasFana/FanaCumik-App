package com.masfana.fanacumik.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal actual fun decodedTileCacheBudgetBytes(): Long = 64L * 1024L * 1024L

actual suspend fun decodeHdWebtoonTiles(
    source: String,
    maxWidthPx: Int,
    currentRenderedWidthPx: Int,
    maxSingleHeightPx: Int,
    httpClient: HttpClient?,
): List<ImageBitmap> = withContext(Dispatchers.IO) {
    runCatching {
        val bytes = if (source.startsWith("http://") || source.startsWith("https://")) {
            val resp = httpClient?.get(source) ?: return@runCatching emptyList()
            if (resp.status.value !in 200..299) return@runCatching emptyList()
            resp.bodyAsBytes()
        } else {
            val file = File(source)
            if (!file.isFile) return@runCatching emptyList()
            file.readBytes()
        }
        if (bytes.isEmpty()) return@runCatching emptyList()
        // Skia's Codec decodes into a caller-sized bitmap and scales when the size differs, so a strip
        // wider than the reader's cap never has to materialise at source resolution.
        val data = org.jetbrains.skia.Data.makeFromBytes(bytes)
        val codec = org.jetbrains.skia.Codec.makeFromData(data)
        try {
            val origW = codec.width
            val origH = codec.height
            if (origW <= 0 || origH <= 0) return@runCatching emptyList()
            if (origH <= maxSingleHeightPx && currentRenderedWidthPx >= origW) {
                return@runCatching emptyList()
            }
            // 192 MB of RGBA source at 4 bytes/px; a bigger strip is rejected so the caller keeps its
            // scaled base image instead of blowing the RAM budget. Pixel-count form keeps this in Long.
            if (origW.toLong() * origH > 48L * 1024L * 1024L) return@runCatching emptyList()
            val effectiveTileHeight = maxOf(2048, ((origH + 24L - 1) / 24L).toInt())
            if (effectiveTileHeight > 8192) return@runCatching emptyList()
            val tileCount = ((origH.toLong() + effectiveTileHeight - 1) / effectiveTileHeight).coerceAtMost(24).toInt()
            val capW = minOf(origW, maxWidthPx * 2).coerceAtLeast(1)
            val scaledOrigH = (origH.toLong() * capW / origW).toInt().coerceAtLeast(1)
            // Not every codec supports arbitrary scaling; keep the original full-resolution decode
            // as the fallback (and for the common case where the cap does not bite).
            val capped = if (capW < origW) runCatching { decodeScaled(codec, capW, scaledOrigH) }.getOrElse { if (it is CancellationException) throw it else null } else null
            val drawSrc = capped ?: org.jetbrains.skia.Image.makeFromEncoded(bytes)
            val drawSrcW = drawSrc.width.toFloat()
            val drawSrcH = drawSrc.height.toFloat()
            try {
                val tiles = ArrayList<ImageBitmap>(tileCount)
                var y = 0
                var totalTileBytes = 0L
                while (y < origH && tiles.size < 24) {
                    currentCoroutineContext().ensureActive()
                    val tileH = minOf(effectiveTileHeight, origH - y)
                    val srcTop = y.toFloat() * drawSrcH / origH.toFloat()
                    val srcBottom = (y + tileH).toFloat() * drawSrcH / origH.toFloat()
                    val dstTop = (y.toLong() * scaledOrigH / origH).toInt()
                    val dstBottom = ((y + tileH).toLong() * scaledOrigH / origH).toInt()
                    val dstTileH = (dstBottom - dstTop).coerceAtLeast(1)
                    val tileBytes = capW.toLong() * dstTileH.toLong() * 4L
                    if (tileBytes > 32L * 1024L * 1024L) return@runCatching emptyList()
                    totalTileBytes += tileBytes
                    if (totalTileBytes > 4L * decodedTileCacheBudgetBytes()) return@runCatching emptyList()
                    val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(capW, dstTileH)
                    try {
                        surface.canvas.drawImageRect(
                            drawSrc,
                            org.jetbrains.skia.Rect.makeLTRB(0f, srcTop, drawSrcW, srcBottom),
                            org.jetbrains.skia.Rect.makeWH(capW.toFloat(), dstTileH.toFloat()),
                            null,
                            true,
                        )
                        surface.makeImageSnapshot().use { snap ->
                            tiles.add(snap.toComposeImageBitmap())
                        }
                    } finally {
                        surface.close()
                    }
                    y += tileH
                }
                tiles
            } finally {
                drawSrc.close()
            }
        } finally {
            codec.close()
            data.close()
        }
    }.fold(
        onSuccess = { it },
        // Cancellation is not a decode failure: let it unwind so a page that left the reader stops here.
        onFailure = { if (it is CancellationException) throw it else emptyList() },
    )
}

private fun decodeScaled(
    codec: org.jetbrains.skia.Codec,
    width: Int,
    height: Int,
): org.jetbrains.skia.Image {
    val bitmap = org.jetbrains.skia.Bitmap()
    bitmap.allocPixels(codec.imageInfo.withWidthHeight(width, height))
    return try {
        codec.readPixels(bitmap)
        bitmapToImage(bitmap)
    } catch (t: Throwable) {
        bitmap.close()
        throw t
    }
}

private fun bitmapToImage(bitmap: org.jetbrains.skia.Bitmap): org.jetbrains.skia.Image =
    org.jetbrains.skia.Image.makeFromBitmap(bitmap.setImmutable()).also { bitmap.close() }
