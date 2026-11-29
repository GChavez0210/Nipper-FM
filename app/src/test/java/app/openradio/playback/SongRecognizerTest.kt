package app.openradio.playback

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class SongRecognizerTest {

    private fun registerRecognizer(
        pm: PackageManager,
        pkg: String,
        activity: String,
        label: String,
        action: String,
        exported: Boolean = true,
    ) {
        val shadowPm = shadowOf(pm)
        val activityInfo = ActivityInfo().apply {
            packageName = pkg
            name = activity
            nonLocalizedLabel = label
            this.exported = exported
        }
        shadowPm.addOrUpdateActivity(activityInfo)
        val filter = IntentFilter(action).apply { addCategory(Intent.CATEGORY_DEFAULT) }
        shadowPm.addIntentFilterForActivity(ComponentName(pkg, activity), filter)
    }

    @Test
    fun returnsEmptyWhenNoRecognizerIsInstalled() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        assertTrue(SongRecognizer.installed(context).isEmpty())
    }

    @Test
    fun discoversExportedShazamSoundHoundAndGoogleSongSearchInOrder() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pm = context.packageManager

        registerRecognizer(
            pm,
            pkg = "com.google.android.googlequicksearchbox",
            activity = "com.google.android.apps.search.soundsearch.SoundSearchActivity",
            label = "Google",
            action = SongRecognizer.ACTION_GOOGLE_MUSIC_SEARCH,
        )
        registerRecognizer(
            pm,
            pkg = "com.shazam.android",
            activity = "com.shazam.android.activities.SplashActivity",
            label = "Shazam",
            action = SongRecognizer.ACTION_SHAZAM,
        )
        registerRecognizer(
            pm,
            pkg = "com.melodis.midomiMusicIdentifier.freemium",
            activity = "com.soundhound.android.appcommon.activity.SplashScreenActivity",
            label = "SoundHound",
            action = SongRecognizer.ACTION_SOUNDHOUND,
        )
        // Non-exported activity should be skipped so tapping never throws SecurityException.
        registerRecognizer(
            pm,
            pkg = "com.example.private",
            activity = "com.example.private.HiddenTagActivity",
            label = "Hidden",
            action = SongRecognizer.ACTION_SHAZAM,
            exported = false,
        )

        val apps = SongRecognizer.installed(context)

        assertEquals(listOf("shazam", "soundhound", "google_song_search"), apps.map { it.id })
        assertEquals(listOf("Shazam", "SoundHound", "Google Song Search"), apps.map { it.label })
    }

    @Test
    fun buildLaunchIntentTargetsExactActivityAndAction() {
        val app = SongRecognizerApp(
            id = "shazam",
            label = "Shazam",
            action = SongRecognizer.ACTION_SHAZAM,
            packageName = "com.shazam.android",
            activityName = "com.shazam.android.activities.SplashActivity",
        )

        val intent = SongRecognizer.buildLaunchIntent(app)

        assertEquals(SongRecognizer.ACTION_SHAZAM, intent.action)
        assertTrue(intent.hasCategory(Intent.CATEGORY_DEFAULT))
        assertEquals("com.shazam.android", intent.component?.packageName)
        assertEquals("com.shazam.android.activities.SplashActivity", intent.component?.className)
        assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    @Test
    fun launchReturnsFalseWhenActivityNotFoundOrSecurityExceptionThrown() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val app = SongRecognizerApp(
            id = "shazam",
            label = "Shazam",
            action = SongRecognizer.ACTION_SHAZAM,
            packageName = "com.shazam.android",
            activityName = "com.shazam.android.activities.MissingActivity",
        )

        val notFoundContext = object : ContextWrapper(base) {
            override fun startActivity(intent: Intent?) {
                throw ActivityNotFoundException("missing")
            }
        }
        assertFalse(SongRecognizer.launch(notFoundContext, app))

        val deniedContext = object : ContextWrapper(base) {
            override fun startActivity(intent: Intent?) {
                throw SecurityException("not exported")
            }
        }
        assertFalse(SongRecognizer.launch(deniedContext, app))
    }

    @Test
    fun hidesOnHeadphonesAndStaysAvailableOnSpeakersAndCast() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // Casting always keeps the Identify button available regardless of local headphone state.
        assertTrue(SongRecognizer.isAudibleOutputRoute(context, isCastingRemote = true))

        // Phone speaker, BLE speaker, HDMI/soundbar, line-out, dock, and Bluetooth speakers stay visible.
        assertTrue(SongRecognizer.isAudibleFromRoutedDevices(listOf(SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER))))
        assertTrue(SongRecognizer.isAudibleFromRoutedDevices(listOf(SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_BLE_SPEAKER))))
        assertTrue(SongRecognizer.isAudibleFromRoutedDevices(listOf(SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_HDMI))))
        assertTrue(SongRecognizer.isAudibleFromRoutedDevices(listOf(SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_LINE_ANALOG))))
        assertTrue(SongRecognizer.isAudibleFromRoutedDevices(listOf(SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_DOCK))))
        assertTrue(
            SongRecognizer.isAudibleFromRoutedDevices(
                listOf(SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "JBL Flip 6")),
            ),
        )
        assertTrue(
            SongRecognizer.isAudibleFromRoutedDevices(
                listOf(SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Bose SoundLink")),
            ),
        )

        // Wired, USB, BLE, hearing aid, and Bluetooth A2DP headphones hide the button.
        assertFalse(SongRecognizer.isAudibleFromRoutedDevices(listOf(SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES))))
        assertFalse(SongRecognizer.isAudibleFromRoutedDevices(listOf(SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET))))
        assertFalse(SongRecognizer.isAudibleFromRoutedDevices(listOf(SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_USB_HEADSET))))
        assertFalse(SongRecognizer.isAudibleFromRoutedDevices(listOf(SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_BLE_HEADSET))))
        assertFalse(
            SongRecognizer.isAudibleFromRoutedDevices(
                listOf(SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Nothing Ear")),
            ),
        )
        assertFalse(
            SongRecognizer.isAudibleFromRoutedDevices(
                listOf(SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "WH-1000XM5")),
            ),
        )
        assertFalse(
            SongRecognizer.isAudibleFromRoutedDevices(
                listOf(SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "")),
            ),
        )

        // Legacy API <33 connected-device list includes builtin speaker alongside headphones -> must hide.
        assertFalse(
            SongRecognizer.isAudibleFromConnectedDevices(
                listOf(
                    SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER),
                    SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES),
                ),
            ),
        )
        assertTrue(
            SongRecognizer.isAudibleFromConnectedDevices(
                listOf(
                    SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER),
                    SongRecognizer.OutputDevice(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "Living Room Speaker"),
                ),
            ),
        )
    }
}
