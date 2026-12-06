package za.co.wifipilot.ai

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Records click selectors and timing only, then can replay them on the same
 * Wi-Fi SSID when the user has explicitly enabled auto replay.
 *
 * Android must present the captive-portal UI (or the user must open it).
 * Accessibility cannot safely operate an invisible browser in the background.
 */
class PortalAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var store: PortalWorkflowStore
    private val recordedSteps = mutableListOf<PortalClickStep>()
    private var recordingPackage: String? = null
    private var lastRecordedClickAt = 0L
    private var replaying = false
    private var replayedThisSession = false
    private var lastReplayAttemptElapsedMs = 0L
    private var lastAlertElapsedMs = 0L
    private var wifiCallbackRegistered = false
    private val wifiValidationCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: android.net.Network, caps: NetworkCapabilities) {
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                replayedThisSession = false
            } else if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) &&
                ::store.isInitialized && store.isCurrentWifiProfile(this@PortalAccessibilityService)) {
                notifyPortalDetected()
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        store = PortalWorkflowStore(this)
        createNotificationChannel()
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
        if (event == null || !::store.isInitialized) return
        val root = rootInActiveWindow ?: return
        try {
            val pageText = collectText(root)
            val likelyPortal = PortalTextDetector.isLikelyPortal(pageText)
            val sameWifi = store.isCurrentWifiProfile(this)

            if (store.recordingArmed && sameWifi && likelyPortal && recordingPackage == null) {
                recordingPackage = event.packageName?.toString()
                recordedSteps.clear()
                lastRecordedClickAt = 0L
                notifyStatus("Recording portal button presses. Complete the login, then return to Maino and stop recording.")
            }

            if (store.recordingArmed && sameWifi && recordingPackage != null &&
                event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED &&
                event.packageName?.toString() == recordingPackage) {
                recordClick(event)
            }

            val wifiValidated = isWifiValidated()
            if (wifiValidated) {
                replayedThisSession = false
                if (!store.recordingArmed && recordedSteps.isNotEmpty()) {
                    recordedSteps.clear()
                    recordingPackage = null
                }
            }

            if (!wifiValidated && likelyPortal && sameWifi) {
                if (store.autoReplayEnabled && !store.recordingArmed &&
                    !replayedThisSession && !replaying &&
                    SystemClock.elapsedRealtime() - lastReplayAttemptElapsedMs >= REPLAY_RETRY_COOLDOWN_MS &&
                    store.loadSteps().isNotEmpty()) {
                    replayedThisSession = true
                    lastReplayAttemptElapsedMs = SystemClock.elapsedRealtime()
                    startReplay(store.loadSteps(), 0)
                } else if (!store.autoReplayEnabled) {
                    notifyPortalDetected()
                }
            }
        } finally {
            root.recycle()
        }
    }

    private fun recordClick(event: AccessibilityEvent) {
        if (recordedSteps.size >= PortalWorkflowCodec.MAX_STEPS) return
        val node = event.source ?: return
        try {
            val className = node.className?.toString().orEmpty()
            // Never record editable controls: no typed values or credentials.
            if (className.contains("EditText", ignoreCase = true) ||
                node.isEditable || className.contains("Password", ignoreCase = true)) return

            val text = node.text?.toString()?.trim().orEmpty()
            val description = node.contentDescription?.toString()?.trim().orEmpty()
            val label = text.ifBlank { description }
            val viewId = node.viewIdResourceName.orEmpty()
            if (label.isBlank() && viewId.isBlank()) return

            val now = event.eventTime.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
            val delay = if (lastRecordedClickAt == 0L) 0L else (now - lastRecordedClickAt).coerceIn(0L, 30_000L)
            recordedSteps += PortalClickStep(delay, viewId, label, className)
            store.saveDraftSteps(recordedSteps)
            lastRecordedClickAt = now
        } finally {
            node.recycle()
        }
    }

    private fun startReplay(steps: List<PortalClickStep>, index: Int) {
        if (index >= steps.size) {
            replaying = false
            notifyStatus("Portal login sequence replayed. Waiting for Android to validate Wi-Fi internet.")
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
            try {
                val clicked = clickRecordedTarget(root, step)
                if (!clicked) {
                    replaying = false
                    replayedThisSession = false
                    notifyStatus("Portal replay stopped: a recorded button could not be matched safely.")
                    return@postDelayed
                }
            } finally {
                root.recycle()
            }
            startReplay(steps, index + 1)
        }, step.delayMs.coerceIn(0L, 30_000L))
    }

    private fun clickRecordedTarget(root: AccessibilityNodeInfo, step: PortalClickStep): Boolean {
        val matches = mutableListOf<AccessibilityNodeInfo>()
        if (step.viewId.isNotBlank()) {
            try { matches.addAll(root.findAccessibilityNodeInfosByViewId(step.viewId)) } catch (_: Throwable) { }
        }
        if (matches.isEmpty() && step.text.isNotBlank()) {
            try { matches.addAll(root.findAccessibilityNodeInfosByText(step.text)) } catch (_: Throwable) { }
        }
        val clickable = matches.filter { it.isClickable && it.isEnabled }
        val success = if (clickable.size == 1) {
            clickable.single().performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } else false
        matches.forEach { try { it.recycle() } catch (_: Throwable) { } }
        return success
    }

    private fun isWifiValidated(): Boolean {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        return cm.allNetworks.any { network ->
            val caps = cm.getNetworkCapabilities(network)
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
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
        val internetIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(android.provider.Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
        } else {
            Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val openInternetPanel = PendingIntent.getActivity(
            this, 74, internetIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Maino WiFi Pilot • Captive portal")
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setContentIntent(openApp)
            .addAction(Notification.Action.Builder(null, "Open Internet controls", openInternetPanel).build())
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

    override fun onInterrupt() {
        handler.removeCallbacksAndMessages(null)
        replaying = false
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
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
        private const val CHANNEL_ID = "maino_wifi_portal_alerts"
        private const val PORTAL_NOTIFICATION_ID = 74
        private const val ALERT_COOLDOWN_MS = 120_000L
        private const val REPLAY_RETRY_COOLDOWN_MS = 30_000L
    }
}
