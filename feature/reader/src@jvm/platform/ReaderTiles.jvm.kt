package com.masfana.fanacumik.platform

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.utils.io.readAvailable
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
            val client = httpClient ?: return@runCatching emptyList()
            val temp = downloadToTempFile(client, source) ?: return@runCatching emptyList()
            try {
                temp.readBytes()
            } finally {
                temp.delete()
            }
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
        val origW: Int
        val origH: Int
        val effectiveTileHeight: Int
        val tileCount: Int
        val capW: Int
        val scaledOrigH: Int
        // The codec and its encoded copy are released before the first tile is cut, so only the single
        // image the tiles crop from stays resident alongside the encoded strip.
        val drawSrc = try {
            origW = codec.width
            origH = codec.height
            if (origW <= 0 || origH <= 0) return@runCatching emptyList()
            if (origH <= maxSingleHeightPx && currentRenderedWidthPx >= origW) {
                return@runCatching emptyList()
            }
            // 192 MB of RGBA source at 4 bytes/px; a bigger strip is rejected so the caller keeps its
            // scaled base image instead of blowing the RAM budget. Pixel-count form keeps this in Long.
            if (origW.toLong() * origH > 48L * 1024L * 1024L) return@runCatching emptyList()
            effectiveTileHeight = maxOf(2048, ((origH + 24L - 1) / 24L).toInt())
            if (effectiveTileHeight > 8192) return@runCatching emptyList()
            tileCount = ((origH.toLong() + effectiveTileHeight - 1) / effectiveTileHeight).coerceAtMost(24).toInt()
            capW = minOf(origW, maxWidthPx * 2).coerceAtLeast(1)
            scaledOrigH = (origH.toLong() * capW / origW).toInt().coerceAtLeast(1)
            // Not every codec supports arbitrary scaling; keep the original full-resolution decode
            // as the fallback (and for the common case where the cap does not bite).
            val capped = if (capW < origW) runCatching { decodeScaled(codec, capW, scaledOrigH) }.getOrElse { if (it is CancellationException) throw it else null } else null
            capped ?: org.jetbrains.skia.Image.makeFromEncoded(bytes)
        } finally {
            codec.close()
            data.close()
        }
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

// Remote strips stream to a temp file instead of being buffered whole: bodyAsBytes would hold the
// encoded response in a growing buffer on top of the decoded tiles that come next.
private suspend fun downloadToTempFile(client: HttpClient, source: String): File? {
    val dir = File(System.getProperty("java.io.tmpdir") ?: return null)
    if (!dir.isDirectory) return null
    val temp = File.createTempFile("hd_tile_", ".tmp", dir)
    return try {
        val ok = client.prepareGet(source).execute { response ->
            if (response.status.value !in 200..299) return@execute false
            val body = response.bodyAsChannel()
            val buf = ByteArray(64 * 1024)
            temp.outputStream().use { out ->
                while (!body.isClosedForRead) {
                    val read = body.readAvailable(buf, 0, buf.size)
                    if (read <= 0) break
                    out.write(buf, 0, read)
                }
            }
            true
        }
        if (ok && temp.length() > 0L) temp else { temp.delete(); null }
    } catch (e: CancellationException) {
        temp.delete()
        throw e
    } catch (t: Throwable) {
        temp.delete()
        null
    }
}
