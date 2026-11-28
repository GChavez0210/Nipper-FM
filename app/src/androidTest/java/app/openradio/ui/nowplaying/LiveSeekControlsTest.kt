package app.openradio.ui.nowplaying

import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.test.platform.app.InstrumentationRegistry
import app.openradio.playback.LivePosition
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveSeekControlsTest {
    @Test
    fun growingBufferDoesNotCancelDragOrLeaveTheTimelineAtTheDragPreview() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        automation.executeShellCommand("input keyevent KEYCODE_WAKEUP").close()
        automation.executeShellCommand("wm dismiss-keyguard").close()
        automation.executeShellCommand("cmd statusbar collapse").close()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, ComponentActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as ComponentActivity
        val position = mutableStateOf(LivePosition(30_000, 30_000, fromDeviceBuffer = true))
        val seeks = mutableListOf<Float>()
        fun waitForNode(label: String, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
            val deadline = SystemClock.uptimeMillis() + 5_000
            while (SystemClock.uptimeMillis() < deadline) {
                findNode(automation.rootInActiveWindow, matches)?.let { return it }
                SystemClock.sleep(25)
            }
            error("Expected $label in ${automation.rootInActiveWindow?.packageName}")
        }

        try {
            instrumentation.runOnMainSync {
                if (Build.VERSION.SDK_INT >= 27) {
                    activity.setShowWhenLocked(true)
                    activity.setTurnScreenOn(true)
                }
                activity.setContent {
                    Box(Modifier.safeDrawingPadding()) {
                        LiveSeekControls(position.value, showBuildingBuffer = false) { seeks.add(it) }
                    }
                }
            }
            automation.executeShellCommand("wm dismiss-keyguard").close()
            val timeline = waitForNode("rewind timeline") { it.contentDescription?.toString() == "Live rewind timeline" }
            val bounds = Rect().also(timeline::getBoundsInScreen)
            val downTime = SystemClock.uptimeMillis()
            fun sendTouch(action: Int, fraction: Float) {
                val event = MotionEvent.obtain(
                    downTime,
                    SystemClock.uptimeMillis(),
                    action,
                    bounds.left + bounds.width() * fraction,
                    bounds.exactCenterY(),
                    0,
                )
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                try {
                    instrumentation.runOnMainSync {
                        val windowLocation = IntArray(2)
                        activity.window.decorView.getLocationOnScreen(windowLocation)
                        event.offsetLocation(-windowLocation[0].toFloat(), -windowLocation[1].toFloat())
                        activity.dispatchTouchEvent(event)
                    }
                } finally {
                    event.recycle()
                }
            }

            sendTouch(MotionEvent.ACTION_DOWN, 0.5f)
            sendTouch(MotionEvent.ACTION_MOVE, 0.375f)
            waitForNode("drag preview") { it.text?.startsWith("-") == true }
            instrumentation.runOnMainSync {
                position.value = position.value.copy(positionMs = 31_000, windowMs = 31_000)
            }
            waitForNode("updated buffer") { it.text?.toString() == "Buffered 0:31" }
            sendTouch(MotionEvent.ACTION_MOVE, 0.25f)
            sendTouch(MotionEvent.ACTION_UP, 0.25f)
            waitForNode("settled live label") { it.text?.toString() == "Live" }
            instrumentation.runOnMainSync {
                assertEquals(1, seeks.size)
                assertEquals(0.25f, seeks.single(), 0.02f)
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    private fun findNode(
        node: AccessibilityNodeInfo?,
        matches: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        if (node == null || matches(node)) return node
        for (index in 0 until node.childCount) {
            findNode(node.getChild(index), matches)?.let { return it }
        }
        return null
    }
}
