package com.masfana.fanacumik

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.yield
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface

private const val TILE_HEIGHT_PX = 2048
private const val MAX_TILES = 24
private const val MAX_TILE_HEIGHT_PX = 8192

private val decodeSemaphore = Semaphore(1)

// Lazy because the wasm actual only needs it when a strip must be re-fetched.
private val bytesClient: HttpClient by lazy {
    HttpClient(Js) {
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000L
            socketTimeoutMillis = 30_000L
            requestTimeoutMillis = 30_000L
        }
    }
}
// Web keeps no Coil disk cache, so Coil hands back a viewport-sized strip and the page renders
// blurry. Re-fetch the encoded image (same-origin /img proxy, already HTTP-cached) and slice it
// the way the desktop and Android targets do from their disk copy.
internal actual suspend fun decodeHdWebtoonTiles(
    source: String,
    maxWidthPx: Int,
    currentRenderedWidthPx: Int,
    maxSingleHeightPx: Int,
    httpClient: HttpClient?,
): List<ImageBitmap> {
    return decodeSemaphore.withPermit {
        val client = httpClient ?: bytesClient
        val bytes = runCatching { client.get(source).bodyAsBytes() }.getOrNull() ?: return@withPermit emptyList()
        if (bytes.isEmpty()) return@withPermit emptyList()
        runCatching { sliceTiles(bytes, maxWidthPx, currentRenderedWidthPx, maxSingleHeightPx) }
            .getOrDefault(emptyList())
    }
}

private suspend fun sliceTiles(
    bytes: ByteArray,
    maxWidthPx: Int,
    currentRenderedWidthPx: Int,
    maxSingleHeightPx: Int,
): List<ImageBitmap> {
    yield()
    val skiaImg = org.jetbrains.skia.Image.makeFromEncoded(bytes)
    try {
        yield()
        val origW = skiaImg.width
        val origH = skiaImg.height
        if (origW <= 0 || origH <= 0) return emptyList()
        if (origH <= maxSingleHeightPx && currentRenderedWidthPx >= origW) return emptyList()
        val effectiveTileHeight = maxOf(TILE_HEIGHT_PX, (origH + MAX_TILES - 1) / MAX_TILES)
        if (effectiveTileHeight > MAX_TILE_HEIGHT_PX) return emptyList()
        val tileCount = ((origH + effectiveTileHeight - 1) / effectiveTileHeight).coerceAtMost(MAX_TILES)
        val tiles = ArrayList<ImageBitmap>(tileCount)
        var y = 0
        while (y < origH && tiles.size < MAX_TILES) {
            val tileH = minOf(effectiveTileHeight, origH - y)
            val surface = Surface.makeRasterN32Premul(origW, tileH)
            try {
                surface.canvas.drawImageRect(
                    skiaImg,
                    Rect.makeLTRB(0f, y.toFloat(), origW.toFloat(), (y + tileH).toFloat()),
                    Rect.makeWH(origW.toFloat(), tileH.toFloat()),
                    SamplingMode.DEFAULT,
                    null,
                    true,
                )
                val snap = surface.makeImageSnapshot()
                try {
                    tiles.add(snap.toComposeImageBitmap())
                } finally {
                    snap.close()
                }
            } finally {
                surface.close()
            }
            y += tileH
            yield()
        }
        return tiles
    } finally {
        skiaImg.close()
    }
}
