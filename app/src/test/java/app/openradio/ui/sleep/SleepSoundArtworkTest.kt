package app.openradio.ui.sleep

import android.graphics.BitmapFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Grain
import org.junit.Assert.assertNotEquals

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
    fun forestAndRiverHaveDedicatedIconsAndPalettes() {
        val fallbackDark = sleepMoodColors("unknown-sound", dark = true)
        val fallbackLight = sleepMoodColors("unknown-sound", dark = false)
        val fallbackTintDark = sleepIconTint("unknown-sound", dark = true)
        val fallbackTintLight = sleepIconTint("unknown-sound", dark = false)
        for (id in listOf("forest", "river")) {
            assertNotEquals("$id should not use fallback icon", Icons.Filled.Grain, iconForSound(id))
            assertNotEquals("$id should not use fallback dark palette", fallbackDark, sleepMoodColors(id, dark = true))
            assertNotEquals("$id should not use fallback light palette", fallbackLight, sleepMoodColors(id, dark = false))
            assertNotEquals("$id should not use fallback dark tint", fallbackTintDark, sleepIconTint(id, dark = true))
            assertNotEquals("$id should not use fallback light tint", fallbackTintLight, sleepIconTint(id, dark = false))
        }
    }

    @Test
    fun coverIsCachedPerSound() {
        assertSame(SleepSoundArtwork.jpegFor("ocean"), SleepSoundArtwork.jpegFor("ocean"))
    }

    companion object {
        val SLEEP_SOUND_IDS = listOf(
            "rain", "rain-roof", "thunderstorm", "ocean", "campfire",
            "night", "fan", "forest", "river", "white-noise", "pink-noise", "brown-noise",
        )
    }
}
