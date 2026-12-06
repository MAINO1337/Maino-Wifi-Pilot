package za.co.wifipilot.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder

/**
 * Event-driven observer for both the active default route and Wi-Fi transport.
 *
 * It intentionally does not poll or run repeated scans. Android owns saved-network
 * selection, authentication and association; third-party apps cannot force-join an
 * arbitrary saved SSID on modern Android.
 */
class NetworkWatchService : Service() {
    private lateinit var connectivity: ConnectivityManager
    private var defaultRegistered = false
    private var wifiRegistered = false

    private val defaultCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateNotification("Default network available — checking internet")
        }

        override fun onLost(network: Network) {
            updateNotification("Default network lost — waiting for Android recovery")
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val captive = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
            if (validated) {
                updateNotification("Internet verified")
            } else if (captive) {
                updateNotification("Captive portal detected — login automation not enabled yet")
            } else {
                updateNotification("Network connected — internet not verified")
            }
        }

        override fun onUnavailable() {
            updateNotification("No default network available")
        }
    }

    // This callback still observes Wi-Fi when Android has fallen back to mobile data.
    private val wifiCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateNotification("Wi-Fi link detected — checking internet")
        }

        override fun onLost(network: Network) {
            updateNotification("Wi-Fi link lost — Android saved-network recovery is in control")
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            val captive = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
            when {
                captive -> updateNotification("Wi-Fi connected — captive portal detected")
                validated -> updateNotification("Wi-Fi connected — internet verified")
                else -> updateNotification("Wi-Fi connected — internet not verified")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("Event-driven Wi-Fi monitoring active"))
        connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        connectivity.registerDefaultNetworkCallback(defaultCallback)
        defaultRegistered = true

        val wifiRequest = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        connectivity.registerNetworkCallback(wifiRequest, wifiCallback)
        wifiRegistered = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Maino WiFi Pilot",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(message: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        return builder.setContentTitle(getString(R.string.app_name))
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_sys_wifi)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(message))
    }

    override fun onDestroy() {
        if (defaultRegistered) {
            try { connectivity.unregisterNetworkCallback(defaultCallback) } catch (_: Exception) { }
            defaultRegistered = false
        }
        if (wifiRegistered) {
            try { connectivity.unregisterNetworkCallback(wifiCallback) } catch (_: Exception) { }
            wifiRegistered = false
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "maino_wifi_pilot_monitor"
        private const val NOTIFICATION_ID = 41
    }
}
