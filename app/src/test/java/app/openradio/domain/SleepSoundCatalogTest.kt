package app.openradio.domain

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepSoundCatalogTest {

    private fun assetFile(): File = File("src/main/assets/${SleepSoundCatalog.ASSET_NAME}")

    @Test
    fun manifestContainsTenUniqueValidCc0SoundsWithinSizeBudget() {
        val file = assetFile()
        assertTrue("Missing ${file.absolutePath}", file.isFile)
        val sounds = SleepSoundCatalog.parse(file.readText())
        assertEquals(10, sounds.size)
        assertEquals(10, sounds.map { it.id }.toSet().size)
        assertEquals(10, sounds.map { it.res }.toSet().size)

        var totalBytes = 0L
        for (sound in sounds) {
            assertTrue("Blank title for ${sound.id}", sound.title.isNotBlank())
            assertTrue("Invalid res name ${sound.res}", sound.res.matches(Regex("[a-z0-9_]+")))
            assertNotEquals("Unmapped raw resource ${sound.res}", 0, SleepSoundCatalog.rawResId(sound.res))
            assertTrue("Duration must be positive for ${sound.id}", sound.durationMs > 0L)
            assertEquals("CC0 1.0", sound.license)
            assertTrue("Blank creator for ${sound.id}", sound.creator.isNotBlank())
            assertTrue("Blank modifications for ${sound.id}", sound.modifications.isNotBlank())
            val rawFile = File("src/main/res/raw/${sound.res}.ogg")
            assertTrue("Missing raw file ${rawFile.absolutePath}", rawFile.isFile)
            assertEquals("Byte mismatch for ${sound.id}", rawFile.length(), sound.bytes)
            totalBytes += rawFile.length()
        }
        assertTrue("Total bundle $totalBytes exceeds 2.5 MB budget", totalBytes <= 2_500_000L)
    }

    @Test
    fun sleepTimerStepsMatchExpectedPresets() {
        assertEquals(listOf(15, 30, 45, 60, 90), SLEEP_TIMER_STEPS)
    }
}
