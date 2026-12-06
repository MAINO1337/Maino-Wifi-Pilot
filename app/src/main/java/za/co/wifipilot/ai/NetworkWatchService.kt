package za.co.wifipilot.ai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors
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
    @Volatile private var privilegedService: IUserService? = null
    @Volatile private var privilegedBinding = false
    @Volatile private var lastPolicyState: Boolean? = null
    @Volatile private var policyQueued = false
    private val policyExecutor = Executors.newSingleThreadExecutor()

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName("za.co.wifipilot.ai", PrivilegedUserService::class.java.name)
    ).daemon(false).processNameSuffix("networkguard").debuggable(true).version(1)

    private val userServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            privilegedService = IUserService.Stub.asInterface(binder)
            privilegedBinding = false
            lastPolicyState = null
            applyMobileDataPolicy()
            updateNotification()
        }
        override fun onServiceDisconnected(name: ComponentName) {
            privilegedService = null
            privilegedBinding = false
            updateNotification()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener { bindPrivilegedService() }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        privilegedService = null
        privilegedBinding = false
        lastPolicyState = null
        updateNotification()
    }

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

        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            bindPrivilegedService()
        } catch (_: Throwable) { }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_REFRESH_PRIVILEGED_ACCESS) {
            lastPolicyState = null
            bindPrivilegedService()
        }
        return START_STICKY
    }

    private fun bindPrivilegedService() {
        if (privilegedService != null || privilegedBinding) return
        val ready = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        if (!ready) return
        val granted = try { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED } catch (_: Throwable) { false }
        if (!granted) {
            updateNotification()
            return
        }
        privilegedBinding = true
        try { Shizuku.bindUserService(userServiceArgs, userServiceConnection) }
        catch (_: Throwable) { privilegedBinding = false; updateNotification() }
    }

    private fun applyMobileDataPolicy() {
        val service = privilegedService ?: return
        val wifiValidated = wifiState == SmartConnectivityPolicy.WifiState.INTERNET_OK
        synchronized(this) {
            if (lastPolicyState == wifiValidated || policyQueued) return
            policyQueued = true
        }
        policyExecutor.execute {
            try {
                val report = service.applyMobileDataPolicy(wifiValidated)
                // Remember the attempted state even if read-back is unavailable, preventing command loops.
                lastPolicyState = wifiValidated
                val confirmed = report.contains("setting_readback=MATCH")
                getSystemService(NotificationManager::class.java).notify(
                    NOTIFICATION_ID,
                    buildNotification(
                        if (confirmed) "Mobile data policy applied • setting read-back matched"
                        else "Mobile data policy attempted • device did not confirm the setting"
                    )
                )
            } catch (_: Throwable) {
                privilegedService = null
                privilegedBinding = false
                lastPolicyState = null
            } finally {
                synchronized(this) { policyQueued = false }
                if ((wifiState == SmartConnectivityPolicy.WifiState.INTERNET_OK) != lastPolicyState) {
                    applyMobileDataPolicy()
                }
            }
        }
    }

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

        val builder = Notification.Builder(this, CHANNEL_ID)
        return builder.setContentTitle(getString(R.string.app_name))
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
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
        val systemControl = if (privilegedService != null) " • Shizuku policy active" else " • waiting for Shizuku authorisation"
        val message = decision.message + route + systemControl

        val shizukuStatus = when {
            privilegedService != null -> " • ADB automation connected"
            (try { Shizuku.pingBinder() } catch (_: Throwable) { false }) -> " • Shizuku permission/service required"
            else -> " • Shizuku unavailable"
        }
        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(message + shizukuStatus))
        applyMobileDataPolicy()
    }

    override fun onDestroy() {
        try { Shizuku.removeBinderReceivedListener(binderReceivedListener) } catch (_: Throwable) { }
        try { Shizuku.removeBinderDeadListener(binderDeadListener) } catch (_: Throwable) { }
        if (privilegedBinding || privilegedService != null) {
            try { Shizuku.unbindUserService(userServiceArgs, userServiceConnection, true) } catch (_: Throwable) { }
        }
        policyExecutor.shutdownNow()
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
        const val ACTION_REFRESH_PRIVILEGED_ACCESS = "za.co.wifipilot.ai.REFRESH_PRIVILEGED_ACCESS"
    }
}
