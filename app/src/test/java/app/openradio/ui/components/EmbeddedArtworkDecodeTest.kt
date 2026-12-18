package app.openradio.ui.components

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EmbeddedArtworkDecodeTest {

    private fun png(width: Int, height: Int): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
    }

    @Test
    fun sampleSizeKeepsLongestEdgeAtOrAboveMax() {
        assertEquals(1, embeddedArtworkSampleSize(600, 600, 1024))
        assertEquals(1, embeddedArtworkSampleSize(1024, 1024, 1024))
        assertEquals(1, embeddedArtworkSampleSize(2047, 2047, 1024))
        assertEquals(2, embeddedArtworkSampleSize(2048, 2048, 1024))
        assertEquals(2, embeddedArtworkSampleSize(3000, 3000, 1024))
        assertEquals(4, embeddedArtworkSampleSize(4096, 1000, 1024))
    }

    @Test
    fun decodesSmallCoverAtFullSize() {
        val bmp = decodeEmbeddedArtwork(png(300, 300))
        assertNotNull(bmp)
        assertEquals(300, bmp!!.width)
    }

    @Test
    fun downsamplesLargeCover() {
        val bmp = decodeEmbeddedArtwork(png(3000, 3000))
        assertNotNull(bmp)
        assertEquals(1500, bmp!!.width)
        assertEquals(1500, bmp.height)
    }

    // Malformed-input handling is covered by EmbeddedArtworkDecodeInstrumentedTest: Robolectric's
    // BitmapFactory shadow returns a placeholder bitmap for arbitrary bytes.
}
