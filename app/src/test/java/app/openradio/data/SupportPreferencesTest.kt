package app.openradio.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.openradio.domain.SupportPromptPolicy
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SupportPreferencesTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private val firstOpen = 1_000L
    private val eligibleAt = firstOpen + SupportPromptPolicy.firstDelayMillis

    @Test fun showingClaimsCooldownBeforeAnActionIsTaken() = runBlocking {
        withRepository(temporaryFolder.newFile("support.preferences_pb")) {
            recordInitialOpens()
            assertTrue(recordSupportOpen(eligibleAt, allowPrompt = true))
            assertFalse(recordSupportOpen(eligibleAt, allowPrompt = true))
        }
    }

    @Test fun ineligibleStartupDoesNotConsumeTheReminder() = runBlocking {
        withRepository(temporaryFolder.newFile("support.preferences_pb")) {
            recordInitialOpens()
            assertFalse(recordSupportOpen(eligibleAt, allowPrompt = false))
            assertTrue(recordSupportOpen(eligibleAt, allowPrompt = true))
        }
    }

    @Test fun maybeLaterRestartsTheFullInterval() = runBlocking {
        withRepository(temporaryFolder.newFile("support.preferences_pb")) {
            recordInitialOpens()
            assertTrue(recordSupportOpen(eligibleAt, allowPrompt = true))
            val dismissedAt = eligibleAt + 5_000
            finishSupportPrompt(dismissedAt, disabled = false)
            val next = dismissedAt + SupportPromptPolicy.intervalMillis
            assertFalse(recordSupportOpen(next - 1, allowPrompt = true))
            assertTrue(recordSupportOpen(next, allowPrompt = true))
        }
    }

    @Test fun disabledSurvivesReopeningDataStoreAndResetsWithFreshStorage() = runBlocking {
        val file = temporaryFolder.newFile("support.preferences_pb")
        withRepository(file) {
            recordInitialOpens()
            assertTrue(recordSupportOpen(eligibleAt, allowPrompt = true))
            finishSupportPrompt(eligibleAt, disabled = true)
        }
        withRepository(file) {
            assertFalse(recordSupportOpen(eligibleAt + SupportPromptPolicy.intervalMillis, allowPrompt = true))
        }
        withRepository(temporaryFolder.newFile("fresh.preferences_pb")) {
            recordInitialOpens()
            assertTrue(recordSupportOpen(eligibleAt, allowPrompt = true))
        }
    }

    private suspend fun PreferencesRepository.recordInitialOpens() {
        repeat(SupportPromptPolicy.MIN_OPENS - 1) {
            assertFalse(recordSupportOpen(firstOpen, allowPrompt = true))
        }
    }

    private suspend fun withRepository(file: File, block: suspend PreferencesRepository.() -> Unit) {
        val job = Job()
        val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
        try {
            PreferencesRepository(store).block()
        } finally {
            job.cancelAndJoin()
        }
    }
}
