package app.openradio.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exercises [OutputCapabilities] across Cast connect / disconnect transitions, mirroring how
 * `PlaybackConnection` rebuilds capabilities from session extras on every player event.
 */
class OutputCapabilitiesTest {

    private data class Phone(
        val equalizer: Boolean,
        val spectrum: Boolean,
        val volumeTrim: Boolean,
        val timeShift: Boolean,
        val sleepFade: Boolean,
    )

    private fun OutputCapabilities.phone() = Phone(
        equalizer = canUseEqualizer,
        spectrum = canUseSpectrum,
        volumeTrim = canUseVolumeTrim,
        timeShift = canTimeShiftLive,
        sleepFade = supportsSleepFadeOut,
    )

    private val allOn = Phone(true, true, true, true, true)
    private val allOff = Phone(false, false, false, false, false)

    @Test
    fun liveRadioLocalToRemoteToLocal() {
        val local = OutputCapabilities(isCastingRemote = false, isPodcast = false, timeShiftActive = true)
        assertEquals(allOn, local.phone())

        val connected = local.copy(isCastingRemote = true)
        assertEquals(allOff, connected.phone())

        val disconnected = connected.copy(isCastingRemote = false)
        assertEquals(allOn, disconnected.phone())
        assertEquals(local, disconnected)
    }

    @Test
    fun seekableLiveWindowRestoresRewindAfterDisconnect() {
        val local = OutputCapabilities(seekableLive = true)
        assertTrue(local.canTimeShiftLive)
        assertFalse(local.copy(isCastingRemote = true).canTimeShiftLive)
        assertTrue(local.copy(isCastingRemote = true).copy(isCastingRemote = false).canTimeShiftLive)
    }

    @Test
    fun podcastTransitionsOnlyAffectAudioControls() {
        val local = OutputCapabilities(isPodcast = true)
        assertEquals(allOn.copy(timeShift = false), local.phone())

        val remote = local.copy(isCastingRemote = true)
        assertEquals(allOff, remote.phone())

        assertEquals(allOn.copy(timeShift = false), remote.copy(isCastingRemote = false).phone())
    }

    @Test
    fun noBufferMeansNoRewindEvenLocally() {
        val local = OutputCapabilities()
        assertFalse(local.canTimeShiftLive)
        assertTrue(local.canUseEqualizer)
        assertTrue(local.canUseSpectrum)
        assertTrue(local.canUseVolumeTrim)
    }

    @Test
    fun rapidReconnectsAreStateless() {
        var caps = OutputCapabilities(timeShiftActive = true)
        repeat(5) { i ->
            caps = caps.copy(isCastingRemote = i % 2 == 0)
            assertEquals(if (i % 2 == 0) allOff else allOn, caps.phone())
        }
    }

    @Test
    fun defaultsToPhoneAudioBeforeAnyCastSession() {
        val initial = OutputCapabilities()
        assertFalse(initial.isCastingRemote)
        assertTrue(initial.canUseEqualizer && initial.canUseSpectrum && initial.canUseVolumeTrim && initial.supportsSleepFadeOut)
    }
}
