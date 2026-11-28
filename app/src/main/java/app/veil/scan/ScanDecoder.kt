package app.veil.scan

import app.veil.R
import app.veil.core.tr
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import zxingcpp.BarcodeReader
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.max

data class ScanPoint(val x: Float, val y: Float)
data class ScanCode(val text: String, val points: List<ScanPoint>)
data class ScanImage(val bitmap: Bitmap, val codes: List<ScanCode>)

/** Reopens only the selected URI (or in-memory web response). Never creates a file or a cache. */
fun interface ScanSource { fun open(): InputStream }

class ScanDecoder {
    private val reader = BarcodeReader(BarcodeReader.Options(
        formats = setOf(BarcodeReader.Format.QR_CODE, BarcodeReader.Format.MICRO_QR_CODE, BarcodeReader.Format.RMQR_CODE),
        tryHarder = true, tryRotate = true, tryInvert = true, tryDownscale = true, tryDenoise = true,
        textMode = BarcodeReader.TextMode.PLAIN,
    ))

    fun read(bitmap: Bitmap): List<ScanCode> = reader.read(bitmap).mapNotNull { result ->
        val text = result.text?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        if (result.error?.type?.let { it != BarcodeReader.ErrorType.NONE } == true) return@mapNotNull null
        val p = result.position
        ScanCode(text, listOf(p.topLeft, p.topRight, p.bottomRight, p.bottomLeft).map {
            ScanPoint(it.x.toFloat() / bitmap.width, it.y.toFloat() / bitmap.height)
        })
    }

    @Suppress("DEPRECATION")
    suspend fun decode(source: ScanSource): ScanImage {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        source.open().use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { tr(R.string.ui_could_not_read_this_image) }
        require(bounds.outWidth.toLong() * bounds.outHeight <= 120_000_000) { tr(R.string.ui_image_dimensions_are_too_large_select_a_cropped_screenshot) }
        val orientation = runCatching { source.open().use { ExifInterface(it).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
        ) } }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val preview = load(source, sampleFor(bounds.outWidth, bounds.outHeight, PREVIEW_EDGE))
        try {
            var codes = read(preview)
            currentCoroutineContext().ensureActive()
            if (codes.isEmpty()) {
                // Full source pixels for ordinary photos, a bounded allocation for very large ones.
                val maxPixels = (Runtime.getRuntime().maxMemory() / 32).coerceIn(1_000_000L, 8_000_000L)
                var sample = 1
                while ((bounds.outWidth.toLong() / sample) * (bounds.outHeight / sample) > maxPixels) sample *= 2
                if (sample < sampleFor(bounds.outWidth, bounds.outHeight, PREVIEW_EDGE)) {
                    val detail = load(source, sample)
                    try { codes = read(detail) } finally { detail.recycle() }
                }
            }
            currentCoroutineContext().ensureActive()
            if (codes.isEmpty()) {
                // Overlapping original-resolution tiles keep 50 MP photos within the memory budget.
                val region = runCatching { source.open().use { BitmapRegionDecoder.newInstance(it, false) } }.getOrNull()
                if (region != null) try {
                    val found = mutableListOf<ScanCode>()
                    var y = 0
                    while (y < bounds.outHeight) {
                        var x = 0
                        while (x < bounds.outWidth) {
                            currentCoroutineContext().ensureActive()
                            val rect = Rect(x, y, (x + TILE_EDGE).coerceAtMost(bounds.outWidth), (y + TILE_EDGE).coerceAtMost(bounds.outHeight))
                            val tile = region.decodeRegion(rect, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })
                            if (tile != null) try {
                                read(tile).forEach { code ->
                                    val mapped = code.copy(points = code.points.map { p ->
                                        ScanPoint((x + p.x * tile.width) / bounds.outWidth, (y + p.y * tile.height) / bounds.outHeight)
                                    })
                                    if (found.none { sameLocation(it, mapped) }) found += mapped
                                }
                            } finally { tile.recycle() }
                            x += TILE_EDGE - TILE_OVERLAP
                        }
                        y += TILE_EDGE - TILE_OVERLAP
                    }
                    codes = found
                } finally { region.recycle() }
            }
            currentCoroutineContext().ensureActive()
            val matrix = orientationMatrix(orientation)
            val display = if (matrix.isIdentity) preview else Bitmap.createBitmap(preview, 0, 0, preview.width, preview.height, matrix, true)
            if (display !== preview) preview.recycle()
            return ScanImage(display, codes.map { c -> c.copy(points = c.points.map { orient(it, orientation) }) })
        } catch (e: Throwable) {
            if (!preview.isRecycled) preview.recycle()
            throw e
        }
    }

    private fun load(source: ScanSource, sample: Int): Bitmap = source.open().use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: error(tr(R.string.ui_could_not_decode_this_image))
    }

    companion object {
        private const val PREVIEW_EDGE = 1600
        private const val TILE_EDGE = 2048
        private const val TILE_OVERLAP = 512

        private fun sampleFor(w: Int, h: Int, edge: Int): Int {
            var sample = 1
            while (max(w, h) / sample > edge) sample *= 2
            return sample
        }

        private fun sameLocation(a: ScanCode, b: ScanCode): Boolean = a.text == b.text &&
            abs(a.points.map { it.x }.average() - b.points.map { it.x }.average()) < 0.02 &&
            abs(a.points.map { it.y }.average() - b.points.map { it.y }.average()) < 0.02

        private fun orientationMatrix(o: Int) = Matrix().apply {
            when (o) {
                2 -> setScale(-1f, 1f)
                3 -> setRotate(180f)
                4 -> setScale(1f, -1f)
                5 -> { setRotate(90f); postScale(-1f, 1f) }
                6 -> setRotate(90f)
                7 -> { setRotate(90f); postScale(1f, -1f) }
                8 -> setRotate(270f)
            }
        }

        private fun orient(p: ScanPoint, o: Int) = when (o) {
            2 -> ScanPoint(1 - p.x, p.y)
            3 -> ScanPoint(1 - p.x, 1 - p.y)
            4 -> ScanPoint(p.x, 1 - p.y)
            5 -> ScanPoint(p.y, p.x)
            6 -> ScanPoint(1 - p.y, p.x)
            7 -> ScanPoint(1 - p.y, 1 - p.x)
            8 -> ScanPoint(p.y, 1 - p.x)
            else -> p
        }
    }
}
