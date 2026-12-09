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

    private fun multiPointerEvent(
        downTime: Long,
        eventTime: Long,
        action: Int,
        ids: IntArray,
        xs: FloatArray,
        ys: FloatArray
    ): android.view.MotionEvent {
        val properties = Array(ids.size) { index ->
            android.view.MotionEvent.PointerProperties().apply {
                id = ids[index]
                toolType = android.view.MotionEvent.TOOL_TYPE_FINGER
            }
        }
        val coordinates = Array(ids.size) { index ->
            android.view.MotionEvent.PointerCoords().apply {
                x = xs[index]
                y = ys[index]
                pressure = 1f
                size = 1f
            }
        }
        return android.view.MotionEvent.obtain(
            downTime, eventTime, action, ids.size,
            properties, coordinates, 0, 0, 1f, 1f, 0, 0,
            android.view.InputDevice.SOURCE_TOUCHSCREEN, 0
        )
    }

    private fun pinchView(view: android.view.View) {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val y = location[1] + view.height * 0.5f
        val xLeft = location[0] + view.width * 0.25f
        val xRight = location[0] + view.width * 0.75f
        val downTime = android.os.SystemClock.uptimeMillis()
        val pointerDownAction = android.view.MotionEvent.ACTION_POINTER_DOWN or
            (1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val pointerUpAction = android.view.MotionEvent.ACTION_POINTER_UP or
            (1 shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        val events = listOf(
            multiPointerEvent(downTime, downTime, android.view.MotionEvent.ACTION_DOWN, intArrayOf(0), floatArrayOf(xLeft), floatArrayOf(y)),
            multiPointerEvent(downTime, downTime + 80L, pointerDownAction, intArrayOf(0, 1), floatArrayOf(xLeft, xRight), floatArrayOf(y, y)),
            multiPointerEvent(downTime, downTime + 220L, android.view.MotionEvent.ACTION_MOVE, intArrayOf(0, 1), floatArrayOf(xLeft + view.width * 0.12f, xRight - view.width * 0.12f), floatArrayOf(y, y)),
            multiPointerEvent(downTime, downTime + 360L, pointerUpAction, intArrayOf(0, 1), floatArrayOf(xLeft + view.width * 0.12f, xRight - view.width * 0.12f), floatArrayOf(y, y)),
            multiPointerEvent(downTime, downTime + 440L, android.view.MotionEvent.ACTION_UP, intArrayOf(0), floatArrayOf(xLeft + view.width * 0.12f), floatArrayOf(y))
        )
        try {
            events.forEach { event ->
                assertTrue("Emulator rejected multi-touch injection", instrumentation.uiAutomation.injectInputEvent(event, true))
            }
        } finally {
            events.forEach { it.recycle() }
        }
    }

    private fun swipeView(view: android.view.View) {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val x = location[0] + view.width * 0.5f
        val yStart = location[1] + view.height * 0.82f
        val yEnd = location[1] + view.height * 0.18f
        val downTime = android.os.SystemClock.uptimeMillis()
        val down = fingerEvent(downTime, downTime, android.view.MotionEvent.ACTION_DOWN, x, yStart)
        val move1 = fingerEvent(downTime, downTime + 100L, android.view.MotionEvent.ACTION_MOVE, x, location[1] + view.height * 0.62f)
        val move2 = fingerEvent(downTime, downTime + 220L, android.view.MotionEvent.ACTION_MOVE, x, location[1] + view.height * 0.38f)
        val up = fingerEvent(downTime, downTime + 360L, android.view.MotionEvent.ACTION_UP, x, yEnd)
        try {
            assertTrue("Emulator rejected swipe DOWN injection", instrumentation.uiAutomation.injectInputEvent(down, true))
            assertTrue("Emulator rejected swipe MOVE injection", instrumentation.uiAutomation.injectInputEvent(move1, true))
            assertTrue("Emulator rejected swipe MOVE injection", instrumentation.uiAutomation.injectInputEvent(move2, true))
            assertTrue("Emulator rejected swipe UP injection", instrumentation.uiAutomation.injectInputEvent(up, true))
        } finally {
            down.recycle(); move1.recycle(); move2.recycle(); up.recycle()
        }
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
            // A checkable consent control must be stored with its desired state.
            scenario.onActivity { activity ->
                val remember = activity.findViewById<android.widget.CheckBox>(R.id.portal_remember_device)
                    ?: throw AssertionError("Portal consent checkbox missing")
                tapView(remember)
            }
            Thread.sleep(350)

            // Scroll the terms panel with a real one-finger gesture and verify the page moved.
            scenario.onActivity { activity ->
                val scroll = activity.findViewById<android.widget.ScrollView>(R.id.portal_terms_scroll)
                    ?: throw AssertionError("Portal terms scroll view missing")
                swipeView(scroll)
            }
            Thread.sleep(500)
            scenario.onActivity { activity ->
                val scroll = activity.findViewById<android.widget.ScrollView>(R.id.portal_terms_scroll)
                assertTrue("Forwarded swipe did not scroll the portal content", (scroll?.scrollY ?: 0) > 0)
            }
            Thread.sleep(250)

            // Two-finger pinch is recorded as two independent, synchronised strokes.
            scenario.onActivity { activity ->
                val scroll = activity.findViewById<android.widget.ScrollView>(R.id.portal_terms_scroll)
                    ?: throw AssertionError("Portal terms scroll view missing")
                pinchView(scroll)
            }
            Thread.sleep(650)

            clickPortalButton("CONTINUE")
            Thread.sleep(5_700)
            clickPortalButton("CONTINUE")
            Thread.sleep(1_000)
            val saved = store.loadSteps()
            assertTrue("Recorder did not persist portal interactions", saved.size >= 6)
            assertTrue("Recorder did not preserve the swipe as a gesture action", saved.any { it.actionType == "SWIPE" })
            assertTrue("Recorder did not preserve two-finger gesture strokes", saved.any { it.actionType == "MULTI_TOUCH" && it.path.map { point -> point.pointerId }.distinct().size >= 2 })
            assertTrue("Recorder did not preserve the checkbox state", saved.any { it.actionType == "TOGGLE" && it.isChecked == true })
            assertTrue("Recorder did not enrich normal taps with button labels", saved.any { it.text.contains("CONTINUE", ignoreCase = true) })
            assertTrue("Recorder did not capture the visitor option label", saved.any { it.text.contains("just visiting", ignoreCase = true) })
        }
        context.sendBroadcast(Intent(PortalAccessibilityService.ACTION_STOP_RECORDER).setPackage(context.packageName))
    }
}