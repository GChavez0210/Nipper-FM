package app.openradio.ui.theme

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArtworkAccentTest {

    private fun solidBitmap(width: Int, height: Int, argb: Int): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            eraseColor(argb)
        }

    @Test
    fun extractsClampedRichHueFromVibrantArtwork() {
        // Pure vivid crimson-red artwork
        val bmp = solidBitmap(64, 64, AndroidColor.rgb(220, 40, 60))
        val color = extractAmbientColor(bmp)
        assertNotNull(color)
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(color!!.toArgb(), hsv)
        // Hue stays near red (~350..10 deg), saturation/value clamped for legibility.
        assertTrue("Expected red hue, got ${hsv[0]}", hsv[0] >= 340f || hsv[0] <= 20f)
        assertTrue("Expected clamped saturation in [0.27, 0.69], got ${hsv[1]}", hsv[1] in 0.27f..0.69f)
        assertTrue("Expected clamped value in [0.31, 0.57], got ${hsv[2]}", hsv[2] in 0.31f..0.57f)
    }

    @Test
    fun prefersColorfulRegionOverBlackBorder() {
        val bmp = solidBitmap(64, 64, AndroidColor.BLACK)
        // Paint a colorful blue square in the center
        for (y in 16 until 48) {
            for (x in 16 until 48) {
                bmp.setPixel(x, y, AndroidColor.rgb(40, 120, 220))
            }
        }
        val color = extractAmbientColor(bmp)
        assertNotNull(color)
        val hsv = FloatArray(3)
        AndroidColor.colorToHSV(color!!.toArgb(), hsv)
        assertTrue("Expected blue hue around 210 deg, got ${hsv[0]}", hsv[0] in 190f..235f)
    }

    @Test
    fun handlesPureBlackAndPureWhiteGracefully() {
        val black = extractAmbientColor(solidBitmap(32, 32, AndroidColor.BLACK))
        assertNotNull(black)
        val blackHsv = FloatArray(3)
        AndroidColor.colorToHSV(black!!.toArgb(), blackHsv)
        assertTrue("Expected muted mid-dark fallback for black, got v=${blackHsv[2]}", blackHsv[2] in 0.22f..0.46f)

        val white = extractAmbientColor(solidBitmap(32, 32, AndroidColor.WHITE))
        assertNotNull(white)
        val whiteHsv = FloatArray(3)
        AndroidColor.colorToHSV(white!!.toArgb(), whiteHsv)
        assertTrue("Expected muted mid-dark fallback for white, got v=${whiteHsv[2]}", whiteHsv[2] in 0.22f..0.46f)
    }

    @Test
    fun returnsNullForFullyTransparentBitmap() {
        val transparent = solidBitmap(32, 32, AndroidColor.TRANSPARENT)
        assertNull(extractAmbientColor(transparent))
    }

    @Test
    fun handlesTinyOneByOneBitmap() {
        val tiny = solidBitmap(1, 1, AndroidColor.rgb(60, 180, 120))
        val color = extractAmbientColor(tiny)
        assertNotNull(color)
    }

    @Test
    fun returnsNullForRecycledBitmap() {
        val bmp = solidBitmap(16, 16, AndroidColor.BLUE)
        bmp.recycle()
        assertNull(extractAmbientColor(bmp))
    }
}
