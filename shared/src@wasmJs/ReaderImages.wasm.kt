package com.masfana.fanacumik

import androidx.compose.ui.graphics.ImageBitmap

// shortcut: web has no Coil disk cache, so tall strips render at the bucketed request size.
// Upgrade by slicing the Skia image from the Coil web response in memory.
internal actual suspend fun decodeHdWebtoonTiles(
    filePath: String,
    maxWidthPx: Int,
    currentRenderedWidthPx: Int,
    maxSingleHeightPx: Int,
): List<ImageBitmap> = emptyList()