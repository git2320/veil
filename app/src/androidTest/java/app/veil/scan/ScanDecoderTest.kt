package app.veil.scan

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ScanDecoderTest {
    private fun source(name: String) = ScanSource {
        InstrumentationRegistry.getInstrumentation().context.assets.open("scan/$name")
    }

    @Test fun recognizesAnOrdinaryQrOffline() = runBlocking {
        val decoded = ScanDecoder().decode(source("single.png"))
        assertEquals(listOf("https://example.test/qr"), decoded.codes.map { it.text })
        assertTrue(decoded.codes.single().points.all { it.x in 0f..1f && it.y in 0f..1f })
        decoded.bitmap.recycle()
    }

    @Test fun recognizesTiltedBlurredAndInvertedQr() = runBlocking {
        val decoded = ScanDecoder().decode(source("tilted-inverted.png"))
        assertEquals("https://example.test/qr", decoded.codes.single().text)
        decoded.bitmap.recycle()
    }

    @Test fun returnsEveryCodeAndItsSeparatePosition() = runBlocking {
        val decoded = ScanDecoder().decode(source("multiple.png"))
        assertEquals(setOf("https://example.test/qr", "WIFI:T:WPA;S:Veil;P:offline-only;;"), decoded.codes.map { it.text }.toSet())
        assertEquals(2, decoded.codes.size)
        decoded.bitmap.recycle()
    }

    @Test fun identicalPayloadsInDifferentLocationsRemainSelectable() = runBlocking {
        val decoded = ScanDecoder().decode(source("repeated.png"))
        assertEquals(2, decoded.codes.size)
        assertEquals(1, decoded.codes.map { it.text }.toSet().size)
        assertTrue(kotlin.math.abs(decoded.codes[0].points[0].x - decoded.codes[1].points[0].x) > 0.2f)
        decoded.bitmap.recycle()
    }

    @Test fun retriesOriginalResolutionTilesFor50MpPhotos() = runBlocking {
        val decoded = ScanDecoder().decode(source("50mp.png"))
        assertEquals("https://large.example.test/hidden", decoded.codes.single().text)
        assertTrue(decoded.bitmap.width <= 1600)
        assertEquals(0.85, decoded.codes.single().points.map { it.x }.average(), 0.02)
        assertEquals(0.70, decoded.codes.single().points.map { it.y }.average(), 0.02)
        decoded.bitmap.recycle()
    }

    @Test fun exifRotationKeepsMarkersAlignedWithTheDisplayedImage() = runBlocking {
        val plain = ScanDecoder().decode(source("single.png"))
        val rotated = ScanDecoder().decode(source("rotated.jpg"))
        val originalPoint = plain.codes.single().points.first()
        val rotatedPoint = rotated.codes.single().points.first()
        assertEquals((1 - originalPoint.y).toDouble(), rotatedPoint.x.toDouble(), 0.02)
        assertEquals(originalPoint.x.toDouble(), rotatedPoint.y.toDouble(), 0.02)
        plain.bitmap.recycle()
        rotated.bitmap.recycle()
    }
}
