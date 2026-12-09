package za.co.wifipilot.ai

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.graphics.PixelFormat
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.graphics.Path
import android.accessibilityservice.GestureDescription
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Records safe one-finger gesture paths and accessible control metadata, then replays
 * them on the same Wi-Fi SSID when the user has explicitly enabled auto replay.
 *
 * Android must present the captive-portal UI (or the user must open it).
 * Accessibility cannot safely operate an invisible browser in the background.
 */
class PortalAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var store: PortalWorkflowStore
    private val recordedSteps = mutableListOf<PortalClickStep>()
    private var gestureCaptureOverlay: PortalGestureCaptureOverlay? = null
    private var recordingPackage: String? = null
    private var lastRecordedClickAt = 0L
    private data class PhysicalTap(
        val xPx: Int, val yPx: Int, val eventTimeMs: Long,
        val widthPx: Int, val heightPx: Int, val rotation: Int,
        val packageName: String, val viewId: String, val label: String,
        val className: String, val eligibleTarget: Boolean
    )
    private val pendingPhysicalTaps = mutableListOf<PhysicalTap>()
    private var diagnosticPhysicalTaps = 0
    private var diagnosticPairedTaps = 0
    private var diagnosticTapFallbacks = 0
    private var diagnosticLastTap = "none"
    private var diagnosticLastTapDecision = "none"
    private var replaying = false
    private var replayedThisSession = false
    private var lastReplayAttemptElapsedMs = 0L
    private var lastAlertElapsedMs = 0L
    private var portalReplayWatchdog: Runnable? = null
    private var portalReplayWatchdogStartedElapsedMs = 0L
    private var mainoPortalSurfaceReady = false
    private var wifiCallbackRegistered = false
    private var windowManager: WindowManager? = null
    private var recorderOverlay: View? = null
    private var recorderBody: LinearLayout? = null
    private var recorderStatus: TextView? = null
    private var recorderCount: TextView? = null
    private var interactionFeedback: TextView? = null
    private var startButton: Button? = null
    private var pauseButton: Button? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var recordingStartedAt = 0L
    private var overlayExpanded = true
    private var receiverRegistered = false
    // Privacy-safe counts and package/class names only; never page text or input values.
    private var diagnosticEvents = 0
    private var diagnosticClicks = 0
    private var diagnosticSources = 0
    private var diagnosticLastEvent = "none"
    private var diagnosticLastPackage = "none"
    private var diagnosticLastSourceClass = "none"
    private var recorderDiagnostics: TextView? = null
    private val hideInteractionFeedback = Runnable {
        interactionFeedback?.animate()?.alpha(0f)?.translationY(-dp(8).toFloat())?.setDuration(180L)?.withEndAction {
            interactionFeedback?.visibility = View.GONE
        }?.start()
    }
    private val overlayTicker = object : Runnable { override fun run() { if(recorderOverlay==null || !::store.isInitialized || !store.recordingArmed) return; updateRecorderOverlay(); handler.postDelayed(this,1000L) } }
    private val recorderCommandReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_REFRESH_RECORDER -> syncRecorderOverlay()
                ACTION_STOP_RECORDER -> stopRecordingAndSave()
                ACTION_PORTAL_UI_READY -> {
                    mainoPortalSurfaceReady = true
                    beginPortalReplayWatchdog("MAINO_PORTAL_WEBVIEW_READY")
                }
                ACTION_PORTAL_UI_CLOSED -> {
                    mainoPortalSurfaceReady = false
                    portalReplayWatchdog?.let(handler::removeCallbacks)
                    portalReplayWatchdog = null
                    replaying = false
                }
            }
        }
    }
    private val wifiValidationCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: android.net.Network, caps: NetworkCapabilities) {
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                replayedThisSession = false
            } else if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) &&
                ::store.isInitialized && store.isCurrentWifiProfile(this@PortalAccessibilityService)) {
                beginPortalReplayWatchdog("WIFI_NETWORK_CALLBACK")
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        store=PortalWorkflowStore(this); windowManager=getSystemService(WINDOW_SERVICE) as WindowManager; createNotificationChannel()
        val filter=IntentFilter().apply {
            addAction(ACTION_REFRESH_RECORDER)
            addAction(ACTION_STOP_RECORDER)
            addAction(ACTION_PORTAL_UI_READY)
            addAction(ACTION_PORTAL_UI_CLOSED)
        }
        try { if(Build.VERSION.SDK_INT>=33) registerReceiver(recorderCommandReceiver,filter,Context.RECEIVER_NOT_EXPORTED) else registerReceiver(recorderCommandReceiver,filter); receiverRegistered=true } catch(_:Exception) { }
        syncRecorderOverlay()
        try {
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager)
                .registerNetworkCallback(request, wifiValidationCallback)
            wifiCallbackRegistered = true
        } catch (_: Exception) { }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if(!::store.isInitialized) return
        syncRecorderOverlay()
        if(event==null) return
        if (store.recordingActive) {
            diagnosticEvents++
            diagnosticLastEvent = eventTypeName(event.eventType)
            diagnosticLastPackage = event.packageName?.toString()?.substringAfterLast('.') ?: "unknown"
            if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
                diagnosticClicks++
                val diagnosticSource = event.source
                if (diagnosticSource != null) {
                    diagnosticSources++
                    diagnosticLastSourceClass = diagnosticSource.className?.toString()?.substringAfterLast('.') ?: "unknown"
                    diagnosticSource.recycle()
                } else diagnosticLastSourceClass = "source=null"
            }
            updateRecorderOverlay()
        }
        val root = rootInActiveWindow
        try {
            // Some portal providers emit a valid click event even when Android
            // temporarily withholds the active-window root. Never discard that click.
            val pageText = root?.let(::collectText).orEmpty()
            val likelyPortal = PortalTextDetector.isLikelyPortal(pageText)
            val captivePortalNetwork = isWifiCaptivePortal()
            val sameWifi = store.isCurrentWifiProfile(this)
            val eventPackage = event.packageName?.toString().orEmpty()
            // The app package is recordable only in the dedicated local simulator.
            val simulatorWindow = eventPackage == packageName && pageText.contains("MAINOWIFI PORTAL SIMULATOR", ignoreCase = true)
            val systemUiPackage = eventPackage == "com.android.settings" ||
                eventPackage == "com.android.systemui" ||
                (eventPackage == packageName && !simulatorWindow)

            if (gestureCaptureOverlay == null && store.recordingArmed && store.recordingActive && sameWifi && recordingPackage == null &&
                !systemUiPackage && (likelyPortal || captivePortalNetwork) &&
                eventPackage.isNotBlank()) {
                recordingPackage = eventPackage
                recordedSteps.clear()
                lastRecordedClickAt = 0L
                notifyStatus("Portal screen detected. Recording button presses for $eventPackage.")
            }

            // Some captive-portal WebViews expose little/no readable page text and
            // Android may not retain NET_CAPABILITY_CAPTIVE_PORTAL after the portal
            // activity is opened. Because recording is explicitly user-armed, bind
            // to the first safe click in the foreground app as a fallback.
            if (gestureCaptureOverlay == null && store.recordingArmed && store.recordingActive && !store.recordingPaused &&
                sameWifi && recordingPackage == null && !systemUiPackage &&
                eventPackage.isNotBlank() &&
                event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED &&
                isSafeToBindRecordingPackage(event)) {
                recordingPackage = eventPackage
                recordedSteps.clear()
                lastRecordedClickAt = 0L
                notifyStatus("Portal interaction detected. Capturing clicks from $eventPackage.")
            }

            if (gestureCaptureOverlay != null && store.recordingActive &&
                event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED && eventPackage == recordingPackage) {
                enrichLastGestureFromClick(event, root)
            }

            if (gestureCaptureOverlay == null && store.recordingArmed && store.recordingActive && !store.recordingPaused && sameWifi && recordingPackage != null &&
                event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED &&
                eventPackage == recordingPackage) {
                recordClick(event, root)
            }

            val wifiValidated = isWifiValidated()
            if (wifiValidated) {
                replayedThisSession = false
                if (!store.recordingArmed && recordedSteps.isNotEmpty()) {
                    recordedSteps.clear()
                    recordingPackage = null
                }
            }

            if (!wifiValidated && sameWifi && (likelyPortal || captivePortalNetwork)) {
                beginPortalReplayWatchdog("ACCESSIBILITY_EVENT")
            }
        } finally {
            root?.recycle()
        }
    }

    /**
     * Wait for the actual portal window before replaying. Network callbacks can arrive
     * before Android has opened the sign-in UI, so this bounded watchdog bridges that
     * timing gap. It never dispatches gestures against an unrelated foreground screen.
     */
    private fun beginPortalReplayWatchdog(reason: String) {
        if (!::store.isInitialized || portalReplayWatchdog != null) return
        portalReplayWatchdogStartedElapsedMs = SystemClock.elapsedRealtime()
        val watchdog = object : Runnable {
            override fun run() {
                if (!::store.isInitialized) {
                    portalReplayWatchdog = null
                    return
                }
                if (isWifiValidated()) {
                    replayedThisSession = false
                    portalReplayWatchdog = null
                    notifyStatus("Wi-Fi internet is validated. Portal recovery is no longer needed.")
                    return
                }
                if (!store.isCurrentWifiProfile(this@PortalAccessibilityService)) {
                    portalReplayWatchdog = null
                    notifyStatus("Portal recovery paused: the connected Wi-Fi does not match the saved workflow profile.")
                    return
                }

                val root = rootInActiveWindow
                val portalVisible = try {
                    root != null && isPortalWindowVisible(root, collectText(root))
                } catch (_: Throwable) {
                    false
                } finally {
                    try { root?.recycle() } catch (_: Throwable) { }
                }
                if (portalVisible) {
                    if (!store.autoReplayEnabled) {
                        portalReplayWatchdog = null
                        notifyPortalDetected()
                        return
                    }
                    if (store.recordingArmed) {
                        portalReplayWatchdog = null
                        notifyStatus("Portal detected, but automatic replay is paused while the recorder is armed.")
                        return
                    }
                    val steps = store.loadSteps()
                    if (steps.isEmpty()) {
                        portalReplayWatchdog = null
                        notifyStatus("Portal detected, but this Wi-Fi profile has no saved interactions to replay.")
                        return
                    }
                    if (!replaying && !replayedThisSession &&
                        SystemClock.elapsedRealtime() - lastReplayAttemptElapsedMs >= REPLAY_RETRY_COOLDOWN_MS) {
                        replayedThisSession = true
                        lastReplayAttemptElapsedMs = SystemClock.elapsedRealtime()
                        notifyStatus("Portal screen is ready. Starting ${steps.size} saved interactions (${reason}).")
                        portalReplayWatchdog = null
                        startReplay(steps, 0)
                        return
                    }
                }

                val elapsed = SystemClock.elapsedRealtime() - portalReplayWatchdogStartedElapsedMs
                if (elapsed >= PORTAL_UI_WAIT_TIMEOUT_MS) {
                    portalReplayWatchdog = null
                    notifyStatus(
                        if (store.autoReplayEnabled) {
                            "Portal was detected, but no accessible sign-in screen appeared. Open the Wi-Fi sign-in notification and keep the portal visible; replay was not sent to another app."
                        } else {
                            "Portal detected. Automatic replay is disabled for this Wi-Fi profile."
                        }
                    )
                    return
                }
                handler.postDelayed(this, PORTAL_UI_POLL_INTERVAL_MS)
            }
        }
        portalReplayWatchdog = watchdog
        handler.post(watchdog)
    }

    private fun isPortalWindowVisible(root: AccessibilityNodeInfo, visibleText: String): Boolean {
        if (PortalTextDetector.isLikelyPortal(visibleText)) return true
        val foregroundPackage = root.packageName?.toString().orEmpty()
        if (foregroundPackage == packageName && mainoPortalSurfaceReady &&
            visibleText.contains("WI-FI SIGN-IN REQUIRED", ignoreCase = true)) return true
        // Some Android captive-portal WebViews expose no useful text. In that case
        // accept only the platform captive-portal package, never an arbitrary app.
        return foregroundPackage.contains("captiveportal", ignoreCase = true) && isWifiCaptivePortal()
    }

    private fun isSafeToBindRecordingPackage(event: AccessibilityEvent): Boolean {
        val source = event.source ?: return false
        var target: AccessibilityNodeInfo = source!!
        try {
            for (depth in 0 until 5) {
                val className = target.className?.toString().orEmpty()
                if (target.isEditable || target.isPassword || className.contains("EditText", true) ||
                    className.contains("Password", true)) return false
                val parent = target.parent ?: break
                if (target !== source) target.recycle()
                target = parent
            }
            return true
        } finally {
            if (target !== source) target.recycle()
            source.recycle()
        }
    }

    private fun findClickSourceFromEventText(
        activeRoot: AccessibilityNodeInfo?,
        event: AccessibilityEvent
    ): AccessibilityNodeInfo? {
        val root = activeRoot ?: return null
        val labels = event.text.map { it.toString().trim() }.filter { it.isNotBlank() }.distinct()
        for (label in labels) {
            val matches = try {
                root.findAccessibilityNodeInfosByText(label)
            } catch (_: Throwable) {
                emptyList()
            }
            if (matches.isNotEmpty()) {
                val selected = matches.first()
                matches.drop(1).forEach { try { it.recycle() } catch (_: Throwable) { } }
                return selected
            }
        }
        return null
    }

    private fun capturePhysicalTap(event: MotionEvent) {
        if (gestureCaptureOverlay != null) return
        if (!::store.isInitialized || !store.recordingActive || store.recordingPaused) return
        val width = resources.displayMetrics.widthPixels
        val height = resources.displayMetrics.heightPixels
        val x = event.rawX.toInt()
        val y = event.rawY.toInt()
        if (width <= 0 || height <= 0 || x !in 0 until width || y !in 0 until height) return
        val rotation = try { windowManager?.defaultDisplay?.rotation ?: -1 } catch (_: Exception) { -1 }
        var targetPackage = ""
        var targetViewId = ""
        var targetLabel = "WebView control"
        var targetClass = "WebView"
        var eligibleTarget = false
        val activeRoot = rootInActiveWindow
        if (activeRoot != null) {
            try {
                targetPackage = activeRoot.packageName?.toString().orEmpty()
                val source = findNodeAtPoint(activeRoot, x, y)
                if (source != null) {
                    // Walk the complete hit-target ancestry. Chromium/WebView
                    // frequently exposes a non-clickable leaf inside a WebView
                    // container, so requiring isClickable on the leaf loses taps.
                    val ancestry = mutableListOf<AccessibilityNodeInfo>(source)
                    var actionable: AccessibilityNodeInfo? = null
                    var webViewContainer: AccessibilityNodeInfo? = null
                    var editable = false
                    try {
                        for (depth in 0 until 12) {
                            val node = ancestry.last()
                            val className = node.className?.toString().orEmpty()
                            if (node.isEditable || node.isPassword ||
                                className.contains("EditText", true) ||
                                className.contains("Password", true)) editable = true
                            if (actionable == null && node.isClickable) actionable = node
                            if (webViewContainer == null && className.contains("WebView", true)) {
                                webViewContainer = node
                            }
                            val parent = node.parent ?: break
                            ancestry += parent
                        }
                        val selected = actionable ?: webViewContainer ?: source
                        targetClass = selected.className?.toString().orEmpty()
                        targetViewId = selected.viewIdResourceName.orEmpty()
                        targetLabel = selected.text?.toString()?.trim().orEmpty()
                            .ifBlank { selected.contentDescription?.toString()?.trim().orEmpty() }
                            .ifBlank { "WebView control" }
                        // A tap is eligible if Android exposes an actionable
                        // node OR the point is inside a WebView subtree. In both
                        // cases every exposed ancestor is checked for editable
                        // and password controls before coordinates are retained.
                        eligibleTarget = !editable && (actionable != null || webViewContainer != null)
                        diagnosticLastTapDecision = when {
                            editable -> "REJECTED: editable/password target"
                            actionable != null -> "ELIGIBLE: clickable node"
                            webViewContainer != null -> "ELIGIBLE: non-editable WebView target"
                            else -> "REJECTED: no clickable/WebView ancestor"
                        }
                    } finally {
                        ancestry.forEach { try { it.recycle() } catch (_: Exception) { } }
                    }
                } else {
                    diagnosticLastTapDecision = "REJECTED: no accessibility node at tap point"
                }
            } finally {
                activeRoot.recycle()
            }
        } else {
            diagnosticLastTapDecision = "REJECTED: no active accessibility root"
        }
        val tap = PhysicalTap(
            x, y, event.eventTime, width, height, rotation,
            targetPackage, targetViewId, targetLabel, targetClass, eligibleTarget
        )
        pendingPhysicalTaps += tap
        // If WebView never emits TYPE_VIEW_CLICKED, try a delayed fallback after
        // the pairing window. Eligible targets are clickable nodes or nodes
        // inside a WebView subtree, provided no exposed ancestor is editable.
        handler.postDelayed({
            if (pendingPhysicalTaps.remove(tap)) recordUnmatchedPhysicalTap(tap)
        }, 1_900L)
        val cutoff = event.eventTime - 5_000L
        pendingPhysicalTaps.removeAll { it.eventTimeMs < cutoff }
        while (pendingPhysicalTaps.size > 8) pendingPhysicalTaps.removeAt(0)
        diagnosticPhysicalTaps++
        diagnosticLastTap = "$x,$y"
        updateRecorderOverlay()
    }

    private fun recordUnmatchedPhysicalTap(tap: PhysicalTap) {
        if (!::store.isInitialized || !store.recordingActive || store.recordingPaused ||
            !store.recordingArmed || !store.isCurrentWifiProfile(this) ||
            recordedSteps.size >= PortalWorkflowCodec.MAX_STEPS) return
        if (!tap.eligibleTarget) return
        if (tap.packageName.isBlank() || tap.packageName == packageName ||
            tap.packageName == "com.android.settings" || tap.packageName == "com.android.systemui") {
            diagnosticLastTapDecision = "REJECTED: system/unknown package"
            updateRecorderOverlay()
            return
        }
        val root = rootInActiveWindow
        if (root == null) {
            diagnosticLastTapDecision = "REJECTED: active window disappeared before fallback"
            updateRecorderOverlay()
            return
        }
        try {
            if (root.packageName?.toString() != tap.packageName) {
                diagnosticLastTapDecision = "REJECTED: foreground package changed"
                updateRecorderOverlay()
                return
            }
        } finally {
            root.recycle()
        }
        if (recordingPackage == null) {
            recordingPackage = tap.packageName
            notifyStatus("Portal screen bound. Recording verified touch targets from ${tap.packageName}.")
        }
        if (tap.packageName != recordingPackage) return
        val delay = if (lastRecordedClickAt == 0L) 0L
            else (tap.eventTimeMs - lastRecordedClickAt).coerceIn(0L, 30_000L)
        recordedSteps += PortalClickStep(
            delay, tap.viewId, tap.label, tap.className,
            tap.xPx.toFloat() / tap.widthPx.coerceAtLeast(1),
            tap.yPx.toFloat() / tap.heightPx.coerceAtLeast(1),
            tap.xPx, tap.yPx, tap.widthPx, tap.heightPx, tap.rotation, "touch",
            actionType = "TAP"
        )
        store.saveDraftSteps(recordedSteps)
        lastRecordedClickAt = tap.eventTimeMs
        diagnosticTapFallbacks++
        diagnosticLastTapDecision = "RECORDED: verified WebView/clickable tap"
        updateRecorderOverlay()
        showInteractionRecordedFeedback(tap.label, recordedSteps.size)
    }

    private fun takeMatchingPhysicalTap(clickTimeMs: Long): PhysicalTap? {
        val index = pendingPhysicalTaps.indices
            .filter { kotlin.math.abs(clickTimeMs - pendingPhysicalTaps[it].eventTimeMs) <= 1_800L }
            .minByOrNull { kotlin.math.abs(clickTimeMs - pendingPhysicalTaps[it].eventTimeMs) }
            ?: return null
        return pendingPhysicalTaps.removeAt(index)
    }

    private fun findNodeAtPoint(node: AccessibilityNodeInfo, x: Int, y: Int): AccessibilityNodeInfo? {
        val bounds = android.graphics.Rect()
        node.getBoundsInScreen(bounds)
        if (!bounds.contains(x, y)) return null
        for (index in node.childCount - 1 downTo 0) {
            val child = node.getChild(index) ?: continue
            val found = try { findNodeAtPoint(child, x, y) } finally { child.recycle() }
            if (found != null) return found
        }
        return AccessibilityNodeInfo.obtain(node)
    }

    private fun recordClick(event: AccessibilityEvent, activeRoot: AccessibilityNodeInfo?) {
        if (recordedSteps.size >= PortalWorkflowCodec.MAX_STEPS) return
        // Some WebView providers emit TYPE_VIEW_CLICKED without attaching a
        // source node. Recover a labelled node from the current accessibility
        // tree rather than silently throwing that interaction away.
        val clickTime = event.eventTime.takeIf { it > 0L } ?: SystemClock.uptimeMillis()
        val physicalTap = takeMatchingPhysicalTap(clickTime)
        val source = event.source
            ?: findClickSourceFromEventText(activeRoot, event)
            ?: physicalTap?.let { tap -> activeRoot?.let { findNodeAtPoint(it, tap.xPx, tap.yPx) } }
        if (source == null) {
            // Keep the tap eligible for the delayed clickable-node fallback if
            // this click event arrived without a usable active-window tree.
            if (physicalTap != null) pendingPhysicalTaps += physicalTap
            return
        }
        var target: AccessibilityNodeInfo = source!!
        try {
            // WebViews and native layouts often expose the label on a child
            // while the clickable action belongs to its parent button.
            for (depth in 0 until 5) {
                if (target.isClickable || target.isEditable) break
                val parent = target.parent ?: break
                if (target !== source) target.recycle()
                target = parent
            }
            val className = target.className?.toString().orEmpty()
            // Never record editable controls: no typed values or credentials.
            if (className.contains("EditText", ignoreCase = true) ||
                target.isEditable || className.contains("Password", ignoreCase = true)) return

            val targetText = target.text?.toString()?.trim().orEmpty()
            val sourceText = source.text?.toString()?.trim().orEmpty()
            val targetDescription = target.contentDescription?.toString()?.trim().orEmpty()
            val sourceDescription = source.contentDescription?.toString()?.trim().orEmpty()
            val label = targetText.ifBlank { targetDescription }.ifBlank { sourceText }.ifBlank { sourceDescription }
            val viewId = target.viewIdResourceName.orEmpty().ifBlank { source.viewIdResourceName.orEmpty() }
            val bounds = android.graphics.Rect()
            target.getBoundsInScreen(bounds)
            val clickable = target.isClickable || source.isClickable || target === source
            // Chromium/WebView may expose an actionable node without a useful
            // label or Android resource ID. Preserve its normalized tap point.
            if (label.isBlank() && viewId.isBlank() && !clickable && physicalTap == null) return
            val boundsValid = !bounds.isEmpty &&
                bounds.centerX() in 0 until resources.displayMetrics.widthPixels &&
                bounds.centerY() in 0 until resources.displayMetrics.heightPixels
            if (!boundsValid && physicalTap == null) return

            val now = event.eventTime.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
            val delay = if (lastRecordedClickAt == 0L) 0L else (now - lastRecordedClickAt).coerceIn(0L, 30_000L)
            val safeLabel = label.ifBlank { "WebView control" }
            val metrics = resources.displayMetrics
            val usePhysicalTap = physicalTap != null
            val xPx = physicalTap?.xPx ?: bounds.centerX()
            val yPx = physicalTap?.yPx ?: bounds.centerY()
            val widthPx = physicalTap?.widthPx ?: metrics.widthPixels
            val heightPx = physicalTap?.heightPx ?: metrics.heightPixels
            val rotation = physicalTap?.rotation
                ?: try { windowManager?.defaultDisplay?.rotation ?: -1 } catch (_: Exception) { -1 }
            if (usePhysicalTap) diagnosticPairedTaps++
            val checkable = target.isCheckable
            recordedSteps += PortalClickStep(
                delay, viewId, safeLabel, className,
                xPx.toFloat() / widthPx.coerceAtLeast(1),
                yPx.toFloat() / heightPx.coerceAtLeast(1),
                xPx, yPx, widthPx, heightPx, rotation,
                if (usePhysicalTap) "touch" else "bounds",
                actionType = if (checkable) "TOGGLE" else "CLICK",
                isChecked = target.isChecked.takeIf { checkable }
            )
            store.saveDraftSteps(recordedSteps)
            lastRecordedClickAt = now
            updateRecorderOverlay()
            showInteractionRecordedFeedback(label, recordedSteps.size)
        } finally {
            if (target !== source) target.recycle()
            source.recycle()
        }
    }

    private fun syncRecorderOverlay() { if (!::store.isInitialized) return; if (store.recordingArmed) { if (recorderOverlay == null) showRecorderOverlay(); updateRecorderOverlay() } else removeRecorderOverlay() }
    private fun showRecorderOverlay() {
        val wm=windowManager ?: return; if(recorderOverlay!=null) return; recordingStartedAt=SystemClock.elapsedRealtime()
        val panel=LinearLayout(this).apply {
            orientation=LinearLayout.VERTICAL
            setPadding(dp(12),dp(10),dp(12),dp(10))
            background=GradientDrawable().apply { setColor(Color.rgb(19,37,60)); cornerRadius=dp(16).toFloat(); setStroke(dp(1),Color.rgb(77,137,190)) }
            elevation=dp(8).toFloat()
            // WATCH_OUTSIDE_TOUCH reports the initial screen coordinate while
            // allowing the underlying portal window to receive the real tap.
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) capturePhysicalTap(event)
                false
            }
        }
        val header=TextView(this).apply { text="● MAINO • RECORDER • DRAG / TAP TO COLLAPSE"; textSize=13f; setTextColor(Color.WHITE); setPadding(dp(4),dp(4),dp(4),dp(8)); setOnTouchListener { _,e -> dragOverlay(e) } }
        val status=TextView(this).apply { textSize=12f; setTextColor(Color.rgb(210,225,240)); setPadding(dp(4),dp(2),dp(4),dp(4)) }
        val diagnostics=TextView(this).apply { textSize=10f; setTextColor(Color.rgb(170,195,220)); setPadding(dp(4),dp(0),dp(4),dp(6)) }
        val count=TextView(this).apply { textSize=12f; setTextColor(Color.WHITE); setPadding(dp(4),dp(2),dp(4),dp(8)) }
        val feedback=TextView(this).apply {
            textSize=12f
            setTextColor(Color.rgb(224,255,235))
            setPadding(dp(10),dp(8),dp(10),dp(8))
            background=GradientDrawable().apply { setColor(Color.rgb(25,105,72)); cornerRadius=dp(10).toFloat() }
            visibility=View.GONE
        }
        val body=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        val controls=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
        val start=Button(this).apply { text="Start Recording"; isAllCaps=false; setOnClickListener { startRecording() } }
        val pause=Button(this).apply { text=if(store.recordingPaused) "Resume" else "Pause"; isAllCaps=false; setOnClickListener { if(store.recordingActive) { store.recordingPaused=!store.recordingPaused; updateRecorderOverlay() } } }
        val stop=Button(this).apply { text="Stop & Save"; isAllCaps=false; setOnClickListener { stopRecordingAndSave() } }
        controls.addView(start,LinearLayout.LayoutParams(0,dp(44),1f)); controls.addView(pause,LinearLayout.LayoutParams(0,dp(44),1f)); body.addView(count); body.addView(feedback); body.addView(controls)
        val stopRow=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL }
        stopRow.addView(stop,LinearLayout.LayoutParams(-1,dp(44)))
        body.addView(stopRow); panel.addView(header); panel.addView(status); panel.addView(diagnostics); panel.addView(body)
        startButton=start; recorderStatus=status; recorderCount=count; recorderDiagnostics=diagnostics; interactionFeedback=feedback; recorderBody=body; pauseButton=pause
        val params=WindowManager.LayoutParams(
            dp(300), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply { gravity=Gravity.TOP or Gravity.END; x=dp(12); y=dp(110) }
        try { wm.addView(panel,params); recorderOverlay=panel; overlayParams=params; overlayExpanded=true; handler.removeCallbacks(overlayTicker); handler.post(overlayTicker) } catch(_:Exception) { recorderOverlay=null; notifyStatus("Recorder overlay could not be displayed. Check Accessibility Service status.") }
    }
    private fun dragOverlay(event:MotionEvent):Boolean { val params=overlayParams ?: return false; val wm=windowManager ?: return false; val overlay=recorderOverlay ?: return false; when(event.action) { MotionEvent.ACTION_DOWN -> { dragMoved=false; dragStartX=event.rawX; dragStartY=event.rawY; initialOverlayX=params.x; initialOverlayY=params.y; return true }; MotionEvent.ACTION_MOVE -> { if(kotlin.math.abs(event.rawX-dragStartX)>8f || kotlin.math.abs(event.rawY-dragStartY)>8f) dragMoved=true; params.x=(initialOverlayX-(event.rawX-dragStartX).toInt()).coerceAtLeast(0); params.y=(initialOverlayY+(event.rawY-dragStartY).toInt()).coerceAtLeast(0); try { wm.updateViewLayout(overlay,params) } catch(_:Exception) {}; return true }; MotionEvent.ACTION_UP -> { if(!dragMoved) { overlayExpanded=!overlayExpanded; recorderBody?.visibility=if(overlayExpanded) View.VISIBLE else View.GONE }; return true } }; return false }
    private var dragStartX=0f; private var dragStartY=0f; private var initialOverlayX=0; private var initialOverlayY=0; private var dragMoved=false
    private fun showInteractionRecordedFeedback(label: String, index: Int) {
        val feedback = interactionFeedback ?: return
        val safeLabel = label.take(34).ifBlank { "Button" }
        handler.removeCallbacks(hideInteractionFeedback)
        feedback.animate().cancel()
        feedback.text = "✓  Interaction $index recorded\n$safeLabel"
        feedback.visibility = View.VISIBLE
        feedback.alpha = 0f
        feedback.translationY = dp(8).toFloat()
        feedback.scaleX = 0.94f
        feedback.scaleY = 0.94f
        feedback.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(190L).start()
        handler.postDelayed(hideInteractionFeedback, 1250L)
    }

    private fun startRecording() {
        if (!::store.isInitialized || !store.recordingArmed || store.recordingActive) return
        recordedSteps.clear()
        store.saveDraftSteps(emptyList())
        diagnosticEvents = 0; diagnosticClicks = 0; diagnosticSources = 0
        diagnosticPhysicalTaps = 0; diagnosticPairedTaps = 0; diagnosticTapFallbacks = 0; diagnosticLastTap = "none"; diagnosticLastTapDecision = "waiting for touch"
        pendingPhysicalTaps.clear()
        diagnosticLastEvent = "none"; diagnosticLastPackage = "none"; diagnosticLastSourceClass = "none"
        recordingPackage = null
        lastRecordedClickAt = 0L
        recordingStartedAt = SystemClock.elapsedRealtime()
        store.recordingPaused = false
        store.recordingActive = true

        // Place the transparent capture layer below the floating controls.
        removeRecorderOverlay()
        val wm = windowManager
        if (wm == null) {
            store.recordingActive = false
            syncRecorderOverlay()
            notifyStatus("Recorder could not start: accessibility window manager unavailable.")
            return
        }
        try {
            gestureCaptureOverlay = PortalGestureCaptureOverlay(
                this, wm, ::canRecordPortalTouch, ::onCapturedPortalGesture
            ).also { it.show() }
            syncRecorderOverlay()
            updateRecorderOverlay()
            notifyStatus("Gesture recorder started. Taps, long presses and swipes are captured; text and password fields are excluded.")
        } catch (error: Throwable) {
            gestureCaptureOverlay?.hide()
            gestureCaptureOverlay = null
            store.recordingActive = false
            syncRecorderOverlay()
            notifyStatus("Gesture recorder could not start: ${error.message ?: "overlay unavailable"}.")
        }
    }

    private fun canRecordPortalTouch(x: Float, y: Float): Boolean {
        if (!::store.isInitialized || !store.recordingActive || store.recordingPaused ||
            !store.recordingArmed || !store.isCurrentWifiProfile(this)) return false
        val root = rootInActiveWindow ?: return false
        try {
            val eventPackage = root.packageName?.toString().orEmpty()
            if (eventPackage.isBlank() || eventPackage == "com.android.settings" ||
                eventPackage == "com.android.systemui") return false
            val pageText = collectText(root)
            val simulatorWindow = eventPackage == packageName &&
                pageText.contains("MAINOWIFI PORTAL SIMULATOR", ignoreCase = true)
            if (eventPackage == packageName && !simulatorWindow) return false
            if (recordingPackage != null && recordingPackage != eventPackage) return false

            var target = findNodeAtPoint(root, x.toInt(), y.toInt()) ?: return false
            try {
                for (depth in 0 until 10) {
                    val className = target.className?.toString().orEmpty()
                    if (target.isEditable || target.isPassword ||
                        className.contains("EditText", true) ||
                        className.contains("Password", true) ||
                        className.contains("InputMethod", true) ||
                        className.contains("Keyboard", true)) return false
                    val parent = target.parent ?: break
                    target.recycle()
                    target = parent
                }
            } finally {
                target.recycle()
            }
            if (recordingPackage == null) recordingPackage = eventPackage
            return recordingPackage == eventPackage
        } finally {
            root.recycle()
        }
    }

    private fun onCapturedPortalGesture(gesture: CapturedPortalGesture) {
        if (!::store.isInitialized) return
        if (gesture.shouldRecord && store.recordingActive && !store.recordingPaused &&
            store.recordingArmed && store.isCurrentWifiProfile(this) &&
            recordingPackage != null && recordedSteps.size < PortalWorkflowCodec.MAX_STEPS) {
            val metrics = resources.displayMetrics
            val first = gesture.points.firstOrNull()
            if (first != null) {
                val delay = if (lastRecordedClickAt == 0L) 0L
                    else (gesture.downTimeMs - lastRecordedClickAt).coerceIn(0L, 30_000L)
                val step = PortalClickStep(
                    delayMs = delay,
                    viewId = "",
                    text = gesture.actionType.replace('_', ' '),
                    className = "Gesture",
                    xNorm = first.xNorm,
                    yNorm = first.yNorm,
                    xPx = (first.xNorm * metrics.widthPixels).toInt(),
                    yPx = (first.yNorm * metrics.heightPixels).toInt(),
                    screenWidthPx = metrics.widthPixels,
                    screenHeightPx = metrics.heightPixels,
                    displayRotation = try { windowManager?.defaultDisplay?.rotation ?: -1 } catch (_: Exception) { -1 },
                    coordinateSource = "gesture",
                    actionType = gesture.actionType,
                    durationMs = gesture.durationMs,
                    path = gesture.points
                )
                recordedSteps += step
                store.saveDraftSteps(recordedSteps)
                lastRecordedClickAt = gesture.upTimeMs
                updateRecorderOverlay()
                showInteractionRecordedFeedback(gesture.actionType.replace('_', ' ').lowercase(), recordedSteps.size)
                diagnosticLastTapDecision = "RECORDED: ${gesture.actionType}"
            }
        }
        forwardCapturedGesture(gesture)
    }

    /** Adds semantic state to the coordinate gesture when a portal exposes a checkable control. */
    private fun enrichLastGestureFromClick(event: AccessibilityEvent, activeRoot: AccessibilityNodeInfo?) {
        if (recordedSteps.isEmpty()) return
        val source = event.source ?: findClickSourceFromEventText(activeRoot, event) ?: return
        var target: AccessibilityNodeInfo = source
        try {
            // A click event may originate from a child TextView; walk upward to the actionable
            // control so replay can prefer a stable view ID/label instead of blind coordinates.
            for (depth in 0 until 6) {
                if (target.isClickable || target.isCheckable || target.isLongClickable) break
                val parent = target.parent ?: break
                if (target !== source) target.recycle()
                target = parent
            }
            val label = target.text?.toString()?.trim().orEmpty()
                .ifBlank { target.contentDescription?.toString()?.trim().orEmpty() }
            val lastIndex = recordedSteps.lastIndex
            val previous = recordedSteps[lastIndex]
            val checkable = target.isCheckable
            recordedSteps[lastIndex] = previous.copy(
                viewId = target.viewIdResourceName.orEmpty(),
                text = label.ifBlank { previous.text },
                className = target.className?.toString().orEmpty(),
                actionType = if (checkable) "TOGGLE" else previous.actionType,
                isChecked = target.isChecked.takeIf { checkable }
            )
            store.saveDraftSteps(recordedSteps)
            updateRecorderOverlay()
        } finally {
            if (target !== source) target.recycle()
            source.recycle()
        }
    }

    private fun forwardCapturedGesture(gesture: CapturedPortalGesture) {
        val layer = gestureCaptureOverlay ?: return
        if (gesture.points.isEmpty()) return
        layer.setPassThrough(true)
        handler.postDelayed({ dispatchCapturedGesture(gesture, layer, retryCount = 0) }, 90L)
    }

    private fun dispatchCapturedGesture(
        gesture: CapturedPortalGesture,
        layer: PortalGestureCaptureOverlay,
        retryCount: Int
    ) {
        val currentRotation = try { windowManager?.defaultDisplay?.rotation ?: -1 }
            catch (_: Exception) { -1 }
        val description = buildGestureDescription(
            gesture.points, gesture.durationMs, currentRotation, currentRotation
        )
        if (description == null) {
            layer.setPassThrough(false)
            notifyStatus("The captured gesture could not be forwarded by Android.")
            return
        }
        val swallowedBefore = layer.swallowedInjectedTouches
        val accepted = try {
            dispatchGesture(
                description,
                object : AccessibilityService.GestureResultCallback() {
                    private fun finishForwarding() {
                        if (gestureCaptureOverlay !== layer) return
                        val wasSwallowed = layer.swallowedInjectedTouches != swallowedBefore
                        if (wasSwallowed && retryCount == 0) {
                            handler.postDelayed({ dispatchCapturedGesture(gesture, layer, retryCount = 1) }, 100L)
                        } else {
                            if (wasSwallowed) {
                                notifyStatus("Android intercepted a forwarded portal gesture. Try recording that action again.")
                            }
                            layer.setPassThrough(false)
                        }
                    }
                    override fun onCompleted(description: GestureDescription?) = finishForwarding()
                    override fun onCancelled(description: GestureDescription?) = finishForwarding()
                },
                handler
            )
        } catch (error: Throwable) {
            notifyStatus("Android blocked gesture forwarding: ${error.message ?: "accessibility gesture unavailable"}.")
            false
        }
        if (!accepted && gestureCaptureOverlay === layer) {
            if (retryCount == 0) handler.postDelayed({ dispatchCapturedGesture(gesture, layer, 1) }, 100L)
            else layer.setPassThrough(false)
        }
    }

    private fun updateRecorderOverlay() {
        if (recorderOverlay == null || !::store.isInitialized) return
        val ssid = store.profileSsid ?: "Selected Wi-Fi"
        val elapsed = ((SystemClock.elapsedRealtime() - recordingStartedAt).coerceAtLeast(0L) / 1000L)
        recorderStatus?.text = when {
            !store.recordingActive -> "READY • $ssid • Tap Start Recording"
            store.recordingPaused -> "PAUSED • $ssid"
            else -> "RECORDING • $ssid • %02d:%02d".format(elapsed / 60L, elapsed % 60L)
        }
        recorderCount?.text = "Captured interactions: ${recordedSteps.size} / ${PortalWorkflowCodec.MAX_STEPS}"
        recorderDiagnostics?.text = if (store.recordingActive) {
            "Events $diagnosticEvents • UI clicks $diagnosticClicks • actions ${recordedSteps.size} / ${PortalWorkflowCodec.MAX_STEPS} • Wi-Fi profile ${if (store.isCurrentWifiProfile(this)) "OK" else "NO"}\\nTarget app: ${recordingPackage?.substringAfterLast('.') ?: "waiting"} • last event: $diagnosticLastEvent\\nLast capture: $diagnosticLastTapDecision"
        } else "Diagnostics start when you tap Start Recording."
        startButton?.visibility = if (store.recordingActive) View.GONE else View.VISIBLE
        pauseButton?.visibility = if (store.recordingActive) View.VISIBLE else View.GONE
        pauseButton?.text = if (store.recordingPaused) "Resume" else "Pause"
        pauseButton?.isEnabled = store.recordingActive
    }
    private fun stopRecordingAndSave() { if(!::store.isInitialized) return; val steps=if(recordedSteps.isNotEmpty()) recordedSteps.toList() else store.loadSteps(); gestureCaptureOverlay?.hide(); gestureCaptureOverlay=null; store.saveSteps(steps); store.recordingArmed=false; store.recordingActive=false; store.recordingPaused=false; recordingPackage=null; recordedSteps.clear(); lastRecordedClickAt=0L; removeRecorderOverlay(); notifyStatus(if(steps.isNotEmpty()) "Portal workflow saved: ${steps.size} interactions. Review and enable automatic replay in Maino WiFi Pilot." else "Recording stopped, but no safe portal interactions were captured. Keep the portal page visible and try again.") }
    private fun removeRecorderOverlay() { handler.removeCallbacks(overlayTicker); val view=recorderOverlay ?: return; try { windowManager?.removeView(view) } catch(_:Exception) {}; recorderOverlay=null; recorderBody=null; recorderStatus=null; recorderCount=null; recorderDiagnostics=null; interactionFeedback=null; startButton=null; pauseButton=null; overlayParams=null }
    private fun eventTypeName(type: Int): String = when (type) {
        AccessibilityEvent.TYPE_VIEW_CLICKED -> "CLICK"
        AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> "WINDOW"
        AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> "CONTENT"
        AccessibilityEvent.TYPE_VIEW_SCROLLED -> "SCROLL"
        AccessibilityEvent.TYPE_VIEW_FOCUSED -> "FOCUS"
        else -> "TYPE_$type"
    }
    private fun dp(value:Int):Int=(value*resources.displayMetrics.density).toInt()
    private fun startReplay(steps: List<PortalClickStep>, index: Int) {
        if (index >= steps.size) {
            replaying = false
            notifyStatus("Portal sequence completed. Waiting for Android to validate Wi-Fi internet.")
            return
        }
        if (!store.autoReplayEnabled || !store.isCurrentWifiProfile(this) || isWifiValidated()) {
            replaying = false
            return
        }
        replaying = true
        val step = steps[index]
        handler.postDelayed({
            if (!store.autoReplayEnabled || !store.isCurrentWifiProfile(this) || isWifiValidated()) {
                replaying = false
                return@postDelayed
            }
            val root = rootInActiveWindow
            if (root == null) {
                replaying = false
                replayedThisSession = false
                notifyStatus("Portal replay paused: the sign-in page is not visible.")
                return@postDelayed
            }
            val visibleText = try { collectText(root) } catch (_: Throwable) { "" }
            if (!isPortalWindowVisible(root, visibleText)) {
                root.recycle()
                replaying = false
                replayedThisSession = false
                notifyStatus("Portal replay paused: the foreground page no longer matches a captive portal.")
                return@postDelayed
            }
            val stateBeforeAction = PortalTextDetector.classify(visibleText)
            performRecordedStep(root, step) { success ->
                if (!success) {
                    replaying = false
                    replayedThisSession = false
                    notifyStatus("Portal replay stopped: Android could not complete a recorded action safely.")
                } else {
                    awaitPortalUiTransition(stateBeforeAction) { nextState ->
                        when {
                            nextState == PortalPageState.PORTAL_COMPLETE -> {
                                replaying = false
                                notifyStatus("Portal reports a completed connection. Waiting for Android to validate Wi-Fi internet.")
                            }
                            nextState == PortalPageState.NOT_PORTAL && !isWifiCaptivePortal() -> {
                                replaying = false
                                replayedThisSession = false
                                notifyStatus("Portal replay paused because the portal page disappeared before the Wi-Fi connection was validated.")
                            }
                            store.autoReplayEnabled && store.isCurrentWifiProfile(this) && !isWifiValidated() ->
                                startReplay(steps, index + 1)
                            else -> replaying = false
                        }
                    }
                }
            }
            root.recycle()
        }, step.delayMs.coerceIn(0L, 30_000L))
    }

    /**
     * After each successful interaction, watch the visible portal state for a transition.
     * Navigation actions advance as soon as the next portal state is recognised; controls
     * that do not navigate receive a bounded settle window before the next recorded action.
     */
    private fun awaitPortalUiTransition(
        previousState: PortalPageState,
        completion: (PortalPageState) -> Unit
    ) {
        val started = SystemClock.elapsedRealtime()
        val poll = object : Runnable {
            override fun run() {
                val root = rootInActiveWindow
                val currentState = try {
                    root?.let { PortalTextDetector.classify(collectText(it)) } ?: PortalPageState.NOT_PORTAL
                } catch (_: Throwable) {
                    PortalPageState.NOT_PORTAL
                } finally {
                    try { root?.recycle() } catch (_: Throwable) { }
                }
                val elapsed = SystemClock.elapsedRealtime() - started
                val stateChanged = currentState != PortalPageState.NOT_PORTAL && currentState != previousState
                if (currentState == PortalPageState.PORTAL_COMPLETE || stateChanged ||
                    elapsed >= PORTAL_STATE_WAIT_TIMEOUT_MS) {
                    completion(currentState)
                } else {
                    handler.postDelayed(this, PORTAL_STATE_POLL_INTERVAL_MS)
                }
            }
        }
        handler.postDelayed(poll, PORTAL_STATE_POLL_INTERVAL_MS)
    }

    /**
     * Selector-first replay for ordinary controls; gesture actions wait for Android's completion
     * callback before the next step. This avoids the old race where accepted swipes were followed
     * immediately by the next click while the first stroke was still running.
     */
    private fun performRecordedStep(
        root: AccessibilityNodeInfo,
        step: PortalClickStep,
        completion: (Boolean) -> Unit
    ) {
        val continuous = step.actionType in setOf("LONG_PRESS", "SWIPE", "MULTI_TOUCH")
        if (continuous && step.path.isNotEmpty()) {
            dispatchRecordedGestureWithRetry(step, 0, completion)
            return
        }

        val matches = mutableListOf<AccessibilityNodeInfo>()
        if (step.viewId.isNotBlank()) {
            try { matches.addAll(root.findAccessibilityNodeInfosByViewId(step.viewId)) } catch (_: Throwable) { }
        }
        if (matches.isEmpty() && step.text.isNotBlank()) {
            try { matches.addAll(root.findAccessibilityNodeInfosByText(step.text)) } catch (_: Throwable) { }
        }

        val targets = mutableListOf<AccessibilityNodeInfo>()
        matches.forEach { match ->
            var candidate = AccessibilityNodeInfo.obtain(match)
            for (depth in 0 until 5) {
                if ((candidate.isClickable || candidate.isCheckable) && candidate.isEnabled) break
                val parent = candidate.parent ?: break
                candidate.recycle()
                candidate = parent
            }
            if ((candidate.isClickable || candidate.isCheckable) && candidate.isEnabled) targets.add(candidate)
            else candidate.recycle()
        }
        matches.forEach { try { it.recycle() } catch (_: Throwable) { } }

        val uniqueTargets = targets.distinctBy { node ->
            val bounds = android.graphics.Rect()
            node.getBoundsInScreen(bounds)
            "${node.viewIdResourceName.orEmpty()}|${bounds.flattenToString()}"
        }
        if (uniqueTargets.size > 1) {
            targets.forEach { try { it.recycle() } catch (_: Throwable) { } }
            completion(false)
            return
        }
        if (uniqueTargets.size == 1) {
            val target = uniqueTargets.single()
            val alreadyCorrect = step.actionType == "TOGGLE" && step.isChecked != null &&
                target.isCheckable && target.isChecked == step.isChecked
            val clicked = alreadyCorrect || target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            targets.forEach { try { it.recycle() } catch (_: Throwable) { } }
            if (clicked) {
                // Allow the portal's page transition/DOM update to settle before the next action.
                handler.postDelayed({ completion(true) }, PORTAL_ACTION_SETTLE_MS)
            } else if (step.path.isNotEmpty()) {
                dispatchRecordedGestureWithRetry(step, 0, completion)
            } else {
                completion(false)
            }
            return
        }
        targets.forEach { try { it.recycle() } catch (_: Throwable) { } }

        if (step.path.isNotEmpty()) {
            dispatchRecordedGestureWithRetry(step, 0, completion)
        } else {
            dispatchRecordedTapWithRetry(step, 0, completion)
        }
    }

    private fun dispatchRecordedGestureWithRetry(
        step: PortalClickStep,
        attempt: Int,
        completion: (Boolean) -> Unit
    ) {
        val currentRotation = try { windowManager?.defaultDisplay?.rotation ?: step.displayRotation }
            catch (_: Exception) { step.displayRotation }
        val gesture = buildGestureDescription(step.path, step.durationMs, step.displayRotation, currentRotation)
        if (gesture == null) {
            completion(false)
            return
        }
        dispatchGestureWithRetry(gesture, attempt, completion)
    }

    private fun dispatchRecordedTapWithRetry(
        step: PortalClickStep,
        attempt: Int,
        completion: (Boolean) -> Unit
    ) {
        if (step.xNorm !in 0f..1f || step.yNorm !in 0f..1f) {
            completion(false)
            return
        }
        val point = PortalGesturePoint(step.xNorm, step.yNorm, 0L, 0)
        val currentRotation = try { windowManager?.defaultDisplay?.rotation ?: step.displayRotation }
            catch (_: Exception) { step.displayRotation }
        val gesture = buildGestureDescription(listOf(point), 90L, step.displayRotation, currentRotation)
        if (gesture == null) {
            completion(false)
            return
        }
        dispatchGestureWithRetry(gesture, attempt, completion)
    }

    /**
     * MIT SpeedClicker-inspired dispatch discipline: bounded retries, increasing backoff,
     * callback timeout protection and no replay backlog after an OEM drops a callback.
     */
    private fun dispatchGestureWithRetry(
        gesture: GestureDescription,
        attempt: Int,
        completion: (Boolean) -> Unit
    ) {
        if (attempt >= MAX_GESTURE_DISPATCH_ATTEMPTS) {
            completion(false)
            return
        }
        val settled = AtomicBoolean(false)
        var timeout: Runnable? = null
        val settle: (Boolean) -> Unit = { succeeded ->
            if (settled.compareAndSet(false, true)) {
                timeout?.let(handler::removeCallbacks)
                if (succeeded) {
                    completion(true)
                } else if (attempt + 1 < MAX_GESTURE_DISPATCH_ATTEMPTS) {
                    val backoff = GESTURE_RETRY_DELAYS_MS[
                        attempt.coerceIn(0, GESTURE_RETRY_DELAYS_MS.lastIndex)
                    ]
                    handler.postDelayed({ dispatchGestureWithRetry(gesture, attempt + 1, completion) }, backoff)
                } else {
                    completion(false)
                }
            }
        }
        timeout = Runnable { settle(false) }
        val accepted = try {
            dispatchGesture(
                gesture,
                object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(description: GestureDescription?) = settle(true)
                    override fun onCancelled(description: GestureDescription?) = settle(false)
                },
                handler
            )
        } catch (_: Throwable) {
            false
        }
        if (!accepted) {
            settle(false)
        } else {
            timeout?.let { handler.postDelayed(it, GESTURE_CALLBACK_TIMEOUT_MS) }
        }
    }

    private fun buildGestureDescription(
        points: List<PortalGesturePoint>,
        requestedDurationMs: Long,
        sourceRotation: Int,
        currentRotation: Int
    ): GestureDescription? {
        if (points.isEmpty()) return null
        val groups = points.groupBy { it.pointerId }.values
        val maxStrokes = GestureDescription.getMaxStrokeCount()
        if (groups.isEmpty() || groups.size > maxStrokes) return null

        val maxDuration = GestureDescription.getMaxGestureDuration().toLong().coerceAtLeast(40L)
        val minTime = points.minOf { it.timeMs }
        val maxTime = maxOf(points.maxOf { it.timeMs }, minTime + requestedDurationMs.coerceAtLeast(40L))
        val rawSpan = (maxTime - minTime).coerceAtLeast(40L)
        val scale = if (rawSpan > maxDuration) maxDuration.toDouble() / rawSpan.toDouble() else 1.0
        val metrics = resources.displayMetrics
        val builder = GestureDescription.Builder()

        groups.forEach { rawGroup ->
            val group = rawGroup.sortedBy { it.timeMs }
            if (group.isEmpty()) return@forEach
            val path = Path()
            val first = group.first()
            val firstPosition = rotateGesturePoint(first.xNorm, first.yNorm, sourceRotation, currentRotation)
            path.moveTo(firstPosition.first * metrics.widthPixels, firstPosition.second * metrics.heightPixels)
            group.drop(1).forEach { point ->
                val position = rotateGesturePoint(point.xNorm, point.yNorm, sourceRotation, currentRotation)
                path.lineTo(position.first * metrics.widthPixels, position.second * metrics.heightPixels)
            }
            val startMs = ((first.timeMs - minTime) * scale).toLong().coerceAtLeast(0L)
            val groupSpan = (group.last().timeMs - first.timeMs).coerceAtLeast(1L)
            val duration = (groupSpan * scale).toLong().coerceIn(40L, maxDuration)
            if (group.size == 1) path.lineTo(firstPosition.first * metrics.widthPixels, firstPosition.second * metrics.heightPixels)
            builder.addStroke(GestureDescription.StrokeDescription(path, startMs, duration))
        }
        return try { builder.build() } catch (_: Throwable) { null }
    }

    private fun rotateGesturePoint(
        originalX: Float,
        originalY: Float,
        sourceRotation: Int,
        currentRotation: Int
    ): Pair<Float, Float> {
        var x = originalX
        var y = originalY
        if (sourceRotation in 0..3 && currentRotation in 0..3) {
            when ((currentRotation - sourceRotation + 4) % 4) {
                1 -> { val oldX = x; x = 1f - y; y = oldX }
                2 -> { x = 1f - x; y = 1f - y }
                3 -> { val oldX = x; x = y; y = 1f - oldX }
            }
        }
        return x.coerceIn(0f, 1f) to y.coerceIn(0f, 1f)
    }

    private fun findTargetsForText(root: AccessibilityNodeInfo, text: String): MutableList<AccessibilityNodeInfo> {
        val matches = try { root.findAccessibilityNodeInfosByText(text) } catch (_: Throwable) { emptyList() }
        val targets = mutableListOf<AccessibilityNodeInfo>()
        matches.forEach { match ->
            var candidate = AccessibilityNodeInfo.obtain(match)
            for (depth in 0 until 5) {
                if (candidate.isClickable && candidate.isEnabled) break
                val parent = candidate.parent ?: break
                candidate.recycle()
                candidate = parent
            }
            if (candidate.isClickable && candidate.isEnabled) targets.add(candidate)
            else candidate.recycle()
        }
        matches.forEach { try { it.recycle() } catch (_: Throwable) { } }
        return targets
    }

    private fun isWifiValidated(): Boolean {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        return cm.allNetworks.any { network ->
            val caps = cm.getNetworkCapabilities(network)
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
    }

    private fun isWifiCaptivePortal(): Boolean {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        return cm.allNetworks.any { network ->
            val caps = cm.getNetworkCapabilities(network)
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
        }
    }

    private fun collectText(node: AccessibilityNodeInfo): String {
        val output = StringBuilder()
        node.text?.let { output.append(it).append(' ') }
        node.contentDescription?.let { output.append(it).append(' ') }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            try { output.append(collectText(child)) } finally { child.recycle() }
        }
        return output.toString()
    }

    private fun notifyPortalDetected() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastAlertElapsedMs < ALERT_COOLDOWN_MS) return
        lastAlertElapsedMs = now
        notifyStatus("A captive portal was detected on your recorded Wi-Fi. Tap to open Maino WiFi Pilot.")
    }

    private fun notifyStatus(message: String) {
        val openApp = PendingIntent.getActivity(
            this, 73,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Maino WiFi Pilot • Captive portal")
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
        try {
            getSystemService(NotificationManager::class.java).notify(PORTAL_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) { }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Wi-Fi portal automation", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Captive portal detection and login replay status" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onInterrupt() { handler.removeCallbacksAndMessages(null); portalReplayWatchdog = null; replaying=false }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        portalReplayWatchdog = null
        gestureCaptureOverlay?.hide()
        gestureCaptureOverlay = null
        removeRecorderOverlay()
        if(receiverRegistered) { try { unregisterReceiver(recorderCommandReceiver) } catch(_:Exception) { }; receiverRegistered=false }
        if (wifiCallbackRegistered) {
            try {
                (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager)
                    .unregisterNetworkCallback(wifiValidationCallback)
            } catch (_: Exception) { }
            wifiCallbackRegistered = false
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_REFRESH_RECORDER = "za.co.wifipilot.ai.action.REFRESH_PORTAL_RECORDER"
        const val ACTION_STOP_RECORDER = "za.co.wifipilot.ai.action.STOP_PORTAL_RECORDER"
        const val ACTION_PORTAL_UI_READY = "za.co.wifipilot.ai.action.PORTAL_UI_READY"
        const val ACTION_PORTAL_UI_CLOSED = "za.co.wifipilot.ai.action.PORTAL_UI_CLOSED"
        private const val CHANNEL_ID = "maino_wifi_portal_alerts"
        private const val PORTAL_NOTIFICATION_ID = 74
        private const val ALERT_COOLDOWN_MS = 120_000L
        private const val REPLAY_RETRY_COOLDOWN_MS = 30_000L
        private const val PORTAL_UI_WAIT_TIMEOUT_MS = 45_000L
        private const val PORTAL_UI_POLL_INTERVAL_MS = 700L
        private const val PORTAL_ACTION_SETTLE_MS = 500L
        private const val PORTAL_STATE_POLL_INTERVAL_MS = 250L
        private const val PORTAL_STATE_WAIT_TIMEOUT_MS = 1_800L
        private const val MAX_GESTURE_DISPATCH_ATTEMPTS = 4
        private const val GESTURE_CALLBACK_TIMEOUT_MS = 2_500L
        private val GESTURE_RETRY_DELAYS_MS = longArrayOf(120L, 260L, 520L)
    }
}
