package app.openradio.domain

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepSoundCatalogTest {

    private fun assetFile(): File = File("src/main/assets/${SleepSoundCatalog.ASSET_NAME}")

    @Test
    fun manifestContainsTwelveUniqueValidCc0SoundsWithinSizeBudget() {
        val file = assetFile()
        assertTrue("Missing ${file.absolutePath}", file.isFile)
        val manifest = file.readText()
        val version = Json.parseToJsonElement(manifest).jsonObject.getValue("version").jsonPrimitive.int
        val sounds = SleepSoundCatalog.parse(manifest)
        assertEquals(12, sounds.size)
        assertEquals(12, sounds.map { it.id }.toSet().size)
        assertEquals(12, sounds.map { it.res }.toSet().size)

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
        val budget = when (version) {
            1 -> 2_500_000L
            2 -> 5_750_000L // Full replacement: longer source takes, native stereo where available.
            3 -> 6_000_000L // Adds forest and river without inflating short source loops.
            else -> error("No sleep bundle size budget for catalog version $version")
        }
        assertTrue("Total bundle $totalBytes exceeds v$version ceiling $budget bytes", totalBytes <= budget)
    }

    @Test
    fun sleepTimerStepsMatchExpectedPresets() {
        assertEquals(listOf(15, 30, 45, 60, 90), SLEEP_TIMER_STEPS)
    }
}
