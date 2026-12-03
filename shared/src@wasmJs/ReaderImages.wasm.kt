package com.masfana.fanacumik

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface

private const val TILE_HEIGHT_PX = 2048

// Lazy because the wasm actual only needs it when a strip must be re-fetched.
private val bytesClient: HttpClient by lazy { HttpClient(Js) }

// Web keeps no Coil disk cache, so Coil hands back a viewport-sized strip and the page renders
// blurry. Re-fetch the encoded image (same-origin /img proxy, already HTTP-cached) and slice it
// the way the desktop and Android targets do from their disk copy.
internal actual suspend fun decodeHdWebtoonTiles(
    source: String,
    maxWidthPx: Int,
    currentRenderedWidthPx: Int,
    maxSingleHeightPx: Int,
): List<ImageBitmap> {
    val bytes = runCatching { bytesClient.get(source).bodyAsBytes() }.getOrNull() ?: return emptyList()
    if (bytes.isEmpty()) return emptyList()
    return runCatching { sliceTiles(bytes, maxWidthPx, currentRenderedWidthPx, maxSingleHeightPx) }
        .getOrDefault(emptyList())
}

private fun sliceTiles(
    bytes: ByteArray,
    maxWidthPx: Int,
    currentRenderedWidthPx: Int,
    maxSingleHeightPx: Int,
): List<ImageBitmap> {
    val skiaImg = org.jetbrains.skia.Image.makeFromEncoded(bytes)
    try {
        val origW = skiaImg.width
        val origH = skiaImg.height
        if (origW <= 0 || origH <= 0) return emptyList()
        val targetW = minOf(origW, maxWidthPx).coerceAtLeast(1)
        if (origH <= maxSingleHeightPx || currentRenderedWidthPx >= targetW) return emptyList()
        val scale = targetW.toFloat() / origW.toFloat()
        val scaledTotalH = (origH * scale).toInt().coerceAtLeast(1)
        val tiles = ArrayList<ImageBitmap>((scaledTotalH + TILE_HEIGHT_PX - 1) / TILE_HEIGHT_PX)
        var y = 0
        while (y < scaledTotalH) {
            val tileH = minOf(TILE_HEIGHT_PX, scaledTotalH - y)
            val srcTop = y / scale
            val srcBottom = ((y + tileH) / scale).coerceAtMost(origH.toFloat())
            val surface = Surface.makeRasterN32Premul(targetW, tileH)
            try {
                surface.canvas.drawImageRect(
                    skiaImg,
                    Rect.makeLTRB(0f, srcTop, origW.toFloat(), srcBottom),
                    Rect.makeWH(targetW.toFloat(), tileH.toFloat()),
                    SamplingMode.MITCHELL,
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
        }
        return tiles
    } finally {
        skiaImg.close()
    }
}
