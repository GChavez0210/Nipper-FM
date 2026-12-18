package app.openradio.playback

import app.openradio.domain.SleepTimer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SleepVolumeMixerTest {

    @Test
    fun fadeInAndTimerFadeComposeIndependently() {
        val emitted = mutableListOf<Float>()
        val mixer = SleepVolumeMixer { emitted += it }

        mixer.setFadeIn(0f)
        assertEquals(0f, emitted.last(), 0.0001f)

        mixer.setFadeIn(0.5f)
        assertEquals(0.5f, emitted.last(), 0.0001f)

        // Updating or cancelling the timer must not alter fadeInVolume.
        mixer.setTimerFade(0.4f)
        assertEquals(0.5f, mixer.fadeInVolume, 0.0001f)
        assertEquals(0.2f, emitted.last(), 0.0001f)

        mixer.setTimerFade(1f)
        assertEquals(0.5f, mixer.fadeInVolume, 0.0001f)
        assertEquals(0.5f, emitted.last(), 0.0001f)
    }

    @Test
    fun fadeInRestartsOnlyForNewSoundOrSeekWhilePlaying() {
        assertTrue(fadesInOnMediaItemTransition(true, androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED))
        assertTrue(fadesInOnMediaItemTransition(true, androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_SEEK))
        // REPEAT_MODE_ONE reports every loop wrap as REPEAT; it must not dip the volume.
        assertFalse(fadesInOnMediaItemTransition(true, androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT))
        assertFalse(fadesInOnMediaItemTransition(true, androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_AUTO))
        // Paused: the fade starts from onPlayWhenReadyChanged instead.
        assertFalse(fadesInOnMediaItemTransition(false, androidx.media3.common.Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED))
    }

    @Test
    fun sleepTimerFadesOutAndExpiresThroughMixer() {
        val dispatcher = StandardTestDispatcher()
        val scope = TestScope(dispatcher)
        var now = 1_000_000L
        var expired = false
        var lastEndsAt: Long? = null
        var currentVolume = 1f
        val mixer = SleepVolumeMixer { currentVolume = it }

        val timer = SleepTimer(
            scope = scope,
            clock = { now },
            onExpired = { expired = true },
            onChanged = { lastEndsAt = it },
            onFadeVolume = { mixer.setTimerFade(it) },
            fadeDurationMs = 10_000L,
            tickMs = 1_000L,
        )

        timer.start(1)
        scope.runCurrent()
        assertEquals(1_060_000L, lastEndsAt)
        assertEquals(1f, currentVolume, 0.0001f)
        assertFalse(expired)

        // Advance into the final 10 seconds (5 s remaining).
        now += 55_000L
        scope.advanceTimeBy(55_000L)
        scope.runCurrent()
        assertTrue("Expected fade-out volume < 1f, got $currentVolume", currentVolume < 1f)
        assertFalse(expired)

        // Extending by +15 min resets timer fade back to 1f.
        timer.addMinutes(15)
        scope.runCurrent()
        assertEquals(1_060_000L + 15 * 60_000L, lastEndsAt)
        assertEquals(1f, currentVolume, 0.0001f)

        // Advance past expiry.
        now = 1_060_000L + 15 * 60_000L + 1_000L
        scope.advanceTimeBy(16 * 60_000L)
        scope.runCurrent()
        assertTrue(expired)
        assertEquals(null, lastEndsAt)
        assertEquals(1f, currentVolume, 0.0001f)
    }
}
