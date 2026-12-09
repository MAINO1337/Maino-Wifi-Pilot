package za.co.wifipilot.ai

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PortalRecorderEmulatorTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun enableRecorderService() {
        instrumentation.uiAutomation.executeShellCommand(
            "settings put secure enabled_accessibility_services za.co.wifipilot.ai/.PortalAccessibilityService; settings put secure accessibility_enabled 1"
        ).use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { stream -> stream.readBytes() } }
        Thread.sleep(2_000)
    }

    private fun findNode(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString() == label || node.contentDescription?.toString() == label) {
            return AccessibilityNodeInfo.obtain(node)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findNode(child, label)
            child.recycle()
            if (found != null) return found
        }
        return null
    }

    private fun fingerEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        x: Float,
        y: Float
    ): android.view.MotionEvent {
        val properties = android.view.MotionEvent.PointerProperties().apply {
            id = 0
            toolType = android.view.MotionEvent.TOOL_TYPE_FINGER
        }
        val coordinates = android.view.MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            pressure = 1f
            size = 1f
        }
        return android.view.MotionEvent.obtain(
            downTime, eventTime, action, 1,
            arrayOf(properties), arrayOf(coordinates),
            0, 0, 1f, 1f, 0, 0,
            android.view.InputDevice.SOURCE_TOUCHSCREEN, 0
        )
    }

    private fun tapView(view: android.view.View) {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val x = location[0] + view.width / 2f
        val y = location[1] + view.height / 2f
        val downTime = android.os.SystemClock.uptimeMillis()
        val down = fingerEvent(downTime, downTime, android.view.MotionEvent.ACTION_DOWN, x, y)
        val up = fingerEvent(downTime, downTime + 80L, android.view.MotionEvent.ACTION_UP, x, y)
        try {
            assertTrue("Emulator rejected touch DOWN injection", instrumentation.uiAutomation.injectInputEvent(down, true))
            assertTrue("Emulator rejected touch UP injection", instrumentation.uiAutomation.injectInputEvent(up, true))
        } finally {
            down.recycle()
            up.recycle()
        }
    }

    private fun clickVisible(label: String): Boolean {
        val windows = instrumentation.uiAutomation.windows
        for (window in windows) {
            val root = window.root ?: continue
            try {
                val match = findNode(root, label)
                if (match != null) {
                    try {
                        var target: AccessibilityNodeInfo = match
                        var clicked = false
                        for (depth in 0..5) {
                            if (target.isClickable && target.isEnabled) {
                                clicked = target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                                break
                            }
                            val parent = target.parent ?: break
                            if (target !== match) target.recycle()
                            target = parent
                        }
                        if (target !== match) target.recycle()
                        if (clicked) return true
                    } finally { match.recycle() }
                }
            } finally { root.recycle() }
        }
        return false
    }

    @Test fun actualAccessibilityRecorderCapturesTapsAndSwipes() {
        val context = instrumentation.targetContext
        instrumentation.uiAutomation.executeShellCommand(
            "pm grant za.co.wifipilot.ai android.permission.ACCESS_FINE_LOCATION; pm grant za.co.wifipilot.ai android.permission.ACCESS_COARSE_LOCATION"
        ).use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { stream -> stream.readBytes() } }
        enableRecorderService()

        val store = PortalWorkflowStore(context)
        assumeTrue("This emulator image does not expose a current Wi-Fi SSID; profile binding must be validated on a real device.",
            store.bindProfileToCurrentWifi(context))
        store.recordingArmed = true
        store.recordingActive = false
        store.recordingPaused = false
        context.sendBroadcast(Intent(PortalAccessibilityService.ACTION_REFRESH_RECORDER).setPackage(context.packageName))
        Thread.sleep(1_500)

        ActivityScenario.launch(PortalSimulationActivity::class.java).use { scenario ->
            Thread.sleep(1_000)
            assertTrue("Floating recorder Start Recording button was not exposed", clickVisible("Start Recording"))
            Thread.sleep(500)
            fun clickPortalButton(label: String) {
                scenario.onActivity { activity ->
                    val node = activity.window.decorView
                    fun find(view: android.view.View): android.widget.Button? {
                        if (view is android.widget.Button && view.text?.toString() == label) return view
                        if (view is android.view.ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i))?.let { return it }
                        return null
                    }
                    tapView(find(node) ?: throw AssertionError("Missing portal control: $label"))
                }
                Thread.sleep(350)
            }
            clickPortalButton("CONTINUE")
            clickPortalButton("I'm just visiting")
            clickPortalButton("CONTINUE")

            // A real one-finger swipe must be saved as a gesture path, not flattened into a click.
            val metrics = context.resources.displayMetrics
            val downTime = android.os.SystemClock.uptimeMillis()
            val xStart = metrics.widthPixels * 0.82f
            val xEnd = metrics.widthPixels * 0.18f
            val y = metrics.heightPixels * 0.52f
            val down = fingerEvent(downTime, downTime, android.view.MotionEvent.ACTION_DOWN, xStart, y)
            val move1 = fingerEvent(downTime, downTime + 100L, android.view.MotionEvent.ACTION_MOVE, metrics.widthPixels * 0.62f, y)
            val move2 = fingerEvent(downTime, downTime + 220L, android.view.MotionEvent.ACTION_MOVE, metrics.widthPixels * 0.38f, y)
            val up = fingerEvent(downTime, downTime + 360L, android.view.MotionEvent.ACTION_UP, xEnd, y)
            try {
                assertTrue(instrumentation.uiAutomation.injectInputEvent(down, true))
                assertTrue(instrumentation.uiAutomation.injectInputEvent(move1, true))
                assertTrue(instrumentation.uiAutomation.injectInputEvent(move2, true))
                assertTrue(instrumentation.uiAutomation.injectInputEvent(up, true))
            } finally {
                down.recycle(); move1.recycle(); move2.recycle(); up.recycle()
            }
            Thread.sleep(450)
            Thread.sleep(5_700)
            clickPortalButton("CONTINUE")
            Thread.sleep(1_000)
            val saved = store.loadSteps()
            assertTrue("Recorder did not persist portal interactions", saved.size >= 4)
            assertTrue("Recorder did not preserve the swipe as a gesture action", saved.any { it.actionType == "SWIPE" })
        }
        context.sendBroadcast(Intent(PortalAccessibilityService.ACTION_STOP_RECORDER).setPackage(context.packageName))
    }
}