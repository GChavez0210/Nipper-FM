package app.openradio.ui.sleep

import android.graphics.BitmapFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Pixel content is checked in SleepSoundArtworkInstrumentedTest; Robolectric's canvas does not draw. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SleepSoundArtworkTest {

    @Test
    fun everySoundGetsSquareDecodableCover() {
        for (id in SLEEP_SOUND_IDS) {
            val bytes = SleepSoundArtwork.jpegFor(id)
            assertNotNull(id, bytes)
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes!!.size)
            assertNotNull(id, bmp)
            assertEquals(id, SleepSoundArtwork.SIZE_PX, bmp.width)
            assertEquals(id, SleepSoundArtwork.SIZE_PX, bmp.height)
        }
    }

    @Test
    fun coverIsCachedPerSound() {
        assertSame(SleepSoundArtwork.jpegFor("ocean"), SleepSoundArtwork.jpegFor("ocean"))
    }

    companion object {
        val SLEEP_SOUND_IDS = listOf(
            "rain", "rain-roof", "thunderstorm", "ocean", "campfire",
            "night", "fan", "white-noise", "pink-noise", "brown-noise",
        )
    }
}
