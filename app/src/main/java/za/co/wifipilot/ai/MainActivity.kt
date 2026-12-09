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
import android.widget.EditText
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
    private lateinit var terminalOutput: TextView
    private lateinit var terminalCommandInput: EditText
    private var privilegedService: IUserService? = null
    private var userServiceBinding = false
    private lateinit var smartMobileDataToggle: Button
    private lateinit var wifiStabilizerToggle: Button
    private lateinit var wifiStabilizerStatus: TextView
    private var pendingWifiStabilizerPermission = false
    private var pendingSmartMobileDataPermission = false
    private lateinit var portalWorkflowStore: PortalWorkflowStore
    private lateinit var monitorIndicator: TextView
    private lateinit var accessibilityIndicator: TextView
    private lateinit var replayIndicator: TextView
    private lateinit var batteryIndicator: TextView
    private lateinit var shizukuIndicator: TextView
    private lateinit var linkIntelligenceIndicator: TextView
    private lateinit var portalWorkflowStatus: TextView
    private var portalReplayToggleButton: Button? = null
    private var portalInterventionToggleButton: Button? = null
    private var pendingPortalInterventionPermission = false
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
    ).daemon(false).processNameSuffix("privileged").debuggable(true).version(5)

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

        // Dark operations-console palette: restrained cyan telemetry, amber warnings,
        // high-contrast controls and no decorative clutter.
        window.statusBarColor = 0xFF080E18.toInt()
        window.navigationBarColor = 0xFF080E18.toInt()
        window.decorView.systemUiVisibility = 0

        val bg = 0xFF070C14.toInt()
        val panel = 0xFF101B2A.toInt()
        val panelRaised = 0xFF1A2A3D.toInt()
        val cyan = 0xFF5DE1F2.toInt()
        val muted = 0xFF93A8BD.toInt()
        val white = 0xFFF1F6FC.toInt()
        val line = 0xFF294158.toInt()
        val green = 0xFF67DDB0.toInt()

        fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
        fun text(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
            TextView(this).apply {
                this.text = value
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                includeFontPadding = false
            }
        fun panel(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(panel)
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), line)
            }
        }
        fun addGap(parent: LinearLayout, height: Int = 12) {
            parent.addView(android.view.View(this), LinearLayout.LayoutParams(1, dp(height)))
        }
        fun section(parent: LinearLayout, number: String, name: String, hint: String) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(text(number, 10f, cyan, true).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0xFF142C40.toInt())
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), 0xFF31566D.toInt())
                }
                setPadding(dp(8), dp(5), dp(8), dp(5))
            })
            val labels = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(11), 0, 0, 0)
            }
            labels.addView(text(name.uppercase(), 12f, white, true))
            labels.addView(text(hint, 11f, muted))
            row.addView(labels)
            parent.addView(row)
            addGap(parent, 9)
        }
        fun action(label: String, primary: Boolean = false, onClick: () -> Unit): Button =
            Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 13.5f
                setTextColor(if (primary) 0xFF07131D.toInt() else white)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (primary) cyan else panelRaised)
                    cornerRadius = dp(14).toFloat()
                    if (!primary) setStroke(dp(1), line)
                }
                minHeight = dp(50)
                stateListAnimator = null
                setPadding(dp(14), 0, dp(14), 0)
                setOnClickListener { onClick() }
            }
        fun addAction(parent: LinearLayout, button: Button, bottom: Int = 8) {
            parent.addView(button, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
            ).apply { bottomMargin = dp(bottom) })
        }
        fun smallLabel(parent: LinearLayout, value: String) {
            parent.addView(text(value, 10f, muted))
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(bg)
            setPadding(0, 0, 0, dp(22))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(28))
        }
        scroll.addView(root, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val masthead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
        brand.addView(text("MAINO  /  SYSTEMS", 10f, cyan, true))
        brand.addView(text("WiFi Pilot", 29f, white, true).apply { setPadding(0, dp(5), 0, 0) })
        masthead.addView(brand)
        masthead.addView(text("NETWORK\\nINTELLIGENCE", 9f, muted, true).apply { gravity = Gravity.END })
        root.addView(masthead)
        addGap(root, 18)

        val hero = panel().apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF172B40.toInt(), 0xFF101A29.toInt())
            ).apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), 0xFF31536B.toInt())
            }
        }
        hero.addView(text("LIVE NETWORK CONTROL", 10f, cyan, true))
        status = text("●  SYSTEM STANDBY\\nMonitoring is currently offline.", 16f, white, true).apply {
            setPadding(0, dp(12), 0, dp(14))
        }
        hero.addView(status)
        smallLabel(hero, "AUTOMATION ENGINE")
        val startButton = action("START NETWORK MONITOR", true) {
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
        monitorToggleButton = startButton
        addGap(hero, 10)
        hero.addView(startButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        root.addView(hero)
        addGap(root, 14)

        section(root, "01", "Wi-Fi stabiliser", "Wi-Fi-only health checks • conservative recovery")
        val stabilizer = panel()
        stabilizer.addView(text("WI-FI LINK GUARD", 11f, cyan, true))
        wifiStabilizerStatus = text("STANDBY • stabiliser disabled", 13f, white, true).apply {
            setPadding(0, dp(8), 0, dp(10))
        }
        stabilizer.addView(wifiStabilizerStatus)
        stabilizer.addView(text("Maino sends a small network-bound reachability check while Wi-Fi is connected. It will not switch off your Wi-Fi radio or silently use mobile data to fake a successful check.", 12f, muted).apply {
            setPadding(0, 0, 0, dp(12))
        })
        wifiStabilizerToggle = action("ENABLE WI-FI STABILISER", true) { toggleWifiStabilizer() }
        stabilizer.addView(wifiStabilizerToggle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        root.addView(stabilizer)
        addGap(root, 18)

        // One glance telemetry. Details are grouped by execution stage, not scattered.
        val telemetry = panel()
        telemetry.addView(text("SYSTEM TELEMETRY", 10f, cyan, true))
        addGap(telemetry, 10)
        status.apply { textSize = 15f }
        monitorIndicator = text("○  Network monitor  •  waiting", 12f, muted)
        accessibilityIndicator = text("○  Portal accessibility  •  not enabled", 12f, muted)
        replayIndicator = text("○  Portal replay  •  not configured", 12f, muted)
        batteryIndicator = text("○  Background execution  •  check required", 12f, muted)
        shizukuIndicator = text("○  System bridge  •  not connected", 12f, muted)
        linkIntelligenceIndicator = text("LINK INTELLIGENCE  •  collecting", 11f, muted)
        listOf(monitorIndicator, accessibilityIndicator, replayIndicator, batteryIndicator, shizukuIndicator).forEach {
            it.setPadding(0, dp(5), 0, dp(5))
            telemetry.addView(it)
        }
        addGap(telemetry, 5)
        linkIntelligenceIndicator.setPadding(0, dp(8), 0, 0)
        telemetry.addView(linkIntelligenceIndicator)
        root.addView(telemetry)
        addGap(root, 18)

        section(root, "02", "Captive portal automation", "Capture a workflow once • replay on the same Wi-Fi")
        val portalCard = panel()
        portalCard.addView(text("PORTAL WORKSPACE", 11f, cyan, true))
        portalWorkflowStatus = text("○  CHECKING RECORDER STATUS", 11f, green, true).apply {
            setPadding(0, dp(9), 0, dp(5))
        }
        portalCard.addView(portalWorkflowStatus)
        portalCard.addView(text("Record portal interactions, review saved steps and enable replay for the matching Wi-Fi network. Password fields and typed values are excluded.", 12f, muted).apply {
            setPadding(0, dp(5), 0, dp(13))
        })
        addAction(portalCard, action("OPEN PORTAL WORKSPACE", true) { showPortalRecorderMenu() })
        portalReplayToggleButton = action(
            if (portalWorkflowStore.autoReplayEnabled) "DISABLE AUTOMATIC REPLAY" else "ENABLE AUTOMATIC REPLAY"
        ) { togglePortalAutoReplay() }
        addAction(portalCard, portalReplayToggleButton!!, 0)
        portalCard.addView(text(
            "AUTOMATIC PORTAL INTERVENTION",
            10f, cyan, true
        ).apply { setPadding(0, dp(14), 0, dp(5)) })
        portalCard.addView(text(
            "Detects expired Wi-Fi sign-in sessions even with no recording. Maino attempts to open the sign-in page and always provides a prominent notification fallback when Android blocks background launches.",
            12f, muted
        ).apply { setPadding(0, dp(3), 0, dp(10)) })
        portalInterventionToggleButton = action(
            if (getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE)
                    .getBoolean(NetworkWatchService.PREF_PORTAL_AUTO_OPEN_ENABLED, true))
                "DISABLE AUTOMATIC PORTAL INTERVENTION" else "ENABLE AUTOMATIC PORTAL INTERVENTION"
        ) { togglePortalIntervention() }
        addAction(portalCard, portalInterventionToggleButton!!, 0)
        root.addView(portalCard)
        addGap(root, 18)

        section(root, "03", "System authorisation", "Shizuku bridge for supported privileged operations")
        val access = panel()
        systemAccess = text("SYSTEM BRIDGE\\nChecking Shizuku status…", 11f, muted)
        access.addView(systemAccess)
        addGap(access, 12)
        addAction(access, action("AUTHORISE SYSTEM ACCESS") { showShizukuSetup() })
        root.addView(access)
        addGap(root, 18)

        section(root, "04", "Shizuku command centre", "Rish-compatible privileged bridge • fixed safe command allowlist")
        val commandCentre = panel()
        commandCentre.addView(text("PRIVILEGED TERMINAL", 11f, cyan, true))
        commandCentre.addView(text(
            "Uses Maino's existing Shizuku UserService. Approved Wi-Fi/network diagnostics and recovery only; arbitrary shell scripts are blocked.",
            12f, muted
        ).apply { setPadding(0, dp(7), 0, dp(10)) })
        terminalCommandInput = EditText(this).apply {
            hint = "help | wifi status | wifi diagnostics | wifi recover | wifi scan | network status"
            setSingleLine(true)
            textSize = 12f
            setTextColor(white)
            setHintTextColor(muted)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF08121E.toInt())
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), line)
            }
        }
        commandCentre.addView(terminalCommandInput, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(50)
        ))
        addGap(commandCentre, 8)
        addAction(commandCentre, action("RUN APPROVED COMMAND") {
            executeTerminalCommand(terminalCommandInput.text.toString())
        })
        addAction(commandCentre, action("INJECT ALL WI-FI WORKAROUNDS", true) {
            AlertDialog.Builder(this)
                .setTitle("Apply Wi-Fi recovery sequence?")
                .setMessage("Maino will verify Shizuku access, cycle the Wi-Fi radio, request a fresh scan and read back Wi-Fi service state. Your current Wi-Fi connection will briefly disconnect. Saved credentials are not changed. Continue?")
                .setPositiveButton("Inject workarounds") { _, _ -> executeWorkaroundInjection() }
                .setNegativeButton("Cancel", null)
                .show()
        })
        terminalOutput = text("○ TERMINAL READY\nConnect Shizuku and grant Maino permission to begin.", 11f, muted).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF050A10.toInt())
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), line)
            }
        }
        commandCentre.addView(terminalOutput, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(190)
        ))
        root.addView(commandCentre)
        addGap(root, 18)

        section(root, "05", "Optional mobile-data fallback", "Secondary feature • off until you explicitly enable it")
        val connectivity = panel()
        connectivity.addView(text("SMART MOBILE DATA", 11f, cyan, true))
        connectivity.addView(text("Automatically uses cellular data only when Wi-Fi internet is unavailable.", 12f, muted).apply {
            setPadding(0, dp(7), 0, dp(12))
        })
        smartMobileDataToggle = action("ENABLE SMART FAILOVER") { toggleSmartMobileData() }
        connectivity.addView(smartMobileDataToggle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)))
        root.addView(connectivity)
        addGap(root, 18)

        section(root, "06", "Diagnostics & device readiness", "Only required maintenance controls")
        val diagnostics = panel()
        compatibility = text("DEVICE READINESS\\nChecking background restrictions…", 12f, muted)
        diagnostics.addView(compatibility)
        addGap(diagnostics, 10)
        addAction(diagnostics, action("OPTIMISE BACKGROUND EXECUTION") {
            if (Android14Workarounds.batteryOptimizationIgnored(this@MainActivity)) {
                Toast.makeText(this@MainActivity, "Background exemption is already active.", Toast.LENGTH_LONG).show()
            } else Android14Workarounds.requestBatteryExemption(this@MainActivity)
        })
        // Portal simulation now lives beside the recorder it validates.
        root.addView(diagnostics)
        addGap(root, 18)

        root.addView(text("LOCAL CONTROL  •  NO CLOUD ACCOUNT REQUIRED", 9f, muted, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        })

        setContentView(scroll)
        Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        // Automatic portal intervention is enabled by default. Start the
        // persistent network observer once notification permission is available.
        val portalInterventionEnabled = getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE)
            .getBoolean(NetworkWatchService.PREF_PORTAL_AUTO_OPEN_ENABLED, true)
        if (portalInterventionEnabled && !isMonitorRunning() &&
            (Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)) {
            startMonitor()
        }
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
        addAction("1  •  Start a new recording") { requestPortalRecordingPermission() }
        addAction("2  •  Review saved interactions") { showPortalWorkflowReview() }
        addAction("3  •  Toggle automatic replay") { togglePortalAutoReplay() }
        addAction("TEST  •  Run portal simulator") {
            startActivity(Intent(this@MainActivity, PortalSimulationActivity::class.java))
        }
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
                .setMessage("Maino needs its Accessibility Service enabled to show the floating controls and capture safe portal gestures. No recording can happen until Android enables this service.")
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
            .setMessage("The floating recorder is ready for this Wi-Fi network. Switch to the captive-portal page, then tap Start Recording. Maino captures taps, long presses and swipes and forwards them to the portal. Text fields and password entry are excluded. Use Stop & Save on the floating panel when finished.")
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

    private fun togglePortalIntervention() {
        val prefs = getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE)
        val currentlyEnabled = prefs.getBoolean(NetworkWatchService.PREF_PORTAL_AUTO_OPEN_ENABLED, true)
        val notificationsAllowed = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (currentlyEnabled && !notificationsAllowed) {
            pendingPortalInterventionPermission = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            return
        }
        val enabled = !currentlyEnabled
        prefs.edit()
            .putBoolean(NetworkWatchService.PREF_PORTAL_AUTO_OPEN_ENABLED, enabled)
            .putLong("portal_intervention_last_elapsed", -1L)
            .apply()
        if (enabled) {
            if (!notificationsAllowed) {
                pendingPortalInterventionPermission = true
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
                refreshFeatureIndicators()
                return
            }
            if (!isMonitorRunning()) startMonitor()
            else startService(Intent(this, NetworkWatchService::class.java)
                .setAction(NetworkWatchService.ACTION_PORTAL_INTERVENTION_CHANGED))
            Toast.makeText(this,
                "Automatic portal intervention enabled. Keep Smart Stay Alive running for background detection.",
                Toast.LENGTH_LONG).show()
        } else {
            pendingPortalInterventionPermission = false
            getSystemService(android.app.NotificationManager::class.java)
                .cancel(NetworkWatchService.PORTAL_INTERVENTION_NOTIFICATION_ID)
            if (isMonitorRunning()) {
                startService(Intent(this, NetworkWatchService::class.java)
                    .setAction(NetworkWatchService.ACTION_PORTAL_INTERVENTION_CHANGED))
            }
            Toast.makeText(this, "Automatic portal intervention disabled.", Toast.LENGTH_LONG).show()
        }
        refreshFeatureIndicators()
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
        monitorToggleButton?.text = if (monitorRunning) "STOP NETWORK MONITOR" else "START NETWORK MONITOR"
        val smartDataEnabled = getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE)
            .getBoolean(NetworkWatchService.PREF_SMART_MOBILE_DATA_ENABLED, false)
        smartMobileDataToggle.text = if (smartDataEnabled) "DISABLE SMART FAILOVER" else "ENABLE SMART FAILOVER"
        portalReplayToggleButton?.text = if (portalWorkflowStore.autoReplayEnabled) "DISABLE AUTOMATIC REPLAY" else "ENABLE AUTOMATIC REPLAY"
        val enabled = try { Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) } catch (_: Exception) { null }
        val serviceName = ComponentName(this, PortalAccessibilityService::class.java).flattenToString()
        val accessibilityOn = enabled?.split(":")?.any { it.equals(serviceName, true) } == true
        setIndicator(accessibilityIndicator, accessibilityOn, "Portal accessibility", if (accessibilityOn) "service enabled" else "not enabled")
        val steps = portalWorkflowStore.loadSteps().size
        val replayOn = portalWorkflowStore.autoReplayEnabled && steps > 0
        setIndicator(replayIndicator, replayOn, "Captive portal auto-replay", when { replayOn -> "enabled • $steps saved actions"; steps > 0 -> "off • $steps actions saved"; else -> "not configured" })
        if (::portalWorkflowStatus.isInitialized) {
            portalWorkflowStatus.text = when {
                portalWorkflowStore.recordingArmed -> "●  RECORDER ARMED • ${steps} SAVED ACTIONS"
                !accessibilityOn -> "○  ACCESSIBILITY SERVICE REQUIRED"
                replayOn -> "●  REPLAY ENABLED • ${steps} SAVED ACTIONS"
                steps > 0 -> "●  WORKFLOW SAVED • ${steps} ACTIONS READY"
                else -> "○  NO WORKFLOW SAVED • READY TO RECORD"
            }
            portalWorkflowStatus.setTextColor(if (accessibilityOn && (steps > 0 || portalWorkflowStore.recordingArmed)) 0xFF67DDB0.toInt() else 0xFFF0C477.toInt())
        }
        val batteryOn = Android14Workarounds.batteryOptimizationIgnored(this)
        setIndicator(batteryIndicator, batteryOn, "Background survival", if (batteryOn) "battery exemption active" else "battery optimisation may restrict background work")
        val prefs = getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE)
        val stabilizerEnabled = prefs.getBoolean(NetworkWatchService.PREF_WIFI_STABILIZER_ENABLED, false)
        wifiStabilizerToggle.text = if (stabilizerEnabled) "DISABLE WI-FI STABILISER" else "ENABLE WI-FI STABILISER"
        wifiStabilizerToggle.setTextColor(if (stabilizerEnabled) 0xFF61D6A6.toInt() else 0xFF07131D.toInt())
        val keepAliveResult = prefs.getString("wifi_keepalive_result", "WAITING") ?: "WAITING"
        val keepAliveAction = prefs.getString("wifi_stabilizer_action", "WAIT_FOR_NETWORK") ?: "WAIT_FOR_NETWORK"
        val keepAliveFailures = prefs.getInt("wifi_keepalive_failure_streak", 0)
        val keepAliveAge = prefs.getLong("wifi_keepalive_last_elapsed", 0L)
        val keepAliveAgeText = if (keepAliveAge > 0L)
            "${((android.os.SystemClock.elapsedRealtime() - keepAliveAge).coerceAtLeast(0L) / 1000L)}s ago"
            else "not yet run"
        wifiStabilizerStatus.text = buildString {
            append(if (stabilizerEnabled) "ACTIVE" else "STANDBY").append(" • ")
            append(prefs.getString("wifi_state", "UNKNOWN") ?: "UNKNOWN").append("\n")
            append("Last Wi-Fi probe: ").append(keepAliveResult.replace('_', ' ')).append(" • ").append(keepAliveAgeText)
            append("\nRecovery assessment: ").append(keepAliveAction.replace('_', ' '))
            append(" • failure streak ").append(keepAliveFailures)
            val radioResult = prefs.getString("wifi_radio_recovery_result", "WAITING") ?: "WAITING"
            val shizukuGranted = prefs.getBoolean("shizuku_permission_granted", false)
            val shizukuBridgeReady = prefs.getBoolean("user_service_bound", false)
            append("\nRadio recovery: ")
            append(when {
                radioResult == "VERIFIED" -> "last radio cycle verified"
                radioResult == "IN_PROGRESS" -> "radio cycle in progress"
                radioResult == "SHIZUKU_AUTHORIZATION_REQUIRED" -> "Shizuku authorisation required"
                radioResult == "SHIZUKU_BRIDGE_CONNECTING" -> "Shizuku bridge connecting"
                radioResult == "CIRCUIT_BREAKER_OPEN" -> "reset limit reached • inspect router/upstream"
                shizukuBridgeReady -> "armed • max 2 radio cycles per 30 minutes"
                shizukuGranted -> "Shizuku bridge connecting"
                else -> "requires Shizuku authorisation"
            })
        }
        wifiStabilizerStatus.setTextColor(if (stabilizerEnabled) 0xFF61D6A6.toInt() else 0xFF8FA3B8.toInt())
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
        val linkFault = prefs.getString("wifi_link_fault", "WAITING_FOR_LINK_PROPERTIES")
            ?: "WAITING_FOR_LINK_PROPERTIES"
        val linkFaultAge = prefs.getLong("wifi_link_fault_updated_elapsed", 0L)
        val linkFaultAgeText = if (linkFaultAge > 0L)
            "${((android.os.SystemClock.elapsedRealtime() - linkFaultAge).coerceAtLeast(0L) / 1000L)}s ago"
        else "not sampled"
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
        val linkPrediction = prefs.getString("wifi_link_prediction", "INSUFFICIENT_DATA") ?: "INSUFFICIENT_DATA"
        val linkPredictionReason = prefs.getString("wifi_link_prediction_reason", "Collecting link samples") ?: "Collecting link samples"
        linkIntelligenceIndicator.text = buildString {
            append("LIVE LINK INTELLIGENCE\n")
            append("Wi-Fi state: ").append(wifiState).append("\n")
            append("Link diagnosis: ").append(linkFault.replace('_', ' ').lowercase())
                .append(" • ").append(linkFaultAgeText).append("\n")
            append("Signal: ").append(if (rssi in -100..-1) "$rssi dBm • $signalQuality" else "unavailable").append("\n")
            append("Radio: ").append(if (linkSpeed > 0) "$linkSpeed Mbps • $band" else band).append("\n")
            append("Android default route: ").append(defaultRoute.replace('_', ' ')).append(" (route only; not an internet test)\n")
            append("Rolling link health: ").append(if (healthScore >= 0) "$healthScore/100" else "collecting samples")
                .append(" • ").append(healthTrend.replace('_', ' ').lowercase()).append("\n")
            append("Early warning: ").append(linkPrediction.replace("_", " ").lowercase()).append(" • ").append(linkPredictionReason).append("\n")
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
    private fun toggleWifiStabilizer() {
        val prefs = getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE)
        val enabled = !prefs.getBoolean(NetworkWatchService.PREF_WIFI_STABILIZER_ENABLED, false)
        if (enabled && Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingWifiStabilizerPermission = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            return
        }
        prefs.edit().putBoolean(NetworkWatchService.PREF_WIFI_STABILIZER_ENABLED, enabled).apply()
        if (enabled && !isMonitorRunning()) {
            startMonitor()
        } else if (isMonitorRunning()) {
            startService(Intent(this, NetworkWatchService::class.java)
                .setAction(NetworkWatchService.ACTION_WIFI_STABILIZER_CHANGED))
        }
        Toast.makeText(this,
            if (enabled) "Wi-Fi stabiliser enabled. Keep-alive checks are bound to Wi-Fi only."
            else "Wi-Fi stabiliser disabled. Existing Wi-Fi monitoring remains available.",
            Toast.LENGTH_LONG).show()
        refreshFeatureIndicators()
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

    private fun executeTerminalCommand(command: String) {
        val service = privilegedService
        if (service == null) {
            terminalOutput.text = "WAITING FOR SHIZUKU\nConnect Shizuku and grant Maino permission first."
            bindPrivilegedService()
            return
        }
        terminalOutput.text = "RUNNING\n$command"
        Thread({
            val result = try { service.runTerminalCommand(command) }
            catch (t: Throwable) { "FAILED: ${t.javaClass.simpleName}: ${t.message}" }
            runOnUiThread {
                if (!isFinishing) terminalOutput.text = "COMMAND: $command\n\n$result"
            }
        }, "MainoTerminalCommand").start()
    }

    private fun executeWorkaroundInjection() {
        val service = privilegedService
        if (service == null) {
            terminalOutput.text = "WAITING FOR SHIZUKU\nConnect Shizuku and grant Maino permission first."
            bindPrivilegedService()
            return
        }
        terminalOutput.text = "RUNNING WORKAROUND SEQUENCE\nDo not toggle Wi-Fi manually while this is running."
        Thread({
            val result = try { service.injectWifiWorkarounds() }
            catch (t: Throwable) { "FAILED: ${t.javaClass.simpleName}: ${t.message}" }
            runOnUiThread {
                if (!isFinishing) terminalOutput.text = "WORKAROUND INJECTION REPORT\n\n$result"
            }
        }, "MainoWorkaroundInjection").start()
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
            if (pendingWifiStabilizerPermission) {
                pendingWifiStabilizerPermission = false
                getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE).edit()
                    .putBoolean(NetworkWatchService.PREF_WIFI_STABILIZER_ENABLED, true).apply()
            }
            pendingSmartMobileDataPermission = false
            startMonitor()
            if (pendingPortalInterventionPermission) {
                pendingPortalInterventionPermission = false
                if (!isMonitorRunning()) startMonitor()
            }
        } else if (requestCode == REQUEST_NOTIFICATIONS) {
            pendingWifiStabilizerPermission = false
            val portalFeatureWasWaiting = pendingPortalInterventionPermission
            pendingPortalInterventionPermission = false
            if (portalFeatureWasWaiting) {
                getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE).edit()
                    .putBoolean(NetworkWatchService.PREF_PORTAL_AUTO_OPEN_ENABLED, false)
                    .apply()
                Toast.makeText(this, "Automatic portal intervention was switched off because notifications are required for its fallback alert.", Toast.LENGTH_LONG).show()
            }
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
