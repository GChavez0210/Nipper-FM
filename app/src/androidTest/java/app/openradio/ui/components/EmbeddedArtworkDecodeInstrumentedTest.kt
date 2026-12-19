package app.openradio.ui.components

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Runs against the platform BitmapFactory, which Robolectric does not model for bad input. */
class EmbeddedArtworkDecodeInstrumentedTest {

    @Test
    fun malformedOrTruncatedBytesReturnNull() {
        assertNull(decodeEmbeddedArtwork(byteArrayOf(1, 2, 3, 4, 5)))
        assertNull(decodeEmbeddedArtwork(ByteArray(0)))
        assertNull(decodeEmbeddedArtwork(ByteArray(4096) { 0x7F }))
    }

    @Test
    fun largeJpegIsDownsampled() {
        val bmp = Bitmap.createBitmap(3000, 3000, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
            out.toByteArray()
        }
        val decoded = decodeEmbeddedArtwork(bytes)
        assertNotNull(decoded)
        assertEquals(1500, decoded!!.width)
    }
}
