package app.openradio.playback

import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import androidx.test.platform.app.InstrumentationRegistry
import app.openradio.R
import app.openradio.domain.SleepSoundCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class SleepSoundSessionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val token = SessionToken(context, ComponentName(context, SleepSoundService::class.java))

    @org.junit.Before
    fun grantNotifications() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
                context.packageName,
                android.Manifest.permission.POST_NOTIFICATIONS,
            )
        }
    }

    @Test
    fun catalogLoadsFromBundledAssetsAndResolvesAllRawIds() {
        val sounds = SleepSoundCatalog.load(context).getOrThrow()
        assertEquals(12, sounds.size)
        sounds.forEach { sound ->
            assertTrue("Missing raw res for ${sound.id}", SleepSoundCatalog.rawResId(sound.res) != 0)
        }
    }

    @Test
    fun playsAllBundledLoops() = withController { controller ->
        val sounds = SleepSoundCatalog.load(context).getOrThrow()
        assertEquals(12, sounds.size)
        for (sound in sounds) {
            val raw = SleepSoundCatalog.rawResId(sound.res)
            withContext(Dispatchers.Main) {
                controller.setMediaItem(mediaItem(sound.id, sound.title, raw))
                controller.prepare()
                controller.play()
            }
            awaitCondition {
                controller.currentMediaItem?.mediaId == sound.id &&
                    controller.isPlaying && controller.currentPosition > 100L
            }
            val endMs = withContext(Dispatchers.Main) {
                assertEquals(1, controller.mediaItemCount)
                assertEquals(Player.REPEAT_MODE_ONE, controller.repeatMode)
                controller.duration.also {
                    assertTrue("Invalid duration for ${sound.id}", it > 1_100L)
                    controller.seekTo(it - 1_000L)
                }
            }
            // Jump near the end to exercise the real end-of-item wrap with each resource.
            awaitCondition { controller.currentPosition >= endMs - 1_050L }
            awaitCondition {
                controller.currentMediaItem?.mediaId == sound.id &&
                    controller.isPlaying && controller.currentPosition < 800L
            }
        }
    }

    @Test
    fun playsLoopsSwitchesAndManagesSleepTimer() = withController { controller ->
        val rain = mediaItem("rain", "Rain", R.raw.sleep_rain)
        withContext(Dispatchers.Main) {
            controller.setMediaItem(rain)
            controller.prepare()
            controller.play()
        }

        awaitCondition { controller.isPlaying }
        withContext(Dispatchers.Main) {
            assertEquals("rain", controller.currentMediaItem?.mediaId)
            assertEquals(1, controller.mediaItemCount)
            assertEquals(Player.REPEAT_MODE_ONE, controller.repeatMode)
        }

        // Switching replaces the single item so two sounds cannot overlap.
        val ocean = mediaItem("ocean", "Ocean waves", R.raw.sleep_ocean)
        withContext(Dispatchers.Main) {
            controller.setMediaItem(ocean)
            controller.prepare()
            controller.play()
        }
        awaitCondition { controller.currentMediaItem?.mediaId == "ocean" && controller.isPlaying }
        withContext(Dispatchers.Main) {
            assertEquals(1, controller.mediaItemCount)
        }

        // Start a 1-minute sleep timer and extend by +15 minutes.
        withContext(Dispatchers.Main) {
            controller.sendCustomCommand(
                SessionCommand(SessionKeys.CMD_SLEEP, Bundle.EMPTY),
                Bundle().apply { putInt(SessionKeys.ARG_MINUTES, 1) },
            ).await()
        }
        awaitCondition { controller.sessionExtras.getLong(SessionKeys.EXTRA_SLEEP_ENDS_AT, 0L) > 0L }
        val firstEndsAt = withContext(Dispatchers.Main) {
            controller.sessionExtras.getLong(SessionKeys.EXTRA_SLEEP_ENDS_AT, 0L)
        }

        withContext(Dispatchers.Main) {
            controller.sendCustomCommand(
                SessionCommand(SessionKeys.CMD_SLEEP_ADD, Bundle.EMPTY),
                Bundle().apply { putInt(SessionKeys.ARG_MINUTES, 15) },
            ).await()
        }
        awaitCondition { controller.sessionExtras.getLong(SessionKeys.EXTRA_SLEEP_ENDS_AT, 0L) > firstEndsAt }
        val extendedEndsAt = withContext(Dispatchers.Main) {
            controller.sessionExtras.getLong(SessionKeys.EXTRA_SLEEP_ENDS_AT, 0L)
        }
        assertTrue(extendedEndsAt - firstEndsAt >= 14 * 60_000L)

        // Cancel timer without stopping playback.
        withContext(Dispatchers.Main) {
            controller.sendCustomCommand(
                SessionCommand(SessionKeys.CMD_SLEEP, Bundle.EMPTY),
                Bundle().apply { putInt(SessionKeys.ARG_MINUTES, 0) },
            ).await()
        }
        awaitCondition { controller.sessionExtras.getLong(SessionKeys.EXTRA_SLEEP_ENDS_AT, 0L) == 0L }
        withContext(Dispatchers.Main) {
            assertTrue(controller.isPlaying)
        }

        // Stop playback.
        withContext(Dispatchers.Main) {
            controller.stop()
            controller.clearMediaItems()
        }
        awaitCondition { !controller.isPlaying }
        withContext(Dispatchers.Main) {
            assertFalse(controller.isPlaying)
        }
    }

    @Test
    fun stopDismissesNotification() = withController { controller ->
        withContext(Dispatchers.Main) {
            controller.setMediaItem(mediaItem("rain", "Rain", R.raw.sleep_rain))
            controller.prepare()
            controller.play()
        }
        awaitCondition { controller.isPlaying }
        awaitCondition { sleepNotificationShown() }

        withContext(Dispatchers.Main) {
            controller.stop()
            controller.clearMediaItems()
        }
        awaitCondition { !sleepNotificationShown() }
    }

    /** Real-time expiry of a 1-minute timer: playback stops, items clear, notification goes. */
    @Test
    fun sleepTimerExpiryStopsPlaybackAndDismissesNotification() = withController { controller ->
        withContext(Dispatchers.Main) {
            controller.setMediaItem(mediaItem("white-noise", "White noise", R.raw.sleep_white_noise))
            controller.prepare()
            controller.play()
            controller.sendCustomCommand(
                SessionCommand(SessionKeys.CMD_SLEEP, Bundle.EMPTY),
                Bundle().apply { putInt(SessionKeys.ARG_MINUTES, 1) },
            ).await()
        }
        awaitCondition { controller.isPlaying }
        awaitCondition { sleepNotificationShown() }

        awaitCondition(timeoutMs = 80_000L) {
            controller.mediaItemCount == 0 && controller.playbackState == Player.STATE_IDLE
        }
        withContext(Dispatchers.Main) {
            assertFalse(controller.isPlaying)
            assertEquals(0L, controller.sessionExtras.getLong(SessionKeys.EXTRA_SLEEP_ENDS_AT, -1L))
        }
        awaitCondition { !sleepNotificationShown() }
    }

    /** Opt-in host capture, using deterministic fixtures from tools/probe_sleep_output.py. */
    @Test
    fun renderLoopDiagnostic() = withController { controller ->
        val mode = InstrumentationRegistry.getArguments().getString("sleepDiagnostic")
        org.junit.Assume.assumeTrue("Run via the host capture script", mode != null)
        require(mode in setOf("reference", "wav", "opus", "opus-aligned"))
        val extension = if (mode == "opus" || mode == "opus-aligned") "ogg" else "wav"
        val fixture = context.cacheDir.resolve("sleep-diagnostic.$extension")
        assertTrue("Diagnostic fixture was not staged by the host", fixture.isFile)
        try {
            withContext(Dispatchers.Main) {
                controller.repeatMode = if (mode == "reference") Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
                controller.setMediaItem(MediaItem.fromUri(Uri.fromFile(fixture)))
                controller.prepare()
                controller.play()
            }
            awaitCondition { controller.isPlaying }
            delay(35_000L)
            withContext(Dispatchers.Main) { assertTrue(controller.isPlaying) }
        } finally {
            withContext(Dispatchers.Main) {
                controller.stop()
                controller.repeatMode = Player.REPEAT_MODE_ONE
            }
        }
    }

    private fun sleepNotificationShown(): Boolean =
        context.getSystemService(android.app.NotificationManager::class.java)
            .activeNotifications.any { it.id == SleepSoundService.NOTIFICATION_ID }

    private fun mediaItem(id: String, title: String, resId: Int): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setUri("android.resource://${context.packageName}/$resId".toUri())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist("Nipper FM Sleep")
                    .build(),
            )
            .build()

    private fun withController(block: suspend (MediaController) -> Unit) = runBlocking {
        val controller = withContext(Dispatchers.Main) {
            MediaController.Builder(context, token).buildAsync().await()
        }
        try {
            block(controller)
        } finally {
            withContext(Dispatchers.Main) {
                controller.stop()
                controller.clearMediaItems()
                controller.release()
            }
        }
    }

    private suspend fun awaitCondition(timeoutMs: Long = 10_000L, predicate: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!withContext(Dispatchers.Main) { predicate() }) {
                delay(100)
            }
        }
    }
}
