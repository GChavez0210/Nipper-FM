package app.openradio.domain

import app.openradio.domain.SupportPromptPolicy.MIN_OPENS
import app.openradio.domain.SupportPromptPolicy.firstDelayMillis
import app.openradio.domain.SupportPromptPolicy.intervalMillis
import app.openradio.domain.SupportPromptPolicy.shouldShow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportPromptPolicyTest {
    private val firstOpen = 1_000L
    private val earliest = firstOpen + firstDelayMillis

    @Test fun firstLaunchCannotShow() {
        assertFalse(shouldShow(earliest, null, MIN_OPENS, null, false))
    }

    @Test fun waitsSevenDays() {
        assertFalse(shouldShow(earliest - 1, firstOpen, MIN_OPENS, null, false))
    }

    @Test fun waitsForEnoughOpens() {
        assertFalse(shouldShow(earliest, firstOpen, MIN_OPENS - 1, null, false))
    }

    @Test fun eligibleAtFirstDelayBoundary() {
        assertTrue(shouldShow(earliest, firstOpen, MIN_OPENS, null, false))
    }

    @Test fun waitsThirtyDaysSinceLastPrompt() {
        assertFalse(shouldShow(earliest + intervalMillis - 1, firstOpen, MIN_OPENS, earliest, false))
    }

    @Test fun eligibleAtIntervalBoundary() {
        assertTrue(shouldShow(earliest + intervalMillis, firstOpen, MIN_OPENS, earliest, false))
    }

    @Test fun disabledEvenAfterCooldownExpires() {
        assertFalse(shouldShow(earliest + intervalMillis, firstOpen, MIN_OPENS, earliest, true))
    }
}
