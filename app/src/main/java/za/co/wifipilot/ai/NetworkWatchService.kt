package za.co.wifipilot.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.provider.Settings

/**
 * Event-driven observer for Wi-Fi and the active default route.
 *
 * Android owns association, saved-network selection and mobile-data radio
 * controls. This service monitors both transports and reports the required
 * data policy without pretending it can override system-only controls.
 */
class NetworkWatchService : Service() {
    private lateinit var connectivity: ConnectivityManager
    private var defaultRegistered = false
    private var wifiRegistered = false
    @Volatile private var wifiState = SmartConnectivityPolicy.WifiState.DISCONNECTED

    private val defaultCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateNotification()
        }

        override fun onLost(network: Network) {
            updateNotification()
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            updateNotification()
        }

        override fun onUnavailable() {
            updateNotification()
        }
    }

    // This callback continues to observe Wi-Fi if Android selects cellular as default.
    private val wifiCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            wifiState = SmartConnectivityPolicy.WifiState.NO_INTERNET
            updateNotification()
        }

        override fun onLost(network: Network) {
            wifiState = SmartConnectivityPolicy.WifiState.DISCONNECTED
            updateNotification()
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            wifiState = when {
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) ->
                    SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ->
                    SmartConnectivityPolicy.WifiState.INTERNET_OK
                else -> SmartConnectivityPolicy.WifiState.NO_INTERNET
            }
            updateNotification()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("Starting smart connectivity guard"))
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
        val settingsIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        val settingsPendingIntent = PendingIntent.getActivity(
            this,
            42,
            settingsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        return builder.setContentTitle(getString(R.string.app_name))
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_sys_wifi)
            .setOngoing(true)
            .setContentIntent(settingsPendingIntent)
            .addAction(
                Notification.Action.Builder(
                    null,
                    "Internet controls",
                    settingsPendingIntent
                ).build()
            )
            .build()
    }

    private fun updateNotification() {
        val decision = SmartConnectivityPolicy.evaluate(wifiState)
        val defaultNetwork = connectivity.activeNetwork
        val defaultCaps = defaultNetwork?.let { connectivity.getNetworkCapabilities(it) }
        val cellularIsDefault = defaultCaps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val route = if (cellularIsDefault) " • Android is routing through mobile data" else ""
        val systemControl = " • automatic mobile-data toggle unavailable to ordinary apps"
        val message = decision.message + route + systemControl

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
