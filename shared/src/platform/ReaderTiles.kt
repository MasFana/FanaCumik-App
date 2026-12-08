package com.masfana.fanacumik.platform

import androidx.compose.ui.graphics.ImageBitmap
import io.ktor.client.HttpClient

/**
 * Decodes a tall webtoon strip into tiles that fit the platform texture limit. Android and JVM
 * use BitmapRegionDecoder / Skia codecs, the web build slices with canvases.
 */
internal expect suspend fun decodeHdWebtoonTiles(
    source: String,
    maxWidthPx: Int,
    currentRenderedWidthPx: Int,
    maxSingleHeightPx: Int,
    httpClient: HttpClient? = null,
): List<ImageBitmap>

/** RAM budget for the controller's decoded-HD-tile LRU, in bytes. */
internal expect fun decodedTileCacheBudgetBytes(): Long
