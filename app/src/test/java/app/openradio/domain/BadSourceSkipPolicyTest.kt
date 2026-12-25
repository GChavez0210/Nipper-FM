package app.openradio.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BadSourceSkipPolicyTest {

    private fun baseContext(
        isCarSession: Boolean = true,
        autoSkipEnabled: Boolean = true,
        isPodcast: Boolean = false,
        isCastingRemote: Boolean = false,
        isDeviceOnline: Boolean = true,
        hasStartedPlaying: Boolean = false,
        failureKind: FailureKind = FailureKind.StaleUrl,
    ) = BadSourceContext(
        isCarSession = isCarSession,
        autoSkipEnabled = autoSkipEnabled,
        isPodcast = isPodcast,
        isCastingRemote = isCastingRemote,
        isDeviceOnline = isDeviceOnline,
        hasStartedPlaying = hasStartedPlaying,
        failureKind = failureKind,
    )

    @Test
    fun shouldAutoSkipRequiresOnlineNewlyTunedCarRadioStation() {
        assertTrue(BadSourceSkipPolicy.shouldAutoSkip(baseContext(failureKind = FailureKind.StaleUrl)))
        assertTrue(BadSourceSkipPolicy.shouldAutoSkip(baseContext(failureKind = FailureKind.Other)))
        assertTrue(BadSourceSkipPolicy.shouldAutoSkip(baseContext(failureKind = FailureKind.Network)))

        assertFalse(BadSourceSkipPolicy.shouldAutoSkip(baseContext(isCarSession = false)))
        assertFalse(BadSourceSkipPolicy.shouldAutoSkip(baseContext(autoSkipEnabled = false)))
        assertFalse(BadSourceSkipPolicy.shouldAutoSkip(baseContext(isPodcast = true)))
        assertFalse(BadSourceSkipPolicy.shouldAutoSkip(baseContext(isCastingRemote = true)))
        assertFalse(BadSourceSkipPolicy.shouldAutoSkip(baseContext(isDeviceOnline = false)))
        assertFalse(BadSourceSkipPolicy.shouldAutoSkip(baseContext(hasStartedPlaying = true)))
        assertFalse(BadSourceSkipPolicy.shouldAutoSkip(baseContext(failureKind = FailureKind.BehindLive)))
    }

    @Test
    fun skipsForwardInPreferredDirectionAndAvoidsAlreadyFailedStations() {
        val queue = listOf("s0", "s1", "s2", "s3")
        val firstTarget = BadSourceSkipPolicy.nextTarget(
            queueIds = queue,
            currentIndex = 1,
            preferredDirection = 1,
            failedIds = setOf("s1"),
            skipsSoFar = 0,
            lastWorkingMediaId = null,
        )
        assertEquals(BadSourceSkipTarget.QueueIndex(2, nextDirection = 1), firstTarget)

        val secondTarget = BadSourceSkipPolicy.nextTarget(
            queueIds = queue,
            currentIndex = 2,
            preferredDirection = 1,
            failedIds = setOf("s1", "s2"),
            skipsSoFar = 1,
            lastWorkingMediaId = null,
        )
        assertEquals(BadSourceSkipTarget.QueueIndex(3, nextDirection = 1), secondTarget)
    }

    @Test
    fun respectsBackwardDirectionWhenSkippingPrevious() {
        val queue = listOf("s0", "s1", "s2")
        val target = BadSourceSkipPolicy.nextTarget(
            queueIds = queue,
            currentIndex = 1,
            preferredDirection = -1,
            failedIds = setOf("s1"),
            skipsSoFar = 0,
            lastWorkingMediaId = "s2",
        )
        assertEquals(BadSourceSkipTarget.QueueIndex(0, nextDirection = -1), target)
    }

    @Test
    fun reversesDirectionAtQueueBoundary() {
        val queue = listOf("s0", "s1")
        // Hit a broken station at the end of the queue: fall back to s0.
        val atEnd = BadSourceSkipPolicy.nextTarget(
            queueIds = queue,
            currentIndex = 1,
            preferredDirection = 1,
            failedIds = setOf("s1"),
            skipsSoFar = 0,
            lastWorkingMediaId = null,
        )
        assertEquals(BadSourceSkipTarget.QueueIndex(0, nextDirection = -1), atEnd)

        // Hit a broken station at the start of the queue while moving backward: try s1.
        val atStart = BadSourceSkipPolicy.nextTarget(
            queueIds = queue,
            currentIndex = 0,
            preferredDirection = -1,
            failedIds = setOf("s0"),
            skipsSoFar = 0,
            lastWorkingMediaId = null,
        )
        assertEquals(BadSourceSkipTarget.QueueIndex(1, nextDirection = 1), atStart)
    }

    @Test
    fun capsConsecutiveSkipsAndReturnsToLastWorkingStation() {
        val queue = listOf("b0", "b1", "b2", "b3", "b4", "b5", "g6")
        val target = BadSourceSkipPolicy.nextTarget(
            queueIds = queue,
            currentIndex = 5,
            preferredDirection = 1,
            failedIds = setOf("b0", "b1", "b2", "b3", "b4", "b5"),
            skipsSoFar = BadSourceSkipPolicy.MAX_AUTO_SKIPS,
            lastWorkingMediaId = "fav-working",
        )
        assertEquals(BadSourceSkipTarget.ReturnToLastWorking, target)
    }

    @Test
    fun singleItemBrokenQueueReturnsToLastWorkingOrGivesUp() {
        val withFallback = BadSourceSkipPolicy.nextTarget(
            queueIds = listOf("bad"),
            currentIndex = 0,
            preferredDirection = 1,
            failedIds = setOf("bad"),
            skipsSoFar = 0,
            lastWorkingMediaId = "working",
        )
        assertEquals(BadSourceSkipTarget.ReturnToLastWorking, withFallback)

        val noFallback = BadSourceSkipPolicy.nextTarget(
            queueIds = listOf("bad"),
            currentIndex = 0,
            preferredDirection = 1,
            failedIds = setOf("bad"),
            skipsSoFar = 0,
            lastWorkingMediaId = null,
        )
        assertEquals(BadSourceSkipTarget.GiveUp, noFallback)

        val fallbackAlreadyFailed = BadSourceSkipPolicy.nextTarget(
            queueIds = listOf("bad"),
            currentIndex = 0,
            preferredDirection = 1,
            failedIds = setOf("bad", "working"),
            skipsSoFar = 0,
            lastWorkingMediaId = "working",
        )
        assertEquals(BadSourceSkipTarget.GiveUp, fallbackAlreadyFailed)
    }
}
