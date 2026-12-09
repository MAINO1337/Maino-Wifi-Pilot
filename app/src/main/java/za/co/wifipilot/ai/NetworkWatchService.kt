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
import android.net.LinkProperties
import android.net.NetworkRequest
import java.net.HttpURLConnection
import java.net.URL
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import rikka.shizuku.Shizuku
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import android.provider.Settings

/**
 * Event-driven Wi-Fi observer. A short loss is given a 15-second grace window
 * before enabling mobile data. Validated Wi-Fi immediately cancels the window.
 * Android remains responsible for Wi-Fi association and network selection.
 */
class NetworkWatchService : Service() {
    private lateinit var connectivity: ConnectivityManager
    private var defaultRegistered = false
    private var wifiRegistered = false
    @Volatile private var wifiState = SmartConnectivityPolicy.WifiState.DISCONNECTED
    @Volatile private var privilegedService: IUserService? = null
    @Volatile private var privilegedBinder: IBinder? = null
    @Volatile private var privilegedDeathRecipient: IBinder.DeathRecipient? = null
    @Volatile private var privilegedBinding = false
    @Volatile private var privilegedBindStartedAtMs = 0L
    @Volatile private var lastPolicyState: Boolean? = null
    @Volatile private var policyQueued = false
    private val policyExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val linkGuard = SmartLinkGuard(GRACE_PERIOD_MS)
    private val wifiNetworks = ConcurrentHashMap<Network, SmartConnectivityPolicy.WifiState>()
    // One bounded, network-bound HTTP probe per Wi-Fi Network. It never falls back to cellular.
    private val portalProbeExecutor = Executors.newFixedThreadPool(2)
    private val portalProbeInFlight = ConcurrentHashMap.newKeySet<Network>()
    private val dnsProbeExecutor = Executors.newSingleThreadExecutor()
    private val dnsProbeInFlight = ConcurrentHashMap.newKeySet<Network>()
    private val keepAliveExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var keepAliveInFlight = false
    private val wifiRadioRecoveryInFlight = AtomicBoolean(false)
    private val keepAliveRunnable = object : Runnable {
        override fun run() {
            if (!isWifiStabilizerEnabled()) return
            runWifiKeepAlive()
            val interval = WifiStabilizerEngine.intervalFor(wifiState)
            if (interval > 0L) mainHandler.postDelayed(this, interval)
        }
    }

    private val dataFallbackRunnable = Runnable {
        scheduleMobileDataPolicy()
        updateNotification()
    }
    @Volatile private var retryWifiValidated: Boolean? = null
    private val policyRetryRunnable = Runnable {
        retryWifiValidated?.let { applyMobileDataPolicy(it) }
    }

    private val linkSampleRunnable = object : Runnable {
        override fun run() {
            if (::connectivity.isInitialized) publishWifiTelemetry()
            mainHandler.postDelayed(this, LINK_SAMPLE_TICK_MS)
        }
    }

    // Recover the privileged bridge after a delayed Shizuku start or daemon restart.
    private val shizukuRetryRunnable = object : Runnable {
        override fun run() {
            if (isPrivilegedAutomationEnabled() && privilegedService == null) {
                if (privilegedBinding &&
                    SystemClock.elapsedRealtime() - privilegedBindStartedAtMs >= SHIZUKU_BIND_TIMEOUT_MS) {
                    // Detach a timed-out bind before retrying, preventing stale registrations.
                    try { Shizuku.unbindUserService(userServiceArgs, userServiceConnection, true) } catch (_: Throwable) { }
                    clearPrivilegedBridge()
                    publishRuntimeStatus("BRIDGE_BIND_TIMEOUT")
                    updateNotification()
                }
                bindPrivilegedService()
            }
            mainHandler.postDelayed(this, SHIZUKU_RETRY_MS)
        }
    }

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName("za.co.wifipilot.ai", PrivilegedUserService::class.java.name)
    ).daemon(false).tag("maino-network-guard").processNameSuffix("networkguard").debuggable(false).version(5)

    private val userServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            clearPrivilegedBridge()
            privilegedBinder = binder
            privilegedService = IUserService.Stub.asInterface(binder)
            privilegedBinding = false
            lastPolicyState = null
            val recipient = IBinder.DeathRecipient {
                if (privilegedBinder === binder) {
                    clearPrivilegedBridge(binder)
                    publishRuntimeStatus("USER_SERVICE_BINDER_DIED")
                    mainHandler.post {
                        updateNotification()
                        scheduleShizukuReconnect()
                    }
                }
            }
            privilegedDeathRecipient = recipient
            try {
                binder.linkToDeath(recipient, 0)
                publishRuntimeStatus("BRIDGE_CONNECTED")
                scheduleMobileDataPolicy()
                updateNotification()
            } catch (_: Throwable) {
                clearPrivilegedBridge(binder)
                publishRuntimeStatus("BRIDGE_LINK_TO_DEATH_FAILED")
                scheduleShizukuReconnect()
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            clearPrivilegedBridge()
            publishRuntimeStatus("BRIDGE_DISCONNECTED")
            updateNotification()
            scheduleShizukuReconnect()
        }
    }

    /** Clears only the expected UserService Binder, avoiding stale death callbacks. */
    private fun clearPrivilegedBridge(expectedBinder: IBinder? = null) {
        val current = privilegedBinder
        if (expectedBinder != null && current !== expectedBinder) return
        val recipient = privilegedDeathRecipient
        privilegedBinder = null
        privilegedDeathRecipient = null
        privilegedService = null
        privilegedBinding = false
        lastPolicyState = null
        if (current != null && recipient != null) {
            try { current.unlinkToDeath(recipient, 0) } catch (_: Throwable) { }
        }
    }

    private fun scheduleShizukuReconnect() {
        if (!isPrivilegedAutomationEnabled()) return
        mainHandler.removeCallbacks(shizukuRetryRunnable)
        mainHandler.postDelayed(shizukuRetryRunnable, SHIZUKU_RECONNECT_DELAY_MS)
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener { if (isPrivilegedAutomationEnabled()) bindPrivilegedService() }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        clearPrivilegedBridge()
        publishRuntimeStatus("SHIZUKU_BINDER_LOST")
        updateNotification()
        scheduleShizukuReconnect()
    }

    private val defaultCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = updateNotification()
        override fun onLost(network: Network) = updateNotification()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = updateNotification()
        override fun onUnavailable() = updateNotification()
    }

    // Track every Wi-Fi Network independently: losing an old network must not
    // overwrite a newer Wi-Fi connection that is still present.
    private val wifiCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            wifiNetworks[network] = SmartConnectivityPolicy.WifiState.NO_INTERNET
            recomputeWifiState()
        }

        override fun onLost(network: Network) {
            wifiNetworks.remove(network)
            dnsProbeInFlight.remove(network)
            recomputeWifiState()
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val previousNetworkState = wifiNetworks[network]
                ?: SmartConnectivityPolicy.WifiState.DISCONNECTED
            val state = when {
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) ->
                    SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ->
                    SmartConnectivityPolicy.WifiState.INTERNET_OK
                else -> SmartConnectivityPolicy.WifiState.NO_INTERNET
            }
            wifiNetworks[network] = state
            publishLinkDiagnostics(network)
            // A second validated Wi-Fi Network must not mask this portal transition.
            if (state == SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL) {
                mainHandler.post { handleCaptivePortalDetected(previousNetworkState, network) }
            }
            recomputeWifiState(network)
            if (state == SmartConnectivityPolicy.WifiState.NO_INTERNET) {
                probeForCaptivePortal(network)
            }
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            publishLinkDiagnostics(network, linkProperties)
        }
    }

    /**
     * Persist a reasoned diagnosis from Android's Wi-Fi link properties.
     * This is diagnostic only; it never changes network settings.
     */
    private fun publishLinkDiagnostics(network: Network, supplied: LinkProperties? = null) {
        val caps = connectivity.getNetworkCapabilities(network) ?: return
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return
        val properties = supplied ?: connectivity.getLinkProperties(network) ?: return
        val hasUsableAddress = properties.linkAddresses.any { link ->
            val address = link.address
            !address.isAnyLocalAddress && !address.isLoopbackAddress && !address.isLinkLocalAddress
        }
        val prefs = getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE)
        val now = SystemClock.elapsedRealtime()
        val dnsSampleElapsed = prefs.getLong("wifi_dns_probe_updated_elapsed", -1L)
        val dnsSampleNetwork = prefs.getLong("wifi_dns_probe_network_handle", -1L)
        val dnsSampleFresh = dnsSampleNetwork == network.networkHandle &&
            dnsSampleElapsed >= 0L && now >= dnsSampleElapsed &&
            now - dnsSampleElapsed <= DNS_PROBE_FRESHNESS_MS
        val dnsSucceeded = if (dnsSampleFresh) when (prefs.getString("wifi_dns_probe_result", null)) {
            "RESOLVED" -> true
            "FAILED_CONFIRMED" -> false
            else -> null
        } else null
        val isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val isPortal = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
        val hasDns = properties.dnsServers.isNotEmpty()
        val hasDefaultRoute = properties.routes.any { it.isDefaultRoute }
        val fault = WifiLinkFaultClassifier.classify(
            hasWifiTransport = true,
            hasInternetCapability = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            isValidated = isValidated,
            isCaptivePortal = isPortal,
            hasUsableIpAddress = hasUsableAddress,
            hasDnsServers = hasDns,
            hasDefaultRoute = hasDefaultRoute,
            dnsResolutionSucceeded = dnsSucceeded
        )
        prefs.edit()
            .putString("wifi_link_fault", fault.name)
            .putLong("wifi_link_fault_updated_elapsed", now)
            .apply()
        if (!isValidated && !isPortal && hasUsableAddress && hasDns && hasDefaultRoute) {
            probeDnsForNetwork(network)
        }
    }

    /**
     * DNS lookup is explicitly bound to this Wi-Fi Network. Two consecutive
     * failures are required before reporting a resolver fault; one timeout is
     * inconclusive. No hostname or IP address is persisted.
     */
    private fun probeDnsForNetwork(network: Network) {
        if (!wifiNetworks.containsKey(network) ||
            wifiNetworks[network] != SmartConnectivityPolicy.WifiState.NO_INTERNET) return
        val prefs = getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE)
        val now = SystemClock.elapsedRealtime()
        val last = prefs.getLong("wifi_dns_probe_last_attempt_elapsed", -1L)
        val previousNetwork = prefs.getLong("wifi_dns_probe_network_handle", -1L)
        if (previousNetwork != network.networkHandle) {
            prefs.edit()
                .putInt("wifi_dns_probe_failure_streak", 0)
                .putString("wifi_dns_probe_result", "INCONCLUSIVE")
                .putLong("wifi_dns_probe_network_handle", network.networkHandle)
                .apply()
        }
        if (previousNetwork == network.networkHandle && last >= 0L &&
            now >= last && now - last < DNS_PROBE_INTERVAL_MS) return
        if (!dnsProbeInFlight.add(network)) return
        prefs.edit()
            .putLong("wifi_dns_probe_last_attempt_elapsed", now)
            .putLong("wifi_dns_probe_network_handle", network.networkHandle)
            .apply()
        dnsProbeExecutor.execute {
            val resolved = try {
                network.getAllByName(DNS_PROBE_HOSTNAME).isNotEmpty()
            } catch (_: Exception) { false }
            if (wifiNetworks.containsKey(network) &&
                wifiNetworks[network] == SmartConnectivityPolicy.WifiState.NO_INTERNET) {
                val current = getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE)
                val previousFailures = current.getInt("wifi_dns_probe_failure_streak", 0)
                val failures = if (resolved) 0 else (previousFailures + 1).coerceAtMost(10)
                current.edit()
                    .putString("wifi_dns_probe_result", when {
                        resolved -> "RESOLVED"
                        failures >= DNS_FAILURES_TO_CONFIRM -> "FAILED_CONFIRMED"
                        else -> "INCONCLUSIVE"
                    })
                    .putInt("wifi_dns_probe_failure_streak", failures)
                    .putLong("wifi_dns_probe_updated_elapsed", SystemClock.elapsedRealtime())
                    .apply()
                publishLinkDiagnostics(network)
            }
            dnsProbeInFlight.remove(network)
            if (wifiNetworks[network] == SmartConnectivityPolicy.WifiState.NO_INTERNET) {
                mainHandler.postDelayed({
                    if (wifiNetworks[network] == SmartConnectivityPolicy.WifiState.NO_INTERNET) {
                        probeDnsForNetwork(network)
                    }
                }, DNS_PROBE_INTERVAL_MS)
            }
        }
    }

    /**
     * Fallback portal detector adapted from established captive-portal clients:
     * issue a tiny HTTPS 204 probe on the specific Wi-Fi Network. Network.openConnection
     * pins the socket to that network, so mobile-data routing cannot produce a false pass.
     * Only redirects/intercepted responses promote the link to CAPTIVE_PORTAL; a 204
     * never overrides Android's own VALIDATED capability.
     */
    private fun probeForCaptivePortal(network: Network) {
        if (!portalProbeInFlight.add(network)) return
        portalProbeExecutor.execute {
            try {
                val result = CaptivePortalProbe.probe(network)
                if (result == CaptivePortalProbe.Result.CAPTIVE_PORTAL &&
                    wifiNetworks.containsKey(network) &&
                    wifiNetworks[network] == SmartConnectivityPolicy.WifiState.NO_INTERNET) {
                    val previousNetworkState = wifiNetworks[network]
                        ?: SmartConnectivityPolicy.WifiState.NO_INTERNET
                    wifiNetworks[network] = SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL
                    mainHandler.post { handleCaptivePortalDetected(previousNetworkState, network) }
                    recomputeWifiState(network)
                }
            } catch (_: Throwable) {
                // A timeout, DNS failure or blocked probe is inconclusive; Android's
                // NetworkCapabilities remains the source of truth in that case.
            } finally {
                portalProbeInFlight.remove(network)
                // Keep checking unvalidated Wi-Fi even when the optional Wi-Fi
                // stabiliser/keep-alive feature is disabled. Stop automatically
                // when Android validates the link or a portal is identified.
                if (wifiNetworks[network] == SmartConnectivityPolicy.WifiState.NO_INTERNET) {
                    mainHandler.postDelayed({
                        if (wifiNetworks[network] == SmartConnectivityPolicy.WifiState.NO_INTERNET) {
                            probeForCaptivePortal(network)
                        }
                    }, PORTAL_DETECTION_RETRY_MS)
                }
            }
        }
    }

    private fun recomputeWifiState(portalNetwork: Network? = null) {
        val previousState = wifiState
        wifiState = when {
            wifiNetworks.values.any { it == SmartConnectivityPolicy.WifiState.INTERNET_OK } ->
                SmartConnectivityPolicy.WifiState.INTERNET_OK
            wifiNetworks.values.any { it == SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL } ->
                SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL
            wifiNetworks.isNotEmpty() -> SmartConnectivityPolicy.WifiState.NO_INTERNET
            else -> SmartConnectivityPolicy.WifiState.DISCONNECTED
        }
        if (isWifiStabilizerEnabled()) {
            mainHandler.removeCallbacks(keepAliveRunnable)
            if (wifiState != SmartConnectivityPolicy.WifiState.DISCONNECTED) {
                mainHandler.postDelayed(keepAliveRunnable, 1_000L)
            }
        }
        if (wifiState != previousState) {
            getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE).edit()
                .putString("last_wifi_transition", "${previousState.name} -> ${wifiState.name}")
                .putLong("last_wifi_transition_elapsed", SystemClock.elapsedRealtime())
                .apply()
            if (wifiState == SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL) {
                val affectedNetwork = portalNetwork ?: wifiNetworks.entries.firstOrNull {
                    it.value == SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL
                }?.key
                mainHandler.post { handleCaptivePortalDetected(previousState, affectedNetwork) }
            } else if (wifiState == SmartConnectivityPolicy.WifiState.INTERNET_OK) {
                getSystemService(NotificationManager::class.java).cancel(PORTAL_INTERVENTION_NOTIFICATION_ID)
                getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean("portal_intervention_pending", false)
                    .putLong("portal_intervention_validated_elapsed", SystemClock.elapsedRealtime())
                    .apply()
            }
        }
        publishWifiTelemetry()
        updateNotification()
    }

    /**
     * Manual-intervention fallback, independent of saved gesture workflows.
     * Android 10+ can block activities launched from a background service; in
     * that case the high-priority notification remains the user-visible route.
     */
    private fun handleCaptivePortalDetected(previousState: SmartConnectivityPolicy.WifiState, portalNetwork: Network? = null) {
        val prefs = getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE)
        val now = SystemClock.elapsedRealtime()
        val pending = prefs.getBoolean("portal_intervention_pending", false)
        val last = prefs.getLong("portal_intervention_last_elapsed", -1L)
        if (!PortalInterventionGate.shouldOpen(
                autoOpenEnabled = prefs.getBoolean(PREF_PORTAL_AUTO_OPEN_ENABLED, true),
                interventionPending = pending,
                lastAttemptElapsedMs = last,
                nowElapsedMs = now,
                cooldownMs = PORTAL_INTERVENTION_COOLDOWN_MS
            )) return

        prefs.edit()
            .putBoolean("portal_intervention_pending", true)
            .putLong("portal_intervention_last_elapsed", now)
            .putString("portal_intervention_source", "NETWORK_STATE_TRANSITION")
            .putString("portal_intervention_previous_state", previousState.name)
            .apply()

        val openSignIn = Intent(this, PortalInterventionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .apply {
                (portalNetwork ?: wifiNetworks.entries.firstOrNull {
                    it.value == SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL
                }?.key)?.let { putExtra(PortalInterventionActivity.EXTRA_WIFI_NETWORK, it) }
            }
        val signInPendingIntent = PendingIntent.getActivity(
            this,
            PORTAL_INTERVENTION_REQUEST_CODE,
            openSignIn,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, PORTAL_INTERVENTION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle("Wi-Fi sign-in required")
            .setContentText("Your Wi-Fi portal session may have expired. Open the sign-in page to restore internet.")
            .setStyle(Notification.BigTextStyle().bigText(
                "Your Wi-Fi connection is still present, but internet access is blocked by a captive portal. " +
                    "Open the sign-in page and complete the network's instructions. This works even when no automation is recorded."
            ))
            .setContentIntent(signInPendingIntent)
            .addAction(
                android.R.drawable.ic_menu_view,
                "OPEN WI-FI SIGN-IN",
                signInPendingIntent
            )
            .setCategory(Notification.CATEGORY_ERROR)
            .setPriority(Notification.PRIORITY_HIGH)
            .setAutoCancel(false)
            .build()

        try {
            getSystemService(NotificationManager::class.java)
                .notify(PORTAL_INTERVENTION_NOTIFICATION_ID, notification)
        } catch (_: SecurityException) { }

        // Best-effort foreground launch. If Android's background-activity policy
        // rejects it, the notification action above remains available.
        try {
            startActivity(openSignIn)
            prefs.edit().putBoolean("portal_intervention_launch_attempted", true).apply()
        } catch (_: Exception) {
            prefs.edit().putBoolean("portal_intervention_launch_attempted", false).apply()
        }
    }

    private fun isWifiStabilizerEnabled(): Boolean =
        getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE)
            .getBoolean(PREF_WIFI_STABILIZER_ENABLED, false)

    /** Tiny HTTPS 204 probe pinned to the selected Wi-Fi Network, never cellular. */
    private fun runWifiKeepAlive() {
        if (keepAliveInFlight || wifiNetworks.isEmpty()) return
        val candidate = wifiNetworks.entries.firstOrNull {
            it.value == SmartConnectivityPolicy.WifiState.INTERNET_OK
        }?.key ?: wifiNetworks.entries.firstOrNull {
            it.value == SmartConnectivityPolicy.WifiState.NO_INTERNET
        }?.key ?: return
        keepAliveInFlight = true
        try {
            keepAliveExecutor.execute {
                try {
                    val outcome = try {
                        when (CaptivePortalProbe.probe(candidate)) {
                            CaptivePortalProbe.Result.INTERNET_PROBE_OK -> WifiStabilizerEngine.ProbeOutcome.INTERNET_OK
                            CaptivePortalProbe.Result.CAPTIVE_PORTAL -> WifiStabilizerEngine.ProbeOutcome.CAPTIVE_PORTAL
                            CaptivePortalProbe.Result.INDETERMINATE -> WifiStabilizerEngine.ProbeOutcome.INDETERMINATE
                        }
                    } catch (_: Throwable) {
                        WifiStabilizerEngine.ProbeOutcome.INDETERMINATE
                    }
                    val tracked = wifiNetworks.containsKey(candidate)
                    val prefs = getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE)
                    val previous = prefs.getInt("wifi_keepalive_failure_streak", 0)
                    if (wifiState == SmartConnectivityPolicy.WifiState.INTERNET_OK) {
                        prefs.edit()
                            .putInt("wifi_radio_recovery_attempts_in_window", 0)
                            .putLong("wifi_radio_recovery_window_start_elapsed", -1L)
                            .apply()
                    }
                    val failures = when {
                        !tracked -> previous
                        wifiState == SmartConnectivityPolicy.WifiState.INTERNET_OK -> 0
                        outcome == WifiStabilizerEngine.ProbeOutcome.INTERNET_OK -> 0
                        outcome == WifiStabilizerEngine.ProbeOutcome.CAPTIVE_PORTAL -> previous
                        else -> previous + 1
                    }
                    val assessedState = if (outcome == WifiStabilizerEngine.ProbeOutcome.CAPTIVE_PORTAL)
                        SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL else wifiState
                    val rssi = prefs.getInt("wifi_rssi_dbm", -127)
                    val assessment = if (tracked) WifiStabilizerEngine.assess(assessedState, rssi, failures) else null
                    prefs.edit()
                        .putLong("wifi_keepalive_last_elapsed", SystemClock.elapsedRealtime())
                        .putString("wifi_keepalive_result", if (tracked) outcome.name else "NETWORK_CHANGED_DURING_PROBE")
                        .putInt("wifi_keepalive_failure_streak", failures)
                        .putString("wifi_stabilizer_action", assessment?.action?.name ?: "WAIT_FOR_NETWORK")
                        .putString("wifi_stabilizer_reason", assessment?.reason ?: "Wi-Fi network changed during probe")
                        .putLong("wifi_stabilizer_updated_ms", System.currentTimeMillis())
                        .apply()
                    if (tracked && outcome == WifiStabilizerEngine.ProbeOutcome.CAPTIVE_PORTAL &&
                        wifiNetworks[candidate] == SmartConnectivityPolicy.WifiState.NO_INTERNET) {
                        wifiNetworks[candidate] = SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL
                        mainHandler.post { recomputeWifiState() }
                    }
                    if (tracked) maybeRecoverWifiRadio(prefs, rssi, failures)
                } finally {
                    keepAliveInFlight = false
                }
            }
        } catch (_: Throwable) {
            keepAliveInFlight = false
        }
    }

    /** One conservative, Shizuku-authorised radio cycle after repeated Wi-Fi-only failures. */
    private fun maybeRecoverWifiRadio(
        prefs: android.content.SharedPreferences,
        rssiDbm: Int,
        failureStreak: Int
    ) {
        val bridge = privilegedService
        val now = SystemClock.elapsedRealtime()
        val lastAttempt = prefs.getLong("wifi_radio_recovery_last_attempt_elapsed", -1L)
            .takeIf { it >= 0L && it <= now }
        val storedWindowStart = prefs.getLong("wifi_radio_recovery_window_start_elapsed", -1L)
        val windowIsCurrent = storedWindowStart >= 0L && now >= storedWindowStart &&
            now - storedWindowStart < WifiStabilizerEngine.RADIO_RECOVERY_WINDOW_MS
        val attemptsInWindow = if (windowIsCurrent)
            prefs.getInt("wifi_radio_recovery_attempts_in_window", 0) else 0
        val diagnosisElapsed = prefs.getLong("wifi_link_fault_updated_elapsed", -1L)
        val diagnosisIsFresh = diagnosisElapsed >= 0L && now >= diagnosisElapsed &&
            now - diagnosisElapsed <= LINK_DIAGNOSIS_MAX_AGE_MS
        val diagnosedFault = if (diagnosisIsFresh) {
            prefs.getString("wifi_link_fault", null)?.let { raw ->
                runCatching { WifiLinkFaultClassifier.Fault.valueOf(raw) }.getOrNull()
            }
        } else null
        if (!WifiRadioRecoveryPolicy.shouldAttemptForFault(diagnosedFault)) {
            prefs.edit()
                .putString("wifi_radio_recovery_result", "SKIPPED_FAULT_NOT_RADIO_RECOVERABLE")
                .putString("wifi_radio_recovery_detail",
                    "Radio cycle skipped: fresh link diagnosis is ${diagnosedFault?.name}. Resolve the diagnosed portal, DNS, route or upstream fault instead of cycling Wi-Fi.")
                .apply()
            return
        }
        val eligible = WifiStabilizerEngine.shouldAttemptRadioRecovery(
            enabled = isWifiStabilizerEnabled(),
            state = wifiState,
            rssiDbm = rssiDbm,
            failureStreak = failureStreak,
            shizukuBridgeReady = bridge != null,
            lastAttemptElapsedMs = lastAttempt,
            nowElapsedMs = now,
            attemptsInWindow = attemptsInWindow
        )
        if (!eligible || !wifiRadioRecoveryInFlight.compareAndSet(false, true)) {
            if (attemptsInWindow >= WifiStabilizerEngine.RADIO_RECOVERY_MAX_ATTEMPTS_PER_WINDOW) {
                prefs.edit()
                    .putString("wifi_radio_recovery_result", "CIRCUIT_BREAKER_OPEN")
                    .putString("wifi_radio_recovery_detail", "Two radio recovery attempts were already made in the last 30 minutes. Further resets are blocked until Wi-Fi validates or the window expires.")
                    .apply()
            } else if (isWifiStabilizerEnabled() && wifiState == SmartConnectivityPolicy.WifiState.NO_INTERNET &&
                failureStreak >= WifiStabilizerEngine.RADIO_RECOVERY_FAILURE_THRESHOLD && bridge == null) {
                val permissionGranted = prefs.getBoolean("shizuku_permission_granted", false)
                prefs.edit()
                    .putString("wifi_radio_recovery_result",
                        if (permissionGranted) "SHIZUKU_BRIDGE_CONNECTING" else "SHIZUKU_AUTHORIZATION_REQUIRED")
                    .putString("wifi_radio_recovery_detail",
                        if (permissionGranted) "Shizuku permission is granted; waiting for the UserService bridge."
                        else "Authorise Maino in Shizuku to enable controlled radio recovery.")
                    .apply()
            }
            return
        }

        // Persist the attempt before IPC so process death cannot create a reset loop.
        val nextWindowStart = if (windowIsCurrent) storedWindowStart else now
        prefs.edit()
            .putLong("wifi_radio_recovery_window_start_elapsed", nextWindowStart)
            .putInt("wifi_radio_recovery_attempts_in_window", attemptsInWindow + 1)
            .putLong("wifi_radio_recovery_last_attempt_elapsed", now)
            .putString("wifi_radio_recovery_result", "IN_PROGRESS")
            .putString("wifi_radio_recovery_detail", "Requesting controlled Wi-Fi radio cycle; waiting for system readback.")
            .apply()
        try {
            val result = bridge?.recoverWifiConnection() ?: "FAILED: Shizuku bridge disappeared"
            prefs.edit()
                .putString("wifi_radio_recovery_result",
                    if (result.contains("wifi_radio_cycle=VERIFIED")) "VERIFIED" else "NOT_CONFIRMED")
                .putString("wifi_radio_recovery_detail", result.take(1_200))
                .putLong("wifi_radio_recovery_finished_ms", System.currentTimeMillis())
                .apply()
            mainHandler.post {
                publishRuntimeStatus()
                updateNotification()
            }
        } catch (t: Throwable) {
            prefs.edit()
                .putString("wifi_radio_recovery_result", "IPC_FAILED")
                .putString("wifi_radio_recovery_detail",
                    "${t.javaClass.simpleName}: ${t.message ?: "Shizuku call failed"}".take(700))
                .apply()
            clearPrivilegedBridge()
            scheduleShizukuReconnect()
        } finally {
            wifiRadioRecoveryInFlight.set(false)
        }
    }

    /** Publishes privacy-safe radio telemetry; no SSID/BSSID is stored. */
    @Suppress("DEPRECATION")
    private fun publishWifiTelemetry() {
        val info = try {
            (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo
        } catch (_: Throwable) { null }
        val rssi = info?.rssi ?: -127
        val level = if (rssi in -100..-1) WifiManager.calculateSignalLevel(rssi, 5) else -1
        val linkSpeed = info?.linkSpeed ?: -1
        val frequency = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) info?.frequency ?: -1 else -1
        val band = when {
            frequency in 2400..2500 -> "2.4 GHz"
            frequency in 4900..5900 -> "5 GHz"
            frequency in 5925..7125 -> "6 GHz"
            else -> "unknown band"
        }
        val quality = WifiSignalPolicy.classify(rssi)
        val prefs = getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE)
        val nowElapsed = SystemClock.elapsedRealtime()
        val lastSampleElapsed = prefs.getLong("wifi_link_history_last_sample_elapsed", 0L)
        if (lastSampleElapsed == 0L || nowElapsed < lastSampleElapsed ||
            nowElapsed - lastSampleElapsed >= LINK_SAMPLE_INTERVAL_MS) {
            val history = WifiLinkHistory.decode(prefs.getString("wifi_link_history", null))
            val updatedHistory = WifiLinkHistory.append(
                history,
                WifiLinkHistory.Sample(System.currentTimeMillis(), rssi,
                    wifiState)
            )
            val summary = WifiLinkHistory.analyse(updatedHistory)
            val prediction = WifiLinkPredictor.assess(updatedHistory)
            prefs.edit()
                .putString("wifi_link_prediction", prediction.risk.name)
                .putString("wifi_link_prediction_reason", prediction.reason)
                .putLong("wifi_link_prediction_updated_ms", System.currentTimeMillis())
                .putString("wifi_link_history", WifiLinkHistory.encode(updatedHistory))
                .putLong("wifi_link_history_last_sample_elapsed", nowElapsed)
                .putInt("wifi_health_sample_count", summary?.sampleCount ?: 0)
                .putInt("wifi_health_score", summary?.score ?: -1)
                .putString("wifi_health_trend", summary?.trend?.name ?: "INSUFFICIENT_DATA")
                .putInt("wifi_health_weak_percent", summary?.weakSignalPercent ?: 0)
                .putInt("wifi_health_unvalidated_percent", summary?.unvalidatedPercent ?: 0)
                .putLong("wifi_health_updated_ms", System.currentTimeMillis())
                .apply()
        }
        prefs.edit()
            .putInt("wifi_rssi_dbm", rssi)
            .putInt("wifi_signal_level", level)
            .putString("wifi_signal_quality", quality)
            .putInt("wifi_link_speed_mbps", linkSpeed)
            .putInt("wifi_frequency_mhz", frequency)
            .putString("wifi_band", band)
            .putString("wifi_state", wifiState.name)
            .putLong("wifi_telemetry_updated_elapsed", SystemClock.elapsedRealtime())
            .apply()
        publishRecoveryAssessment(prefs, rssi)
    }

    /** Publishes an advisory recovery plan; no disruptive network action is automated. */
    private fun publishRecoveryAssessment(prefs: android.content.SharedPreferences, rssi: Int) {
        val history = WifiLinkHistory.decode(prefs.getString("wifi_link_history", null))
        val failureStreak = history.asReversed().takeWhile {
            it.state != SmartConnectivityPolicy.WifiState.INTERNET_OK
        }.size
        val nowElapsed = SystemClock.elapsedRealtime()
        val faultUpdatedElapsed = prefs.getLong("wifi_link_fault_updated_elapsed", -1L)
        val faultIsFresh = faultUpdatedElapsed >= 0L && nowElapsed >= faultUpdatedElapsed &&
            nowElapsed - faultUpdatedElapsed <= LINK_DIAGNOSIS_MAX_AGE_MS
        val linkFault = if (faultIsFresh) {
            prefs.getString("wifi_link_fault", null)?.let { raw ->
                runCatching { WifiLinkFaultClassifier.Fault.valueOf(raw) }.getOrNull()
            }
        } else null
        val assessment = AdaptiveRecoveryEngine.assess(
            AdaptiveRecoveryEngine.Input(
                state = wifiState,
                rssiDbm = rssi,
                consecutiveUnvalidatedSamples = failureStreak,
                lastRecoveryAttemptElapsedMs = prefs.getLong("recovery_last_attempt_elapsed", -1L)
                    .takeIf { it >= 0L },
                nowElapsedMs = nowElapsed,
                linkFault = linkFault
            )
        )
        prefs.edit()
            .putString("recovery_action", assessment.action.name)
            .putString("recovery_severity", assessment.severity.name)
            .putString("recovery_reason", assessment.reason)
            .putInt("recovery_failure_streak", assessment.failureStreak)
            .putLong("recovery_cooldown_remaining_ms", assessment.cooldownRemainingMs)
            .putLong("recovery_assessed_elapsed_ms", SystemClock.elapsedRealtime())
            .apply()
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
            if (isSmartMobileDataEnabled()) bindPrivilegedService()
        } catch (_: Throwable) { }
        publishWifiTelemetry()
        mainHandler.removeCallbacks(linkSampleRunnable)
        mainHandler.removeCallbacks(keepAliveRunnable)
        mainHandler.postDelayed(linkSampleRunnable, LINK_SAMPLE_TICK_MS)
        if (isWifiStabilizerEnabled()) {
            mainHandler.postDelayed(keepAliveRunnable, KEEP_ALIVE_START_DELAY_MS)
            bindPrivilegedService()
        }
        scheduleMobileDataPolicy()
        mainHandler.removeCallbacks(shizukuRetryRunnable)
        mainHandler.postDelayed(shizukuRetryRunnable, SHIZUKU_RETRY_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PORTAL_INTERVENTION_CHANGED) {
            val prefs = getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE)
            if (prefs.getBoolean(PREF_PORTAL_AUTO_OPEN_ENABLED, true) &&
                wifiState == SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL) {
                prefs.edit().putBoolean("portal_intervention_pending", false).apply()
                handleCaptivePortalDetected(SmartConnectivityPolicy.WifiState.NO_INTERNET, wifiNetworks.entries.firstOrNull {
                    it.value == SmartConnectivityPolicy.WifiState.CAPTIVE_PORTAL
                }?.key)
            } else if (!prefs.getBoolean(PREF_PORTAL_AUTO_OPEN_ENABLED, true)) {
                prefs.edit().putBoolean("portal_intervention_pending", false).apply()
                getSystemService(NotificationManager::class.java).cancel(PORTAL_INTERVENTION_NOTIFICATION_ID)
            }
            updateNotification()
        }
        if (intent?.action == ACTION_WIFI_STABILIZER_CHANGED) {
            if (isWifiStabilizerEnabled()) {
                bindPrivilegedService()
                scheduleShizukuReconnect()
            } else if (!isSmartMobileDataEnabled()) {
                mainHandler.removeCallbacks(shizukuRetryRunnable)
            }
            mainHandler.removeCallbacks(keepAliveRunnable)
            if (isWifiStabilizerEnabled() && wifiState != SmartConnectivityPolicy.WifiState.DISCONNECTED) {
                mainHandler.postDelayed(keepAliveRunnable, 1_000L)
            }
            updateNotification()
        }
        if (intent?.action == ACTION_REFRESH_PRIVILEGED_ACCESS || intent?.action == ACTION_RESTORE_MONITOR) {
            lastPolicyState = null
            if (isPrivilegedAutomationEnabled()) bindPrivilegedService()
            scheduleMobileDataPolicy()
        } else if (intent?.action == ACTION_SMART_MOBILE_DATA_CHANGED) {
            lastPolicyState = null
            if (isPrivilegedAutomationEnabled()) {
                bindPrivilegedService()
                scheduleShizukuReconnect()
            }
            scheduleMobileDataPolicy()
            updateNotification()
        }
        return START_STICKY
    }

    private fun bindPrivilegedService() {
        if (!isPrivilegedAutomationEnabled() || privilegedService != null || privilegedBinding) return
        val ready = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        if (!ready) {
            publishRuntimeStatus("SHIZUKU_NOT_RUNNING")
            return
        }
        val granted = try { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED } catch (_: Throwable) { false }
        if (!granted) {
            publishRuntimeStatus("PERMISSION_REQUIRED")
            updateNotification()
            return
        }
        privilegedBinding = true
        privilegedBindStartedAtMs = SystemClock.elapsedRealtime()
        try {
            Shizuku.bindUserService(userServiceArgs, userServiceConnection)
            publishRuntimeStatus("BRIDGE_LOADING")
        } catch (_: Throwable) {
            privilegedBinding = false
            publishRuntimeStatus("BRIDGE_LOAD_FAILED")
            updateNotification()
        }
    }

    /**
     * A validated Wi-Fi connection turns mobile data off immediately.
     * Loss/unvalidated states get one 15-second grace window; a recovery within
     * that window cancels fallback. Once the window expires, mobile data is
     * enabled and remains so until validated Wi-Fi returns.
     */
    private fun scheduleMobileDataPolicy() {
        if (!isSmartMobileDataEnabled()) {
            mainHandler.removeCallbacks(dataFallbackRunnable)
            mainHandler.removeCallbacks(policyRetryRunnable)
            retryWifiValidated = null
            getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE).edit()
                .putString("smart_mobile_data_state", "DISABLED").apply()
            return
        }
        getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE).edit()
            .putString("smart_mobile_data_state", "ENABLED").apply()
        val now = SystemClock.elapsedRealtime()
        when (linkGuard.update(wifiState, now)) {
            SmartLinkGuard.Action.DISABLE_MOBILE_DATA -> {
                mainHandler.removeCallbacks(dataFallbackRunnable)
                // Preserve the scheduled retry after an unconfirmed OFF command.
                // Repeated capability callbacks must not turn a 3-second retry
                // into a tight loop of immediate privileged commands.
                if (retryWifiValidated == true) return
                mainHandler.removeCallbacks(policyRetryRunnable)
                retryWifiValidated = null
                applyMobileDataPolicy(true)
            }
            SmartLinkGuard.Action.WAIT -> {
                mainHandler.removeCallbacks(dataFallbackRunnable)
                mainHandler.removeCallbacks(policyRetryRunnable)
                retryWifiValidated = null
                mainHandler.postDelayed(dataFallbackRunnable, linkGuard.remainingMs(now).coerceAtLeast(1L))
            }
            SmartLinkGuard.Action.ENABLE_MOBILE_DATA -> {
                mainHandler.removeCallbacks(dataFallbackRunnable)
                mainHandler.removeCallbacks(policyRetryRunnable)
                retryWifiValidated = null
                applyMobileDataPolicy(false)
            }
            SmartLinkGuard.Action.KEEP_CURRENT -> {
                mainHandler.removeCallbacks(dataFallbackRunnable)
                if (linkGuard.mobileDataFallbackDue &&
                    lastPolicyState == null && retryWifiValidated == null) {
                    applyMobileDataPolicy(false)
                }
            }
        }
    }

    private fun applyMobileDataPolicy(wifiValidated: Boolean) {
        if (!isSmartMobileDataEnabled()) return
        val service = privilegedService ?: return
        // Check the in-flight / already-applied state before publishing PENDING.
        // Otherwise a duplicate callback can overwrite a valid confirmed status
        // with PENDING and then return without scheduling another command.
        synchronized(this) {
            if (policyQueued) return
            if (lastPolicyState == wifiValidated) {
                getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE).edit()
                    .putString("mobile_data_target", if (wifiValidated) "OFF" else "ON")
                    .putString("mobile_data_policy", if (wifiValidated) "OFF" else "ON")
                    .putBoolean("mobile_data_confirmed", true)
                    .apply()
                return
            }
            policyQueued = true
        }
        getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE).edit()
            .putString("mobile_data_target", if (wifiValidated) "OFF" else "ON")
            .putString("mobile_data_policy", "PENDING")
            .putBoolean("mobile_data_confirmed", false)
            .apply()
        publishRuntimeStatus()
        policyExecutor.execute {
            try {
                // Network callbacks can change state while a command is queued.
                // Drop stale work before it reaches the Shizuku bridge.
                val stillValid = isSmartMobileDataEnabled() && MobileDataPolicyGate.shouldExecute(
                    requestedWifiValidated = wifiValidated,
                    currentWifiState = wifiState,
                    fallbackDue = linkGuard.mobileDataFallbackDue
                )
                if (stillValid) {
                    val report = service.applyMobileDataPolicy(wifiValidated)
                    // The network may change while the privileged IPC is executing.
                    // Re-check before accepting its read-back as the current policy.
                    val stillCurrentAfterCommand = isSmartMobileDataEnabled() &&
                        MobileDataPolicyGate.shouldAcceptResult(
                            requestedWifiValidated = wifiValidated,
                            currentWifiState = wifiState,
                            fallbackDue = linkGuard.mobileDataFallbackDue
                        )
                    if (stillCurrentAfterCommand) {
                        val confirmed = report.contains("setting_readback=MATCH")
                        getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE).edit()
                            .putString("mobile_data_policy", if (confirmed) {
                                if (wifiValidated) "OFF" else "ON"
                            } else "UNCONFIRMED")
                            .putBoolean("mobile_data_confirmed", confirmed)
                            .putString("mobile_data_report", report.take(700))
                            .apply()
                        if (confirmed) {
                            lastPolicyState = wifiValidated
                            retryWifiValidated = null
                            mainHandler.removeCallbacks(policyRetryRunnable)
                        } else {
                            // Do not treat an unconfirmed command as applied. Retry
                            // while the requested network state remains current.
                            retryWifiValidated = wifiValidated
                            mainHandler.removeCallbacks(policyRetryRunnable)
                            mainHandler.postDelayed(policyRetryRunnable, POLICY_RETRY_MS)
                        }
                        getSystemService(NotificationManager::class.java).notify(
                            NOTIFICATION_ID,
                            buildNotification(
                                if (confirmed) "Mobile data policy applied • setting read-back matched"
                                else "Mobile data policy attempted • device did not confirm the setting"
                            )
                        )
                    } else {
                        // The command may have executed, but its requested state became
                        // obsolete during IPC. Do not publish a stale confirmation;
                        // the finally block immediately reconciles against live Wi-Fi.
                        lastPolicyState = null
                        retryWifiValidated = null
                        getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE).edit()
                            .putString("mobile_data_target", "UNKNOWN")
                            .putString("mobile_data_policy", "SUPERSEDED")
                            .putBoolean("mobile_data_confirmed", false)
                            .putString("mobile_data_report", "STALE_RESULT_AFTER_COMMAND:${report.take(600)}")
                            .apply()
                        publishRuntimeStatus("POLICY_RESULT_SUPERSEDED")
                    }
                } else {
                    // A network transition or user toggle superseded this queued
                    // request. Never leave the UI reporting PENDING for a command
                    // deliberately discarded before reaching the privileged bridge.
                    getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE).edit()
                        .putString("mobile_data_target", "UNKNOWN")
                        .putString("mobile_data_policy", "SUPERSEDED")
                        .putBoolean("mobile_data_confirmed", false)
                        .putString("mobile_data_report", "STALE_REQUEST_DISCARDED")
                        .apply()
                    retryWifiValidated = null
                    publishRuntimeStatus("POLICY_REQUEST_SUPERSEDED")
                }
            } catch (t: Throwable) {
                // Do not leave the UI showing an endless PENDING state when
                // Binder/IPC fails. The Shizuku watchdog will reconnect and
                // schedule a fresh policy attempt.
                getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE).edit()
                    .putString("mobile_data_policy", "UNCONFIRMED")
                    .putBoolean("mobile_data_confirmed", false)
                    .putString(
                        "mobile_data_report",
                        "IPC_ERROR:${t.javaClass.simpleName}:${t.message ?: "privileged command failed"}".take(700)
                    )
                    .apply()
                clearPrivilegedBridge()
                publishRuntimeStatus("BRIDGE_CALL_FAILED")
                scheduleShizukuReconnect()
            } finally {
                synchronized(this) { policyQueued = false }
                // Re-evaluate on the main thread after the in-flight command.
                // This reconciles a network transition that happened during IPC.
                mainHandler.post {
                    if (::connectivity.isInitialized) scheduleMobileDataPolicy()
                }
            }
        }
    }

    private fun isSmartMobileDataEnabled(): Boolean =
        getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE)
            .getBoolean(PREF_SMART_MOBILE_DATA_ENABLED, false)

    private fun isPrivilegedAutomationEnabled(): Boolean =
        isSmartMobileDataEnabled() || isWifiStabilizerEnabled()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Maino WiFi Pilot",
                NotificationManager.IMPORTANCE_LOW
            )
            val portalChannel = NotificationChannel(
                PORTAL_INTERVENTION_CHANNEL_ID,
                "Wi-Fi sign-in required",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts when a Wi-Fi captive-portal session expires and manual sign-in is needed."
                enableVibration(true)
                setShowBadge(true)
            }
            manager.createNotificationChannel(channel)
            manager.createNotificationChannel(portalChannel)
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

        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setOngoing(true)
            .setContentIntent(settingsPendingIntent)
            .build()
    }

    private fun publishRuntimeStatus(bridgeState: String? = null) {
        val ready = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        val granted = ready && try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) { false }
        getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("shizuku_binder_ready", ready)
            .putBoolean("shizuku_permission_granted", granted)
            .putBoolean("user_service_bound", privilegedService != null)
            .putBoolean("user_service_loading", privilegedBinding)
            .putString("bridge_state", bridgeState ?: when {
                privilegedService != null -> "BRIDGE_CONNECTED"
                privilegedBinding -> "BRIDGE_LOADING"
                !ready -> "SHIZUKU_NOT_RUNNING"
                !granted -> "PERMISSION_REQUIRED"
                else -> "BRIDGE_NOT_BOUND"
            })
            .putString("wifi_state", wifiState.name)
            .putBoolean("monitor_running", true)
            .apply()
    }

    private fun updateNotification() {
        if (!::connectivity.isInitialized) return
        publishRuntimeStatus()
        scheduleMobileDataPolicy()
        val decision = SmartConnectivityPolicy.evaluate(wifiState)
        val defaultNetwork = connectivity.activeNetwork
        val defaultCaps = defaultNetwork?.let { connectivity.getNetworkCapabilities(it) }
        val defaultRoute = DefaultRouteClassifier.classify(
            hasWifi = defaultCaps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
            hasCellular = defaultCaps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        )
        val cellularIsDefault = defaultRoute == DefaultRouteClassifier.Route.CELLULAR ||
            defaultRoute == DefaultRouteClassifier.Route.MULTI_TRANSPORT
        val route = if (cellularIsDefault) " • Android default route includes mobile data" else ""
        getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE).edit()
            .putString("default_route_transport", defaultRoute.name)
            .putLong("default_route_updated_elapsed", SystemClock.elapsedRealtime())
            .apply()
        val graceRemaining = if (wifiState != SmartConnectivityPolicy.WifiState.INTERNET_OK &&
            !linkGuard.mobileDataFallbackDue) linkGuard.remainingMs(SystemClock.elapsedRealtime()) else 0L
        getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE).edit()
            .putLong("link_grace_remaining_ms", graceRemaining)
            .apply()
        val grace = if (graceRemaining > 0L) " • ${((graceRemaining + 999) / 1000)}s link grace" else ""
        val systemControl = if (privilegedService != null) " • Shizuku policy active" else " • waiting for Shizuku authorisation"
        val smartDataEnabled = isSmartMobileDataEnabled()
        val shizukuStatus = when {
            privilegedService != null -> " • ADB automation connected"
            (try { Shizuku.pingBinder() } catch (_: Throwable) { false }) -> " • Shizuku permission/service required"
            else -> " • Shizuku unavailable"
        }
        val notificationText = if (!smartDataEnabled) {
            if (isWifiStabilizerEnabled()) "Wi-Fi stabiliser active • keep-alive and recovery monitoring"
            else "Smart Mobile Data OFF • Wi-Fi link monitoring active"
        } else {
            decision.message + grace + route + systemControl + shizukuStatus
        }
        getSystemService(NotificationManager::class.java).notify(
            NOTIFICATION_ID,
            buildNotification(notificationText)
        )
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(dataFallbackRunnable)
        mainHandler.removeCallbacks(policyRetryRunnable)
        mainHandler.removeCallbacks(shizukuRetryRunnable)
        mainHandler.removeCallbacks(linkSampleRunnable)
        mainHandler.removeCallbacks(keepAliveRunnable)
        getSharedPreferences(RUNTIME_PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("monitor_running", false)
            .apply()
        try { Shizuku.removeBinderReceivedListener(binderReceivedListener) } catch (_: Throwable) { }
        try { Shizuku.removeBinderDeadListener(binderDeadListener) } catch (_: Throwable) { }
        if (privilegedBinding || privilegedService != null) {
            try { Shizuku.unbindUserService(userServiceArgs, userServiceConnection, true) } catch (_: Throwable) { }
        }
        policyExecutor.shutdownNow()
        portalProbeExecutor.shutdownNow()
        dnsProbeExecutor.shutdownNow()
        dnsProbeInFlight.clear()
        keepAliveExecutor.shutdownNow()
        portalProbeInFlight.clear()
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
        private const val PORTAL_INTERVENTION_CHANNEL_ID = "maino_portal_intervention"
        const val PORTAL_INTERVENTION_NOTIFICATION_ID = 75
        private const val PORTAL_INTERVENTION_REQUEST_CODE = 7501
        private const val PORTAL_INTERVENTION_COOLDOWN_MS = 120_000L
        private const val PORTAL_DETECTION_RETRY_MS = 20_000L
        private const val GRACE_PERIOD_MS = 15_000L
        private const val SHIZUKU_RETRY_MS = 15_000L
        private const val SHIZUKU_RECONNECT_DELAY_MS = 1_500L
        private const val SHIZUKU_BIND_TIMEOUT_MS = 30_000L
        private const val POLICY_RETRY_MS = 3_000L
        private const val LINK_SAMPLE_INTERVAL_MS = 5 * 60 * 1_000L
        private const val LINK_DIAGNOSIS_MAX_AGE_MS = 30_000L
        private const val DNS_PROBE_HOSTNAME = "connectivitycheck.gstatic.com"
        private const val DNS_PROBE_INTERVAL_MS = 30_000L
        private const val DNS_PROBE_FRESHNESS_MS = 90_000L
        private const val DNS_FAILURES_TO_CONFIRM = 2
        private const val KEEP_ALIVE_START_DELAY_MS = 8_000L
        const val PREF_WIFI_STABILIZER_ENABLED = "wifi_stabilizer_enabled"
        const val ACTION_WIFI_STABILIZER_CHANGED = "za.co.wifipilot.ai.WIFI_STABILIZER_CHANGED"
        private const val LINK_SAMPLE_TICK_MS = 60 * 1_000L
        const val RUNTIME_PREFS = "maino_runtime_status"
        const val PREF_SMART_MOBILE_DATA_ENABLED = "smart_mobile_data_enabled"
        const val PREF_PORTAL_AUTO_OPEN_ENABLED = "portal_auto_open_enabled"
        const val ACTION_PORTAL_INTERVENTION_CHANGED = "za.co.wifipilot.ai.PORTAL_INTERVENTION_CHANGED"
        const val ACTION_SMART_MOBILE_DATA_CHANGED = "za.co.wifipilot.ai.SMART_MOBILE_DATA_CHANGED"
        const val ACTION_REFRESH_PRIVILEGED_ACCESS = "za.co.wifipilot.ai.REFRESH_PRIVILEGED_ACCESS"
        const val ACTION_RESTORE_MONITOR = "za.co.wifipilot.ai.RESTORE_MONITOR"
    }
}
