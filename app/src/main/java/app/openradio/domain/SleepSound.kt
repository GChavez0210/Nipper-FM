package app.openradio.domain

import android.content.Context
import androidx.annotation.RawRes
import app.openradio.R
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Shared duration presets (minutes) for both the radio and sleep-sound sleep timers. */
val SLEEP_TIMER_STEPS = listOf(15, 30, 45, 60, 90)

@Serializable
data class SleepSoundManifest(
    val version: Int = 1,
    val sounds: List<SleepSound> = emptyList(),
)

@Serializable
data class SleepSound(
    val id: String,
    val title: String,
    val res: String,
    val durationMs: Long,
    val bytes: Long = 0L,
    val sha256: String = "",
    val license: String,
    val licenseUrl: String = "",
    val creator: String,
    val source: String = "",
    val sourceUrl: String = "",
    val attributionRequired: Boolean = false,
    val generated: Boolean = false,
    val modifications: String = "",
)

/**
 * Loads the bundled offline sleep sound catalogue from `assets/sleep_sounds.json`.
 * Resource IDs are mapped statically so release resource shrinking (`isShrinkResources = true`)
 * retains every bundled loop without reflection.
 */
object SleepSoundCatalog {
    const val ASSET_NAME = "sleep_sounds.json"
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cached: List<SleepSound>? = null

    fun parse(rawJson: String): List<SleepSound> =
        json.decodeFromString(SleepSoundManifest.serializer(), rawJson).sounds

    fun load(context: Context): Result<List<SleepSound>> {
        cached?.let { return Result.success(it) }
        return runCatching {
            val text = context.assets.open(ASSET_NAME).bufferedReader().use { it.readText() }
            parse(text).also { cached = it }
        }
    }

    @RawRes
    fun rawResId(resName: String): Int = when (resName) {
        "sleep_rain" -> R.raw.sleep_rain
        "sleep_rain_roof" -> R.raw.sleep_rain_roof
        "sleep_thunderstorm" -> R.raw.sleep_thunderstorm
        "sleep_ocean" -> R.raw.sleep_ocean
        "sleep_campfire" -> R.raw.sleep_campfire
        "sleep_night" -> R.raw.sleep_night
        "sleep_fan" -> R.raw.sleep_fan
        "sleep_forest" -> R.raw.sleep_forest
        "sleep_river" -> R.raw.sleep_river
        "sleep_white_noise" -> R.raw.sleep_white_noise
        "sleep_pink_noise" -> R.raw.sleep_pink_noise
        "sleep_brown_noise" -> R.raw.sleep_brown_noise
        else -> 0
    }
}
