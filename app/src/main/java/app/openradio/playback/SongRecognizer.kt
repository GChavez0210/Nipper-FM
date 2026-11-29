package app.openradio.playback

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/**
 * An installed music-recognition app that exposes a direct live-listening launch intent.
 */
data class SongRecognizerApp(
    val id: String,
    val label: String,
    val action: String,
    val packageName: String,
    val activityName: String,
)

/**
 * Discovers and launches installed third-party song-identification apps (Shazam, SoundHound,
 * Google Song Search). Android 11+ visibility is declared via `<queries>` in `AndroidManifest.xml`.
 *
 * Consumer music-recognition apps on Android do not accept `ACTION_SEND` audio clips; instead they
 * expose microphone-based live-listening activity actions. Nipper FM shows the button only when an
 * audible speaker or Cast output is active (hiding it when headphones are connected), and pairs
 * launching with `C.ALLOW_CAPTURE_BY_ALL` plus a brief audio-focus grace window so playback keeps
 * running while the recognizer listens.
 */
object SongRecognizer {

    const val ACTION_SHAZAM = "com.shazam.android.intent.actions.START_TAGGING"
    const val ACTION_SOUNDHOUND = "com.soundhound.android.ID_NOW_EXTERNAL"
    const val ACTION_GOOGLE_MUSIC_SEARCH = "com.google.android.googlequicksearchbox.MUSIC_SEARCH"

    internal data class OutputDevice(
        val type: Int,
        val productName: String = "",
    )

    private data class Candidate(
        val id: String,
        val action: String,
        val defaultLabel: String,
        val forceDefaultLabel: Boolean = false,
    )

    private val CANDIDATES = listOf(
        Candidate(
            id = "shazam",
            action = ACTION_SHAZAM,
            defaultLabel = "Shazam",
        ),
        Candidate(
            id = "soundhound",
            action = ACTION_SOUNDHOUND,
            defaultLabel = "SoundHound",
        ),
        Candidate(
            id = "google_song_search",
            action = ACTION_GOOGLE_MUSIC_SEARCH,
            defaultLabel = "Google Song Search",
            // Google's launcher label is just "Google", which is ambiguous in a song-ID chooser.
            forceDefaultLabel = true,
        ),
    )

    private val MEDIA_ATTRIBUTES: AudioAttributes by lazy {
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    }

    private val HEADPHONE_NAME_REGEX = Regex(
        """\b(?:headphone|headphones|headset|earbud|earbuds|earphone|earphones|buds|airpods|pods|ear|quietcomfort|wh-\d+|wf-\d+|qc\d+)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val SPEAKER_NAME_REGEX = Regex(
        """\b(?:speaker|speakers|soundbar|soundlink|boombox|boom|megaboom|wonderboom|flip|charge|xtreme|sonos|echo|homepod|stereo|car|auto|tv|receiver|subwoofer|jbl|marshall|pill|dock)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun installed(context: Context): List<SongRecognizerApp> =
        resolveInstalled(context.packageManager)

    /**
     * Returns true when audio is playing out of an audible speaker (phone speaker, external/BLE/HDMI/
     * line/Bluetooth speaker) or a Google Cast receiver, and false when routed to headphones so the
     * mic-based recognizer button stays hidden on headphones.
     */
    fun isAudibleOutputRoute(context: Context, isCastingRemote: Boolean): Boolean {
        if (isCastingRemote) return true
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val routed = runCatching { am.getAudioDevicesForAttributes(MEDIA_ATTRIBUTES) }
                .getOrNull()
                .orEmpty()
            if (routed.isNotEmpty()) {
                return isAudibleFromRoutedDevices(
                    routed.map { OutputDevice(it.type, it.productName.toString()) },
                )
            }
        }
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .map { OutputDevice(it.type, it.productName.toString()) }
        return isAudibleFromConnectedDevices(outputs)
    }

    internal fun isAudibleFromRoutedDevices(routed: List<OutputDevice>): Boolean {
        if (routed.isEmpty()) return true
        return routed.any { !isHeadphoneDevice(it) }
    }

    internal fun isAudibleFromConnectedDevices(connected: List<OutputDevice>): Boolean {
        if (connected.isEmpty()) return true
        return connected.none { isHeadphoneDevice(it) }
    }

    internal fun isHeadphoneDevice(device: OutputDevice): Boolean = when (device.type) {
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        -> true
        AudioDeviceInfo.TYPE_HEARING_AID -> true
        AudioDeviceInfo.TYPE_BLE_HEADSET -> true
        TYPE_BLE_HEARING_AID_VALUE -> true
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> !looksLikeBluetoothSpeaker(device.productName)
        else -> false
    }

    private fun looksLikeBluetoothSpeaker(productName: String): Boolean {
        val name = productName.trim()
        if (name.isEmpty()) return false
        if (HEADPHONE_NAME_REGEX.containsMatchIn(name)) return false
        return SPEAKER_NAME_REGEX.containsMatchIn(name)
    }

    internal fun resolveInstalled(pm: PackageManager): List<SongRecognizerApp> {
        val seen = LinkedHashSet<Pair<String, String>>()
        val result = ArrayList<SongRecognizerApp>()
        for (candidate in CANDIDATES) {
            val probe = Intent(candidate.action).addCategory(Intent.CATEGORY_DEFAULT)
            val matches = queryActivities(pm, probe)
            for (info in matches) {
                val activity = info.activityInfo ?: continue
                if (!activity.exported) continue
                val key = activity.packageName to activity.name
                if (!seen.add(key)) continue
                val label = if (candidate.forceDefaultLabel) {
                    candidate.defaultLabel
                } else {
                    info.loadLabel(pm).toString().trim().takeIf { it.isNotEmpty() }
                        ?: candidate.defaultLabel
                }
                result += SongRecognizerApp(
                    id = candidate.id,
                    label = label,
                    action = candidate.action,
                    packageName = activity.packageName,
                    activityName = activity.name,
                )
            }
        }
        return result
    }

    fun buildLaunchIntent(app: SongRecognizerApp): Intent =
        Intent(app.action)
            .addCategory(Intent.CATEGORY_DEFAULT)
            .setClassName(app.packageName, app.activityName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun launch(context: Context, app: SongRecognizerApp): Boolean =
        try {
            context.startActivity(buildLaunchIntent(app))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }

    @Suppress("DEPRECATION")
    private fun queryActivities(pm: PackageManager, intent: Intent): List<ResolveInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()),
            )
        } else {
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }

    // AudioDeviceInfo.TYPE_BLE_HEARING_AID (API 35+); kept as a constant for minSdk 26 compatibility.
    private const val TYPE_BLE_HEARING_AID_VALUE = 33
}
