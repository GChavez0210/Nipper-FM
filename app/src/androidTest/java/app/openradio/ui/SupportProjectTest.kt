package app.openradio.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.browser.customtabs.CustomTabsIntent
import androidx.test.platform.app.InstrumentationRegistry
import app.openradio.R
import app.openradio.ui.theme.AppearancePrefs
import app.openradio.ui.theme.NipperFmTheme
import app.openradio.ui.theme.ThemeMode
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportProjectTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val provider = "com.example.browser"
    private val url = "https://buymeacoffee.com/gchavez0210"

    @Test fun launchesCustomTabWhenProviderIsAvailable() {
        val context = RecordingContext(instrumentation.targetContext)
        openSupportPage(context, provider)
        val intent = context.launches.single()
        assertEquals(provider, intent.`package`)
        assertEquals(url, intent.dataString)
        assertTrue(intent.hasExtra(CustomTabsIntent.EXTRA_SESSION))
    }

    @Test fun launchesDefaultBrowserWhenCustomTabsAreUnavailable() {
        val context = RecordingContext(instrumentation.targetContext)
        openSupportPage(context, provider = null)
        assertBrowserIntent(context.launches.single())
    }

    @Test fun fallsBackIfCustomTabLaunchFails() {
        val context = RecordingContext(instrumentation.targetContext) { it.`package` != null }
        openSupportPage(context, provider)
        assertEquals(2, context.launches.size)
        assertBrowserIntent(context.launches.last())
    }

    @Test fun handlesMissingBrowserWithoutCrashing() {
        val context = RecordingContext(instrumentation.targetContext) { true }
        instrumentation.runOnMainSync { openSupportPage(context, provider = null) }
        assertBrowserIntent(context.launches.single())
    }

    @Test fun dialogExposesAccessibleActionsInLightMode() = verifyDialog(ThemeMode.Light)

    @Test fun dialogExposesAccessibleActionsInDarkMode() = verifyDialog(ThemeMode.Dark)

    private fun verifyDialog(theme: ThemeMode) {
        val automation = instrumentation.uiAutomation
        automation.executeShellCommand("input keyevent KEYCODE_WAKEUP").use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
        }
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, ComponentActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as ComponentActivity
        val optedOut = AtomicBoolean()
        try {
            instrumentation.runOnMainSync {
                if (android.os.Build.VERSION.SDK_INT >= 27) {
                    activity.setShowWhenLocked(true)
                    activity.setTurnScreenOn(true)
                }
                activity.setContent {
                    NipperFmTheme(AppearancePrefs(themeMode = theme)) {
                        SupportPrompt(
                            saving = false,
                            onSupport = {},
                            onLater = {},
                            onDisable = { optedOut.set(true) },
                        )
                    }
                }
            }
            waitForText(activity.getString(R.string.support_prompt_title))
            val minimumHeight = (48 * activity.resources.displayMetrics.density).roundToInt()
            val actions = listOf(
                R.string.support_project,
                R.string.support_maybe_later,
                R.string.support_dont_ask_again,
            )
            for (action in actions) {
                val button = waitForText(activity.getString(action), clickable = true)
                val bounds = Rect().also(button::getBoundsInScreen)
                assertTrue("Expected a 48 dp touch target for ${button.text}", bounds.height() >= minimumHeight)
            }
            val disable = waitForText(activity.getString(R.string.support_dont_ask_again), clickable = true)
            assertTrue(disable.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            instrumentation.waitForIdleSync()
            assertTrue(optedOut.get())
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    private fun waitForText(label: String, clickable: Boolean = false): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < deadline) {
            findText(instrumentation.uiAutomation.rootInActiveWindow, label, clickable)?.let { return it }
            SystemClock.sleep(25)
        }
        error("Expected accessibility node for $label")
    }

    private fun findText(
        node: AccessibilityNodeInfo?,
        label: String,
        clickable: Boolean,
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString() == label) {
            return if (clickable) generateSequence(node) { it.parent }.firstOrNull { it.isClickable }
            else node
        }
        for (index in 0 until node.childCount) {
            findText(node.getChild(index), label, clickable)?.let { return it }
        }
        return null
    }

    private fun assertBrowserIntent(intent: Intent) {
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(url, intent.dataString)
        assertNull(intent.`package`)
        assertFalse(intent.hasExtra(CustomTabsIntent.EXTRA_SESSION))
    }

    private class RecordingContext(
        context: Context,
        private val reject: (Intent) -> Boolean = { false },
    ) : ContextWrapper(context) {
        val launches = mutableListOf<Intent>()

        override fun startActivity(intent: Intent) = record(intent)

        override fun startActivity(intent: Intent, options: Bundle?) = record(intent)

        private fun record(intent: Intent) {
            launches.add(Intent(intent))
            if (reject(intent)) throw ActivityNotFoundException()
        }
    }
}
