package com.masfana.fanacumik.hdtiles.test

import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.util.Log
import com.masfana.fanacumik.platform.decodeHdWebtoonTiles
import java.io.File
import kotlinx.coroutines.runBlocking

/**
 * Device-side check of the Android HD-tile slicer: the real `BitmapRegionDecoder` →
 * `Bitmap.createScaledBitmap` → `asImageBitmap` path, which no host-JVM test can reach because
 * `android.graphics` is stubbed there.
 *
 * Run it against a booted emulator or device:
 *
 * ```
 * ./kotlin build -m androidInstrumented
 * adb install -r build/tasks/_androidInstrumented_buildAndroidDebug/gradle-project-debug.apk
 * adb shell am instrument -w -r com.masfana.fanacumik.hdtiles.test/.HdTileInstrumentation
 * ```
 *
 * A pass prints `INSTRUMENTATION_RESULT: hdTiles=tiles=… widths=… heights=… sum=…` with
 * `INSTRUMENTATION_CODE: -1`; a failure prints `hdTilesFailure` and code `0`.
 */
class HdTileInstrumentation : Instrumentation() {

    /**
     * The check runs here rather than in [onStart]: on the API 37 image this was verified against,
     * `start` is never delivered, while `am instrument`'s result watcher is attached before `onCreate`.
     */
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        val result = Bundle()
        val report = runCatching { runBlocking { checkTiles() } }
        report
            .onSuccess { result.putString(KEY_TILES, it) }
            .onFailure { result.putString(KEY_FAILURE, it.toString()) }
        Log.i(TAG, report.getOrElse { "failed=$it" })
        finish(if (report.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
    }

    /**
     * Two fixtures so both branches of the Android slicer run: an unscaled strip (`capW == origW`, so
     * `decodeRegion` returns at cap width and `createScaledBitmap` is skipped) and a strip wider than
     * `2 * maxWidthPx` (so the decoder samples, `decoded.width != capW`, and the scale branch runs).
     */
    private suspend fun checkTiles(): String {
        val unscaled = slice(
            width = 400,
            height = 6000,
            maxWidthPx = 768,
        ) { tiles, heights ->
            check(tiles.size == 3) { "unscaled: expected 3 tiles, got ${tiles.size}" }
            check(tiles.all { it.width == 400 }) { "unscaled: widths ${tiles.map { it.width }} != 400" }
            check(heights.all { it <= 2048 }) { "unscaled: heights $heights exceed 2048" }
            check(heights.sum() == 6000) { "unscaled: heights $heights do not cover 6000" }
            "tiles=${tiles.size} widths=${tiles.map { it.width }} heights=$heights sum=${heights.sum()}"
        }
        val downscaled = slice(
            width = 1200,
            height = 3000,
            maxWidthPx = 200,
        ) { tiles, heights ->
            // capW = 400, inSampleSize = 2: tiles must come back at the cap, not at 1200 or 2048 tall.
            check(tiles.size == 2) { "downscaled: expected 2 tiles, got ${tiles.size}" }
            check(tiles.all { it.width == 400 }) { "downscaled: widths ${tiles.map { it.width }} != 400" }
            check(heights.all { it < 1000 }) { "downscaled: heights $heights were not capped" }
            check(heights.sum() in 990..1010) { "downscaled: heights $heights do not cover the capped 1000" }
            "tiles=${tiles.size} widths=${tiles.map { it.width }} heights=$heights sum=${heights.sum()}"
        }
        return "unscaled[$unscaled] downscaled[$downscaled]"
    }

    private suspend fun slice(
        width: Int,
        height: Int,
        maxWidthPx: Int,
        assertTiles: (List<androidx.compose.ui.graphics.ImageBitmap>, List<Int>) -> String,
    ): String {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint()
        var y = 0
        while (y < height) {
            // Distinct bands, so a decoder that silently dropped a region would show up in the tiles.
            paint.color = Color.rgb(20 + (y / 400) % 100, 40, 120)
            canvas.drawRect(0f, y.toFloat(), width.toFloat(), (y + 400).toFloat(), paint)
            y += 400
        }
        val file = File(context.cacheDir, "hd_tiles_${width}x$height.png")
        try {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            bitmap.recycle()
        }
        try {
            val tiles = decodeHdWebtoonTiles(
                source = file.absolutePath,
                maxWidthPx = maxWidthPx,
                currentRenderedWidthPx = 0,
                maxSingleHeightPx = 1200,
                httpClient = null,
            )
            return assertTiles(tiles, tiles.map { it.height })
        } finally {
            file.delete()
        }
    }

    private companion object {
        const val TAG = "HDSELFTEST"
        const val KEY_TILES = "hdTiles"
        const val KEY_FAILURE = "hdTilesFailure"
    }
}