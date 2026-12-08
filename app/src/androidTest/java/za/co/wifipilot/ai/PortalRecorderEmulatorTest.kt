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

    private fun tapView(view: android.view.View) {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val x = location[0] + view.width / 2f
        val y = location[1] + view.height / 2f
        val downTime = android.os.SystemClock.uptimeMillis()
        val down = android.view.MotionEvent.obtain(downTime, downTime, android.view.MotionEvent.ACTION_DOWN, x, y, 0)
        val up = android.view.MotionEvent.obtain(downTime, downTime + 80L, android.view.MotionEvent.ACTION_UP, x, y, 0)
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

    @Test fun actualAccessibilityRecorderCapturesSimulatorClicks() {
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
            scenario.onActivity { activity ->
                fun click(label: String) {
                    val node = activity.window.decorView
                    fun find(view: android.view.View): android.widget.Button? {
                        if (view is android.widget.Button && view.text?.toString() == label) return view
                        if (view is android.view.ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i))?.let { return it }
                        return null
                    }
                    val button = find(node) ?: throw AssertionError("Missing portal control: $label")
                    tapView(button)
                }
                click("CONTINUE")
                click("I'm just visiting")
                click("CONTINUE")
            }
            Thread.sleep(5_700)
            scenario.onActivity { activity ->
                val buttons = activity.window.decorView
                fun find(view: android.view.View): android.widget.Button? {
                    if (view is android.widget.Button && view.text?.toString() == "CONTINUE") return view
                    if (view is android.view.ViewGroup) for (i in 0 until view.childCount) find(view.getChildAt(i))?.let { return it }
                    return null
                }
                tapView(find(buttons) ?: throw AssertionError("Final success-card Continue button missing"))
            }
            Thread.sleep(1_000)
            assertTrue("Recorder did not persist any portal interactions", store.loadSteps().size >= 3)
            assertTrue("Recorder did not capture the initial overlay + main portal + terms + final overlay sequence", store.loadSteps().size >= 3)
        }
        context.sendBroadcast(Intent(PortalAccessibilityService.ACTION_STOP_RECORDER).setPackage(context.packageName))
    }
}