package za.co.wifipilot.ai

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ScrollView
import android.provider.Settings
import android.text.TextUtils
import android.app.ActivityManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var compatibility: TextView
    private lateinit var systemAccess: TextView
    private var privilegedService: IUserService? = null
    private var userServiceBinding = false
    private lateinit var smartMobileDataToggle: Button
    private var pendingSmartMobileDataPermission = false
    private lateinit var portalWorkflowStore: PortalWorkflowStore
    private lateinit var monitorIndicator: TextView
    private lateinit var accessibilityIndicator: TextView
    private lateinit var replayIndicator: TextView
    private lateinit var batteryIndicator: TextView
    private lateinit var shizukuIndicator: TextView
    private lateinit var linkIntelligenceIndicator: TextView
    private var monitorToggleButton: Button? = null
    private val statusHandler = Handler(Looper.getMainLooper())
    private val statusRefreshRunnable = object : Runnable {
        override fun run() {
            if (!isFinishing) {
                refreshFeatureIndicators()
                refreshShizukuStatus()
                statusHandler.postDelayed(this, 2_000L)
            }
        }
    }

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName("za.co.wifipilot.ai", PrivilegedUserService::class.java.name)
    ).daemon(false).processNameSuffix("privileged").debuggable(true).version(2)

    private val userServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            userServiceBinding = false
            privilegedService = IUserService.Stub.asInterface(binder)
            try {
                val report = privilegedService?.systemStatus ?: "No service response"
                systemAccess.text = "ADVANCED SYSTEM ACCESS\nShizuku UserService connected\n$report"
                when {
                    getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE).getBoolean(NetworkWatchService.PREF_SMART_MOBILE_DATA_ENABLED, false) -> executeMobileDataPolicy()
                }
            } catch (t: Throwable) {
                systemAccess.text = "ADVANCED SYSTEM ACCESS\nUserService error: ${t.message}"
            }
        }

        override fun onServiceDisconnected(name: ComponentName) {
            privilegedService = null
            userServiceBinding = false
            systemAccess.text = "ADVANCED SYSTEM ACCESS\nShizuku UserService disconnected."
        }
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQUEST_SHIZUKU) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                refreshShizukuStatus()
                Toast.makeText(this, "Advanced system access authorised.", Toast.LENGTH_LONG).show()
                if (getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE).getBoolean(NetworkWatchService.PREF_SMART_MOBILE_DATA_ENABLED, false)) bindPrivilegedService()
                refreshBackgroundPrivilegedAccess()
            } else {
                Toast.makeText(this, "Shizuku permission was not granted.", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        portalWorkflowStore = PortalWorkflowStore(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 48, 40, 32)
            gravity = Gravity.TOP
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            addView(content, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val root = content
        val heading = TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 27f
            setTextColor(0xFF102A43.toInt())
        }
        val subtitle = TextView(this).apply {
            text = "LOCAL WI-FI CONNECTIVITY ASSISTANT"
            textSize = 11f
            setTextColor(0xFF526777.toInt())
            setPadding(0, 8, 0, 20)
        }
        status = TextView(this).apply {
            textSize = 16f
            setTextColor(0xFF17324D.toInt())
            text = "● Monitoring stopped\nStart monitoring to observe network changes."
            setPadding(0, 20, 0, 18)
        }
        systemAccess = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF526777.toInt())
            setPadding(0, 4, 0, 12)
        }
        compatibility = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF526777.toInt())
            setPadding(0, 4, 0, 16)
        }
        fun indicator(): TextView = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF526777.toInt())
            setPadding(0, 5, 0, 5)
        }
        val indicatorsTitle = TextView(this).apply { text = "LIVE FEATURE STATUS"; textSize = 12f; setTextColor(0xFF526777.toInt()); setPadding(0, 8, 0, 8) }
        monitorIndicator = indicator()
        accessibilityIndicator = indicator()
        replayIndicator = indicator()
        batteryIndicator = indicator()
        shizukuIndicator = indicator()
        linkIntelligenceIndicator = indicator()
        val start = Button(this).apply {
            text = "Start Smart Stay Alive"
            setOnClickListener {
                if (isMonitorRunning()) stopMonitor()
                else if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    pendingSmartMobileDataPermission = true
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
                } else {
                    pendingSmartMobileDataPermission = false
                    startMonitor()
                }
            }
        }
        monitorToggleButton = start
        val battery = Button(this).apply {
            text = "Enable background survival"
            setOnClickListener {
                if (Android14Workarounds.batteryOptimizationIgnored(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "Battery optimisation exemption is already active.", Toast.LENGTH_LONG).show()
                } else {
                    Android14Workarounds.requestBatteryExemption(this@MainActivity)
                }
            }
        }
        smartMobileDataToggle = Button(this).apply {
            isAllCaps = false
            setOnClickListener { toggleSmartMobileData() }
        }
        val phoneMac = Button(this).apply {
            text = "Use Phone MAC for current Wi-Fi"
            setOnClickListener { showPhoneMacInstructions() }
        }
        val advanced = Button(this).apply {
            text = "Set up Advanced System Access (Shizuku)"
            setOnClickListener { showShizukuSetup() }
        }
        val portal = Button(this).apply {
            text = "Enable captive-portal accessibility"
            setOnClickListener { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val recordPortal = Button(this).apply {
            text = "Open Captive Portal Recorder"
            setOnClickListener { showPortalRecorderMenu() }
        }
        val stopPortalRecording = Button(this).apply {
            text = "Stop recording and save login"
            setOnClickListener { stopPortalRecording() }
        }
        val autoPortal = Button(this).apply {
            text = "Enable automatic portal replay"
            setOnClickListener { togglePortalAutoReplay() }
        }
        val portalSimulation = Button(this).apply {
            text = "Run captive-portal simulation test"
            isAllCaps = false
            setOnClickListener { startActivity(Intent(this@MainActivity, PortalSimulationActivity::class.java)) }
        }
        val clearPortal = Button(this).apply {
            text = "Clear saved portal login"
            setOnClickListener {
                portalWorkflowStore.clearProfile()
                Toast.makeText(this@MainActivity, "Saved portal workflow cleared.", Toast.LENGTH_LONG).show()
            }
        }
        root.addView(heading)
        root.addView(subtitle)
        root.addView(status)
        root.addView(indicatorsTitle)
        root.addView(monitorIndicator)
        root.addView(accessibilityIndicator)
        root.addView(replayIndicator)
        root.addView(batteryIndicator)
        root.addView(shizukuIndicator)
        root.addView(linkIntelligenceIndicator)
        fun section(label: String) = TextView(this).apply {
            text = label
            textSize = 12f
            setTextColor(0xFF526777.toInt())
            setPadding(0, 18, 0, 7)
        }
        root.addView(compatibility)
        root.addView(systemAccess)
        root.addView(section("1  •  CONNECTIVITY"))
        root.addView(start)
        root.addView(section("2  •  BACKGROUND RELIABILITY"))
        root.addView(battery)
        root.addView(section("3  •  ADVANCED ACCESS & MOBILE DATA"))
        root.addView(advanced)
        root.addView(smartMobileDataToggle)
        root.addView(phoneMac)
        root.addView(section("4  •  CAPTIVE PORTAL AUTOMATION"))
        root.addView(portal)
        root.addView(recordPortal)
        root.addView(stopPortalRecording)
        root.addView(autoPortal)
        root.addView(portalSimulation)
        root.addView(clearPortal)
        setContentView(scroll)
        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        refreshCompatibility()
        refreshShizukuStatus()
        refreshFeatureIndicators()
    }

    override fun onResume() {
        super.onResume()
        if (::compatibility.isInitialized) refreshCompatibility()
        if (::systemAccess.isInitialized) refreshShizukuStatus()
        if (::monitorIndicator.isInitialized) {
            refreshFeatureIndicators()
            statusHandler.removeCallbacks(statusRefreshRunnable)
            statusHandler.post(statusRefreshRunnable)
        }
    }

    override fun onPause() {
        statusHandler.removeCallbacks(statusRefreshRunnable)
        super.onPause()
    }

    private fun showPortalRecorderMenu() {
        val steps = portalWorkflowStore.loadSteps()
        val network = portalWorkflowStore.profileSsid ?: "No Wi-Fi profile saved"
        val state = if (portalWorkflowStore.autoReplayEnabled) "Automatic replay: ON" else "Automatic replay: OFF"
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 8, 40, 8)
        }
        menu.addView(TextView(this).apply {
            text = "Saved network: $network\nSaved interactions: ${steps.size}\n$state"
            textSize = 14f
            setTextColor(0xFF526777.toInt())
            setPadding(0, 0, 0, 18)
        })
        lateinit var dialog: AlertDialog
        fun addAction(label: String, action: () -> Unit) {
            menu.addView(Button(this).apply {
                text = label
                isAllCaps = false
                setOnClickListener {
                    dialog.dismiss()
                    action()
                }
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8 })
        }
        addAction("Start a new recording") { requestPortalRecordingPermission() }
        addAction("Toggle automatic replay") { togglePortalAutoReplay() }
        addAction("Review saved interactions") { showPortalWorkflowReview() }
        addAction("Clear saved workflow") {
            portalWorkflowStore.clearProfile()
            refreshFeatureIndicators()
            Toast.makeText(this, "Saved portal workflow cleared.", Toast.LENGTH_LONG).show()
        }
        dialog = AlertDialog.Builder(this)
            .setTitle("Captive Portal Recorder")
            .setView(menu)
            .setNegativeButton("Close", null)
            .create()
        dialog.show()
    }

    private fun showPortalWorkflowReview() {
        val steps = portalWorkflowStore.loadSteps()
        if (steps.isEmpty()) {
            Toast.makeText(this, "No saved portal interactions to review.", Toast.LENGTH_LONG).show()
            return
        }
        val details = steps.mapIndexed { index, step ->
            "${index + 1}. ${step.text.ifBlank { step.viewId.ifBlank { step.className } }}  •  wait ${step.delayMs} ms"
        }.joinToString("\n")
        AlertDialog.Builder(this)
            .setTitle("Saved portal interactions")
            .setMessage(details)
            .setPositiveButton("Done", null)
            .show()
    }

    private fun requestPortalRecordingPermission() {
        if (!isPortalAccessibilityEnabled()) {
            AlertDialog.Builder(this)
                .setTitle("Enable portal recorder access")
                .setMessage("Maino needs its Accessibility Service enabled to display the floating recorder and observe portal button presses. No recording can happen until Android enables this service.")
                .setPositiveButton("Open Accessibility settings") { _, _ ->
                    startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        if (Build.VERSION.SDK_INT >= 23 &&
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), REQUEST_PORTAL_LOCATION)
            return
        }
        beginPortalRecording()
    }

    private fun isPortalAccessibilityEnabled(): Boolean {
        val enabled = try {
            Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        } catch (_: Exception) { null }
        val serviceName = ComponentName(this, PortalAccessibilityService::class.java).flattenToString()
        return enabled?.split(":")?.any { it.equals(serviceName, ignoreCase = true) } == true
    }

    private fun beginPortalRecording() {
        val bound = try { portalWorkflowStore.bindProfileToCurrentWifi(this) } catch (_: SecurityException) { false }
        if (!bound) {
            Toast.makeText(this, "Could not identify the connected Wi-Fi. Grant location permission and connect to the target Wi-Fi first.", Toast.LENGTH_LONG).show()
            return
        }
        portalWorkflowStore.autoReplayEnabled = false
        portalWorkflowStore.recordingActive = false
        portalWorkflowStore.recordingPaused = false
        portalWorkflowStore.recordingArmed = true
        sendBroadcast(Intent(PortalAccessibilityService.ACTION_REFRESH_RECORDER).setPackage(packageName))
        AlertDialog.Builder(this)
            .setTitle("Recorder ready")
            .setMessage("The floating recorder is ready for this Wi-Fi network. Switch to the captive-portal sign-in page, then tap Start Recording on the floating panel. Maino records button labels, view IDs and delays only; typed text and passwords are excluded. Tap Stop & Save when finished.")
            .setPositiveButton("Got it", null)
            .setNegativeButton("Close", null)
            .show()
    }

    private fun stopPortalRecording() {
        portalWorkflowStore.recordingArmed = false
        portalWorkflowStore.recordingActive = false
        portalWorkflowStore.saveSteps(portalWorkflowStore.loadSteps())
        sendBroadcast(Intent(PortalAccessibilityService.ACTION_STOP_RECORDER).setPackage(packageName))
        val count = portalWorkflowStore.loadSteps().size
        refreshFeatureIndicators()
        Toast.makeText(
            this,
            if (count > 0) "Saved $count portal button steps. Enable automatic replay when ready."
            else "No button steps were captured. Enable Accessibility and record while the portal page is visible.",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun togglePortalAutoReplay() {
        val steps = portalWorkflowStore.loadSteps()
        if (steps.isEmpty() || portalWorkflowStore.profileSsid == null) {
            Toast.makeText(this, "Record and save a portal login first.", Toast.LENGTH_LONG).show()
            return
        }
        portalWorkflowStore.autoReplayEnabled = !portalWorkflowStore.autoReplayEnabled
        refreshFeatureIndicators()
        Toast.makeText(
            this,
            if (portalWorkflowStore.autoReplayEnabled)
                "Automatic replay enabled for the recorded Wi-Fi only. The portal screen must be opened by Android or brought into view."
            else "Automatic portal replay disabled.",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun refreshFeatureIndicators() {
        if (!::portalWorkflowStore.isInitialized) return
        val monitorRunning = try {
            val manager = getSystemService(ACTIVITY_SERVICE) as ActivityManager
            manager.getRunningServices(100).any { it.service.className == NetworkWatchService::class.java.name }
        } catch (_: Exception) { status.text.toString().contains("Smart Stay Alive active") }
        setIndicator(monitorIndicator, monitorRunning, "Smart Stay Alive", if (monitorRunning) "monitoring in background" else "stopped")
        monitorToggleButton?.text = if (monitorRunning) "Stop Smart Stay Alive" else "Start Smart Stay Alive"
        val enabled = try { Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) } catch (_: Exception) { null }
        val serviceName = ComponentName(this, PortalAccessibilityService::class.java).flattenToString()
        val accessibilityOn = enabled?.split(":")?.any { it.equals(serviceName, true) } == true
        setIndicator(accessibilityIndicator, accessibilityOn, "Portal accessibility", if (accessibilityOn) "service enabled" else "not enabled")
        val steps = portalWorkflowStore.loadSteps().size
        val replayOn = portalWorkflowStore.autoReplayEnabled && steps > 0
        setIndicator(replayIndicator, replayOn, "Captive portal auto-replay", when { replayOn -> "enabled • $steps saved interactions"; steps > 0 -> "off • $steps interactions saved"; else -> "not configured" })
        val batteryOn = Android14Workarounds.batteryOptimizationIgnored(this)
        setIndicator(batteryIndicator, batteryOn, "Background survival", if (batteryOn) "battery exemption active" else "battery optimisation may restrict background work")
        val prefs = getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE)
        val appInstalled = try {
            packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        } catch (_: PackageManager.NameNotFoundException) { false }
        val binderReady = try { Shizuku.pingBinder() } catch (_: Exception) { false }
        val permissionGranted = binderReady && try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) { false }
        val bridgeBound = prefs.getBoolean("user_service_bound", false)
        val bridgeLoading = prefs.getBoolean("user_service_loading", false)
        val bridgeState = prefs.getString("bridge_state", "NOT_STARTED") ?: "NOT_STARTED"
        val policy = prefs.getString("mobile_data_policy", "NOT_APPLIED") ?: "NOT_APPLIED"
        val policyTarget = prefs.getString("mobile_data_target", "UNKNOWN") ?: "UNKNOWN"
        val policyConfirmed = prefs.getBoolean("mobile_data_confirmed", false)
        val smartMobileDataEnabled = prefs.getBoolean(NetworkWatchService.PREF_SMART_MOBILE_DATA_ENABLED, false)
        val dataControllerActive = smartMobileDataEnabled && monitorRunning && bridgeBound && policyConfirmed
        smartMobileDataToggle.text = if (smartMobileDataEnabled) "Smart Mobile Data: ON" else "Smart Mobile Data: OFF"
        smartMobileDataToggle.setTextColor(if (smartMobileDataEnabled) 0xFF16834A.toInt() else 0xFF9A6500.toInt())
        val wifiState = prefs.getString("wifi_state", "UNKNOWN") ?: "UNKNOWN"
        val rssi = prefs.getInt("wifi_rssi_dbm", -127)
        val signalQuality = prefs.getString("wifi_signal_quality", "UNKNOWN") ?: "UNKNOWN"
        val linkSpeed = prefs.getInt("wifi_link_speed_mbps", -1)
        val band = prefs.getString("wifi_band", "unknown band") ?: "unknown band"
        val defaultRoute = prefs.getString("default_route_transport", "UNKNOWN") ?: "UNKNOWN"
        val transition = prefs.getString("last_wifi_transition", "No transition recorded") ?: "No transition recorded"
        val graceRemaining = prefs.getLong("link_grace_remaining_ms", -1L)
        val healthScore = prefs.getInt("wifi_health_score", -1)
        val healthTrend = prefs.getString("wifi_health_trend", "INSUFFICIENT_DATA") ?: "INSUFFICIENT_DATA"
        val healthSamples = prefs.getInt("wifi_health_sample_count", 0)
        val weakPercent = prefs.getInt("wifi_health_weak_percent", 0)
        val unvalidatedPercent = prefs.getInt("wifi_health_unvalidated_percent", 0)
        val recoveryAction = prefs.getString("recovery_action", "OBSERVE") ?: "OBSERVE"
        val recoverySeverity = prefs.getString("recovery_severity", "INFO") ?: "INFO"
        val recoveryReason = prefs.getString("recovery_reason", "Waiting for network telemetry") ?: "Waiting for network telemetry"
        val recoveryStreak = prefs.getInt("recovery_failure_streak", 0)
        val recoveryCooldown = prefs.getLong("recovery_cooldown_remaining_ms", 0L)
        linkIntelligenceIndicator.text = buildString {
            append("LIVE LINK INTELLIGENCE\n")
            append("Wi-Fi state: ").append(wifiState).append("\n")
            append("Signal: ").append(if (rssi in -100..-1) "$rssi dBm • $signalQuality" else "unavailable").append("\n")
            append("Radio: ").append(if (linkSpeed > 0) "$linkSpeed Mbps • $band" else band).append("\n")
            append("Android default route: ").append(defaultRoute.replace('_', ' ')).append(" (route only; not an internet test)\n")
            append("Rolling link health: ").append(if (healthScore >= 0) "$healthScore/100" else "collecting samples")
                .append(" • ").append(healthTrend.replace('_', ' ').lowercase()).append("\n")
            append("History: ").append(healthSamples).append("/288 samples • weak signal ")
                .append(weakPercent).append("% • not validated ").append(unvalidatedPercent).append("%\n")
            append("Last transition: ").append(transition)
            append("\nADAPTIVE RECOVERY: ").append(recoveryAction.replace('_', ' '))
                .append(" • ").append(recoverySeverity.lowercase())
                .append(" • failure streak ").append(recoveryStreak)
            append("\nNext step: ").append(recoveryReason)
            if (recoveryCooldown > 0L) append("\nRecovery cooldown: ").append((recoveryCooldown + 999L) / 1000L).append(" s")
            if (graceRemaining >= 0L) append("\nFallback grace: ").append((graceRemaining + 999L) / 1000L).append(" s")
        }
        shizukuIndicator.text = buildString {
            append(if (appInstalled) "✓" else "✕").append(" Shizuku app installed\n")
            append(if (binderReady) "✓" else "✕").append(" Shizuku service running\n")
            append(if (permissionGranted) "✓" else "✕").append(" Maino permission granted\n")
            append(when {
                bridgeBound -> "✓ UserService loaded and connected"
                bridgeLoading -> "◷ UserService loading…"
                else -> "✕ UserService: $bridgeState"
            }).append("\n")
            append(if (monitorRunning) "✓" else "✕").append(" Network monitor running\n")
            append(if (dataControllerActive) "✓" else "✕")
                .append(" Smart Mobile Data: ").append(if (smartMobileDataEnabled) "ENABLED" else "DISABLED")
                .append(" • controller ").append(if (dataControllerActive) "ARMED" else "NOT READY")
                .append("\nMobile-data target: ").append(policyTarget)
                .append("\nAndroid default route: ").append(defaultRoute.replace('_', ' '))
                .append("\nSwitch read-back: ")
                .append(if (policyConfirmed) policy else "PENDING / NOT CONFIRMED")
        }
        shizukuIndicator.setTextColor(
            if (dataControllerActive && binderReady && permissionGranted) 0xFF16834A.toInt()
            else 0xFF9A6500.toInt()
        )
    }

    private fun setIndicator(view: TextView, active: Boolean, label: String, detail: String) {
        view.text = (if (active) "●" else "○") + "  " + label + "  •  " + detail
        view.setTextColor(if (active) 0xFF16834A.toInt() else 0xFF9A6500.toInt())
    }

    private fun refreshCompatibility() {
        val exempt = Android14Workarounds.batteryOptimizationIgnored(this)
        compatibility.text = if (exempt) {
            "ANDROID COMPATIBILITY\n✓ Battery optimisation exemption active\nBackground execution can still be limited by HONOR system management."
        } else {
            "ANDROID COMPATIBILITY\n! Battery optimisation is active\nEnable background survival for more reliable monitoring."
        }
    }

    private fun refreshShizukuStatus() {
        val installed = try {
            packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        } catch (_: PackageManager.NameNotFoundException) { false }
        val binderReady = try { Shizuku.pingBinder() } catch (_: Exception) { false }
        val granted = binderReady && try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) { false }
        val uid = if (binderReady) try { Shizuku.getUid() } catch (_: Exception) { -1 } else -1
        val prefs = getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE)
        val bridgeState = prefs.getString("bridge_state", "NOT_STARTED") ?: "NOT_STARTED"
        val bridgeBound = prefs.getBoolean("user_service_bound", false)
        val policy = prefs.getString("mobile_data_policy", "NOT_APPLIED") ?: "NOT_APPLIED"
        val target = prefs.getString("mobile_data_target", "UNKNOWN") ?: "UNKNOWN"
        val confirmed = prefs.getBoolean("mobile_data_confirmed", false)
        systemAccess.text = buildString {
            append("ADVANCED SYSTEM ACCESS\n")
            append(if (installed) "✓" else "✕").append(" Shizuku app: ")
                .append(if (installed) "installed" else "NOT INSTALLED").append("\n")
            append(if (binderReady) "✓" else "✕").append(" Shizuku daemon: ")
                .append(if (binderReady) "running" else "NOT RUNNING").append("\n")
            append(if (granted) "✓" else "✕").append(" Maino permission: ")
                .append(if (granted) "granted" else "NOT GRANTED").append("\n")
            append(if (bridgeBound) "✓" else "◷").append(" Privileged UserService: ")
                .append(if (bridgeBound) "LOADED • UID $uid" else bridgeState).append("\n")
            append("Mobile-data target: ").append(target).append("\n")
            append(if (confirmed) "✓" else "◷").append(" Mobile-data switch read-back: ")
                .append(if (confirmed) policy else "PENDING / NOT CONFIRMED")
        }
    }

    private fun refreshBackgroundPrivilegedAccess() {
        if (::status.isInitialized && status.text.toString().contains("active", ignoreCase = true)) {
            val intent = Intent(this, NetworkWatchService::class.java)
                .setAction(NetworkWatchService.ACTION_REFRESH_PRIVILEGED_ACCESS)
            startService(intent)
        }
    }
    private fun toggleSmartMobileData() {
        val prefs = getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE)
        val enabled = !prefs.getBoolean(NetworkWatchService.PREF_SMART_MOBILE_DATA_ENABLED, false)
        prefs.edit().putBoolean(NetworkWatchService.PREF_SMART_MOBILE_DATA_ENABLED, enabled).apply()
        if (enabled) {
            Toast.makeText(this, "Smart Mobile Data enabled. Starting network monitoring if needed.", Toast.LENGTH_LONG).show()
            if (!isMonitorRunning()) {
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    pendingSmartMobileDataPermission = true
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
                } else {
                    pendingSmartMobileDataPermission = false
                    startMonitor()
                }
            } else {
                startService(Intent(this, NetworkWatchService::class.java).setAction(NetworkWatchService.ACTION_SMART_MOBILE_DATA_CHANGED))
            }
        } else {
            Toast.makeText(this, "Smart Mobile Data disabled. Maino will leave the mobile-data switch unchanged.", Toast.LENGTH_LONG).show()
            if (isMonitorRunning()) {
                startService(Intent(this, NetworkWatchService::class.java).setAction(NetworkWatchService.ACTION_SMART_MOBILE_DATA_CHANGED))
            }
        }
        refreshFeatureIndicators()
        refreshShizukuStatus()
    }

    private fun showPhoneMacInstructions() {
        AlertDialog.Builder(this)
            .setTitle("Use the phone's factory MAC address")
            .setMessage(
                "Android controls MAC randomization per saved Wi-Fi network. Open Wi-Fi settings, select the connected network, open Privacy / MAC address type, then choose Use device MAC (wording varies by HONOR software).\n\n" +
                "Maino cannot silently force this setting on Android 14: changing an existing network's MAC policy requires privileged Wi-Fi configuration permissions that Shizuku shell access does not normally grant. This button opens system settings so you can apply the supported device setting."
            )
            .setPositiveButton("Open Wi-Fi settings") { _, _ -> startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun bindPrivilegedService() {
        val ready = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        if (!ready) {
            Toast.makeText(this, "Start Shizuku via Wireless debugging first.", Toast.LENGTH_LONG).show()
            refreshShizukuStatus()
            return
        }
        val granted = try { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED } catch (_: Throwable) { false }
        if (!granted) {
            try { Shizuku.requestPermission(REQUEST_SHIZUKU) }
            catch (_: Throwable) { }
            return
        }
        if (privilegedService != null) {
            if (getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE).getBoolean(NetworkWatchService.PREF_SMART_MOBILE_DATA_ENABLED, false)) executeMobileDataPolicy()
            return
        }
        if (!userServiceBinding) {
            userServiceBinding = true
            try { Shizuku.bindUserService(userServiceArgs, userServiceConnection) }
            catch (t: Throwable) {
                userServiceBinding = false
                systemAccess.text = "ADVANCED SYSTEM ACCESS\nCould not start UserService: ${t.message}"
            }
        }
    }

    private fun executeMobileDataPolicy() {
        if (!getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE).getBoolean(NetworkWatchService.PREF_SMART_MOBILE_DATA_ENABLED, false)) return
        val service = privilegedService ?: run { bindPrivilegedService(); return }
        val connectivity = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val validatedWifi = connectivity.allNetworks.any { network ->
            val caps = connectivity.getNetworkCapabilities(network)
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        try {
            val report = service.applyMobileDataPolicy(validatedWifi)
            systemAccess.text = "ADVANCED SYSTEM ACCESS\nWi-Fi internet validated: $validatedWifi\n$report"
        } catch (t: Throwable) {
            systemAccess.text = "ADVANCED SYSTEM ACCESS\nMobile-data operation failed: ${t.message}"
            privilegedService = null
        }
    }

    private fun showShizukuSetup() {
        val launch = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
        val message = "Maino WiFi Pilot uses Shizuku as a separately installed, user-authorised system-access bridge.\n\n" +
            "1. Install/open Shizuku.\n" +
            "2. Enable Developer options, then Wireless debugging.\n" +
            "3. In Shizuku, choose Start via Wireless debugging.\n" +
            "4. Pair using the pairing code shown by Android; enter it in Shizuku when prompted.\n" +
            "5. Return here and grant Maino WiFi Pilot Shizuku permission.\n\n" +
            "After each phone reboot, Android requires Shizuku to be started again. Maino will detect when it is unavailable."
        AlertDialog.Builder(this)
            .setTitle("Advanced System Access")
            .setMessage(message)
            .setPositiveButton(if (launch == null) "Get Shizuku" else "Open Shizuku") { _, _ ->
                if (launch != null) startActivity(launch) else startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://shizuku.rikka.app/download/")))
            }
            .setNeutralButton("Check permission") { _, _ -> requestShizukuPermissionIfReady() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun requestShizukuPermissionIfReady() {
        val ready = try { Shizuku.pingBinder() } catch (_: Exception) { false }
        if (!ready) {
            Toast.makeText(this, "Start Shizuku first, then return here.", Toast.LENGTH_LONG).show()
            refreshShizukuStatus()
            return
        }
        val granted = try { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED } catch (_: Exception) { false }
        if (granted) {
            Toast.makeText(this, "Shizuku permission already granted.", Toast.LENGTH_LONG).show()
            refreshShizukuStatus()
        } else {
            try { Shizuku.requestPermission(REQUEST_SHIZUKU) }
            catch (_: Exception) { Toast.makeText(this, "Could not request Shizuku permission. Check that its service is running.", Toast.LENGTH_LONG).show() }
        }
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        if (userServiceBinding || privilegedService != null) {
            try { Shizuku.unbindUserService(userServiceArgs, userServiceConnection, true) } catch (_: Throwable) { }
        }
        super.onDestroy()
    }

    private fun isMonitorRunning(): Boolean = try {
        val manager = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        manager.getRunningServices(100).any { it.service.className == NetworkWatchService::class.java.name }
    } catch (_: Exception) {
        status.text.toString().contains("Smart Stay Alive active")
    }

    private fun stopMonitor() {
        val prefs = getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE)
        val smartMobileDataWasEnabled = prefs.getBoolean(NetworkWatchService.PREF_SMART_MOBILE_DATA_ENABLED, false)
        prefs.edit()
            .putBoolean("monitor_enabled", false)
            .putBoolean("monitor_restore_pending", false)
            .putBoolean(NetworkWatchService.PREF_SMART_MOBILE_DATA_ENABLED, false)
            .apply()
        stopService(Intent(this, NetworkWatchService::class.java))
        status.text = if (smartMobileDataWasEnabled) {
            "● Smart Stay Alive stopped\nSmart Mobile Data automation was also disabled."
        } else {
            "● Smart Stay Alive stopped\nMonitoring is off. Other configured features remain available."
        }
        refreshFeatureIndicators()
        refreshShizukuStatus()
    }

    private fun startMonitor() {
        getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE).edit()
            .putBoolean("monitor_enabled", true)
            .putBoolean("monitor_restore_pending", false)
            .remove("monitor_restore_error")
            .apply()
        val intent = Intent(this, NetworkWatchService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        status.text = "● Smart Stay Alive active\nMonitoring Wi-Fi and validated internet separately."
        refreshFeatureIndicators()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == REQUEST_PORTAL_LOCATION && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            beginPortalRecording()
        } else if (requestCode == REQUEST_PORTAL_LOCATION) {
            Toast.makeText(this, "Location permission is required to bind the workflow to the current Wi-Fi SSID.", Toast.LENGTH_LONG).show()
        } else if (requestCode == REQUEST_NOTIFICATIONS && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            pendingSmartMobileDataPermission = false
            startMonitor()
        } else if (requestCode == REQUEST_NOTIFICATIONS) {
            val smartFeatureWasWaiting = pendingSmartMobileDataPermission ||
                getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE)
                    .getBoolean(NetworkWatchService.PREF_SMART_MOBILE_DATA_ENABLED, false)
            pendingSmartMobileDataPermission = false
            if (smartFeatureWasWaiting) {
                getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE).edit()
                    .putBoolean(NetworkWatchService.PREF_SMART_MOBILE_DATA_ENABLED, false)
                    .apply()
                Toast.makeText(this, "Smart Mobile Data remains OFF because monitoring notifications were not allowed.", Toast.LENGTH_LONG).show()
                refreshFeatureIndicators()
                refreshShizukuStatus()
            } else {
                Toast.makeText(this, "Allow notifications to see persistent monitoring status.", Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        private const val REQUEST_NOTIFICATIONS = 10
        private const val REQUEST_PORTAL_LOCATION = 11
        private const val REQUEST_SHIZUKU = 7301
    }
}
