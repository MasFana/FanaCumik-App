package com.masfana.fanacumik.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
        // Remote strips stream to a temp file instead of being buffered whole: a long strip's
        // encoded response is held in RAM in full before a single tile exists.
        var tempFile: File? = null
        val decodePath: String
        if (source.startsWith("http://") || source.startsWith("https://")) {
            val client = httpClient ?: return@runCatching emptyList()
            // Android points java.io.tmpdir at the app's cache dir, so this needs no Context.
            val cacheDir = System.getProperty("java.io.tmpdir")
            if (cacheDir == null) return@runCatching emptyList()
            tempFile = downloadToTempFile(client, source, cacheDir) ?: return@runCatching emptyList()
            decodePath = tempFile.absolutePath
        } else {
            decodePath = source
        }
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(decodePath, bounds)
            val origW = bounds.outWidth
            val origH = bounds.outHeight
            if (origW <= 0 || origH <= 0) return@runCatching emptyList()

            if (origH <= maxSingleHeightPx && currentRenderedWidthPx >= origW) {
                return@runCatching emptyList()
            }

            // 192 MB of RGBA source at 4 bytes/px; a bigger strip is rejected so the caller keeps its
            // scaled base image instead of blowing the RAM budget. Pixel-count form keeps this in Long.
            if (origW.toLong() * origH > 48L * 1024L * 1024L) return@runCatching emptyList()

            // Decode at the largest power-of-two sample that still covers the cap, then scale the
            // region down: tiles never allocate at the source width.
            val capW = minOf(origW, maxWidthPx * 2).coerceAtLeast(1)
            var sample = 1
            while (sample * 2 <= origW / capW) sample *= 2

            @Suppress("DEPRECATION")
            val decoder = BitmapRegionDecoder.newInstance(decodePath, false)
            try {
                val effectiveTileHeight = maxOf(2048, ((origH + 24L - 1) / 24L).toInt())
                if (effectiveTileHeight > 8192) return@runCatching emptyList()
                val tileCount = ((origH.toLong() + effectiveTileHeight - 1) / effectiveTileHeight).coerceAtMost(24).toInt()
                val tiles = ArrayList<ImageBitmap>(tileCount)
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                var top = 0
                var totalTileBytes = 0L
                while (top < origH && tiles.size < 24) {
                    currentCoroutineContext().ensureActive()
                    val bottom = minOf(origH.toLong(), top.toLong() + effectiveTileHeight).toInt()
                    val dstTileH = (((bottom - top).toLong() * capW) / origW).toInt().coerceAtLeast(1)
                    val tileBytes = capW.toLong() * dstTileH.toLong() * 4L
                    if (tileBytes > 32L * 1024L * 1024L) return@runCatching emptyList()
                    totalTileBytes += tileBytes
                    if (totalTileBytes > 4L * decodedTileCacheBudgetBytes()) return@runCatching emptyList()
                    val decoded = decoder.decodeRegion(Rect(0, top, origW, bottom), opts)
                        ?: return@runCatching emptyList()
                    val scaled = if (decoded.width == capW) {
                        decoded
                    } else {
                        val scaledH = (decoded.height.toLong() * capW / decoded.width).toInt().coerceAtLeast(1)
                        Bitmap.createScaledBitmap(decoded, capW, scaledH, true).also {
                            if (it !== decoded) decoded.recycle()
                        }
                    }
                    tiles.add(scaled.asImageBitmap())
                    top = bottom
                }
                tiles
            } finally {
                decoder.recycle()
            }
        } finally {
            tempFile?.delete()
        }
    }.fold(
        onSuccess = { it },
        // Cancellation is not a decode failure: let it unwind so a page that left the reader stops here.
        onFailure = { if (it is CancellationException) throw it else emptyList() },
    )
}

private suspend fun downloadToTempFile(client: HttpClient, source: String, cacheDirPath: String): File? {
    val dir = File(cacheDirPath)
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
        if (!ok || temp.length() == 0L) {
            temp.delete()
            null
        } else {
            temp
        }
    } catch (e: CancellationException) {
        temp.delete()
        throw e
    } catch (t: Throwable) {
        temp.delete()
        null
    }
}
