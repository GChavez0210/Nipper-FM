package app.openradio.ui.sleep

import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Runs on the platform canvas; Robolectric's does not draw pixels in this setup. */
class SleepSoundArtworkInstrumentedTest {

    @Test
    fun coverUsesTheSoundsOwnColorsAndIcon() {
        val rain = SleepSoundArtwork.render("rain", 96)
        val fire = SleepSoundArtwork.render("campfire", 96)
        // The top corner is the sound's tile color, so different sounds get different covers.
        val rainTop = sleepMoodColors("rain", dark = true).first.toArgb()
        assertTrue("rain corner #%08X".format(rain.getPixel(1, 1)), isNear(rainTop, rain.getPixel(1, 1)))
        assertNotEquals(rain.getPixel(1, 1), fire.getPixel(1, 1))
        // The icon is drawn in the sound's tint in the middle of the cover, and not at the edge.
        val tint = sleepIconTint("campfire", dark = true).toArgb()
        val center = (24 until 72).any { y -> (24 until 72).any { x -> isNear(tint, fire.getPixel(x, y)) } }
        assertTrue("campfire icon tint drawn in the center", center)
        assertTrue((0 until 96).none { isNear(tint, fire.getPixel(it, 2)) })
    }

    private fun isNear(expected: Int, actual: Int, tolerance: Int = 6): Boolean =
        listOf(16, 8, 0).all { abs(((expected shr it) and 0xFF) - ((actual shr it) and 0xFF)) <= tolerance }
}
