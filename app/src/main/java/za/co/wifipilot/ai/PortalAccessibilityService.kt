package za.co.wifipilot.ai

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Detection-only service. It never clicks or submits forms.
 * A notification alerts the user when visible page text resembles a captive portal.
 * Automated replay will require a user-approved domain profile and encrypted secrets.
 */
class PortalAccessibilityService : AccessibilityService() {
    private var lastAlertElapsedMs = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        createNotificationChannel()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val root = rootInActiveWindow ?: return
        try {
            val pageText = collectText(root).lowercase()
            val likelyPortal = PORTAL_MARKERS.any(pageText::contains)
            if (likelyPortal) notifyPortalDetected()
        } finally {
            root.recycle()
        }
    }

    private fun notifyPortalDetected() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastAlertElapsedMs < ALERT_COOLDOWN_MS) return
        lastAlertElapsedMs = now

        val openApp = PendingIntent.getActivity(
            this,
            73,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("Wi-Fi sign-in may be required")
            .setContentText("A captive-portal sign-in page was detected. Tap to open Maino WiFi Pilot.")
            .setStyle(Notification.BigTextStyle().bigText(
                "Maino detected text commonly used on Wi-Fi sign-in pages. Review the page and complete sign-in yourself. No buttons were pressed and no credentials were submitted."
            ))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()

        try {
            getSystemService(NotificationManager::class.java).notify(PORTAL_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Android 13+ notification permission may not have been granted.
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Wi-Fi portal alerts",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts when a Wi-Fi sign-in page may need attention"
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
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

    override fun onInterrupt() = Unit

    companion object {
        private const val CHANNEL_ID = "maino_wifi_portal_alerts"
        private const val PORTAL_NOTIFICATION_ID = 74
        private const val ALERT_COOLDOWN_MS = 120_000L
        private val PORTAL_MARKERS = listOf(
            "sign in to network", "captive portal", "log in to",
            "terms and conditions", "connect to wi-fi"
        )
    }
}
