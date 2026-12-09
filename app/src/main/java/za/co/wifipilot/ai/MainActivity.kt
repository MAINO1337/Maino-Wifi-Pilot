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
    private lateinit var dashboardStatusOutput: TextView
    private lateinit var terminalCommandInput: EditText
    private var privilegedService: IUserService? = null
    private var userServiceBinding = false
    private lateinit var smartMobileDataToggle: Button
    private lateinit var wifiStabilizerToggle: Button
    private lateinit var wifiStabilizerStatus: TextView
    private var pendingWifiStabilizerPermission = false
    private var pendingSmartMobileDataPermission = false
    private var terminalEventLine = "BOOT COMPLETE // awaiting live telemetry"
    private var terminalCursorVisible = true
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
                terminalCursorVisible = !terminalCursorVisible
                refreshTerminalDashboard()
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

        // Fallout-inspired retro-futurist terminal console.
        window.statusBarColor = 0xFF07130D.toInt()
        window.navigationBarColor = 0xFF07130D.toInt()
        window.decorView.systemUiVisibility = 0

        val bg = 0xFF080E0A.toInt()
        val panel = 0xFF101B13.toInt()
        val panelRaised = 0xFF1A2A1D.toInt()
        val phosphor = 0xFF8CFF9B.toInt()
        val amber = 0xFFFFC66D.toInt()
        val muted = 0xFF9AB39B.toInt()
        val white = 0xFFE6F3E5.toInt()
        val line = 0xFF38533A.toInt()

        fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
        fun text(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
            TextView(this).apply {
                this.text = value
                textSize = size
                setTextColor(color)
                typeface = android.graphics.Typeface.create("monospace",
                    if (bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                includeFontPadding = false
            }
        fun card(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(13), dp(14), dp(13))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(panel)
                cornerRadius = dp(7).toFloat()
                setStroke(dp(1), line)
            }
        }
        fun gap(parent: LinearLayout, height: Int = 12) {
            parent.addView(android.view.View(this), LinearLayout.LayoutParams(1, dp(height)))
        }
        fun heading(parent: LinearLayout, code: String, title: String) {
            parent.addView(text("$code  // $title", 11f, phosphor, true))
            gap(parent, 7)
        }
        fun action(label: String, primary: Boolean = false, onClick: () -> Unit): Button =
            Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 12f
                typeface = android.graphics.Typeface.create("monospace", android.graphics.Typeface.BOLD)
                setTextColor(if (primary) 0xFF07130D.toInt() else phosphor)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (primary) phosphor else panelRaised)
                    cornerRadius = dp(5).toFloat()
                    setStroke(dp(1), if (primary) phosphor else line)
                }
                minHeight = dp(48)
                stateListAnimator = null
                setPadding(dp(10), 0, dp(10), 0)
                setOnClickListener { onClick() }
            }
        fun addAction(parent: LinearLayout, button: Button, bottom: Int = 8) {
            parent.addView(button, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
            ).apply { bottomMargin = dp(bottom) })
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(bg)
            setPadding(0, 0, 0, dp(22))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(18), dp(14), dp(28))
        }
        scroll.addView(root, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        root.addView(text("MAINO INDUSTRIES  //  PERSONAL NETWORK SYSTEM", 9f, phosphor, true))
        root.addView(text("WIFI PILOT  [FIELD TERMINAL]", 21f, white, true).apply {
            setPadding(0, dp(5), 0, dp(3))
        })
        root.addView(text("ANDROID 14 TARGET  •  HONOR DEVICE VALIDATION PENDING", 9f, muted))
        gap(root, 12)

        val terminalFrame = card().apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF030904.toInt())
                cornerRadius = dp(6).toFloat()
                setStroke(dp(2), 0xFF527A45.toInt())
            }
        }
        val terminalHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        terminalHeader.addView(text("●", 11f, phosphor, true))
        terminalHeader.addView(text("  MAINFRAME / LIVE SYSTEM DIAGNOSTICS", 10f, phosphor, true))
        terminalHeader.addView(text("  [LOCAL]", 9f, amber, true).apply { gravity = Gravity.END })
        terminalFrame.addView(terminalHeader)
        gap(terminalFrame, 8)
        terminalFrame.addView(text("────────────────────────────────────", 10f, 0xFF527A45.toInt()))
        terminalOutput = text(
            "BOOT SEQUENCE INITIALISED\n> Loading network modules...\n> Awaiting live system telemetry_",
            10.5f, phosphor
        ).apply {
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, dp(8), 0, dp(8))
            setTextIsSelectable(true)
        }
        terminalFrame.addView(terminalOutput)
        terminalFrame.addView(text("SYSTEM STATE // FEATURE FLAGS", 9f, amber, true).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(0, dp(7), 0, dp(4))
        })
        dashboardStatusOutput = text(">> system.check()\\n>> awaiting device permissions...", 9.5f, phosphor).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF020602.toInt())
                cornerRadius = dp(3).toFloat()
                setStroke(dp(1), 0xFF294329.toInt())
            }
        }
        terminalFrame.addView(dashboardStatusOutput)
        terminalFrame.addView(text("────────────────────────────────────", 10f, 0xFF527A45.toInt()))
        terminalFrame.addView(text("LIVE OUTPUT  •  READ-ONLY STATUS  •  USER-AUTHORISED ACTIONS", 8f, muted).apply {
            setPadding(0, dp(7), 0, 0)
        })
        root.addView(terminalFrame)
        gap(root, 17)

        // Backing status views remain available to existing permission/state logic.
        status = text("SYSTEM STANDBY", 1f, bg)
        compatibility = text("", 1f, bg)
        systemAccess = text("", 1f, bg)
        wifiStabilizerStatus = text("", 1f, bg)
        monitorIndicator = text("", 1f, bg)
        accessibilityIndicator = text("", 1f, bg)
        replayIndicator = text("", 1f, bg)
        batteryIndicator = text("", 1f, bg)
        shizukuIndicator = text("", 1f, bg)
        linkIntelligenceIndicator = text("", 1f, bg)
        portalWorkflowStatus = text("", 1f, bg)

        heading(root, "01", "NETWORK OPERATIONS")
        val networkCard = card()
        monitorToggleButton = action("START / STOP NETWORK MONITOR", true) {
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
        addAction(networkCard, monitorToggleButton!!, 6)
        wifiStabilizerToggle = action("ENABLE / DISABLE WI-FI STABILISER") { toggleWifiStabilizer() }
        addAction(networkCard, wifiStabilizerToggle, 0)
        root.addView(networkCard)
        gap(root, 14)

        heading(root, "02", "CAPTIVE PORTAL SYSTEM")
        val portalCard = card()
        addAction(portalCard, action("OPEN PORTAL RECORDER / WORKSPACE", true) { showPortalRecorderMenu() }, 6)
        portalReplayToggleButton = action(
            if (portalWorkflowStore.autoReplayEnabled) "DISABLE AUTOMATIC REPLAY" else "ENABLE AUTOMATIC REPLAY"
        ) { togglePortalAutoReplay() }
        addAction(portalCard, portalReplayToggleButton!!, 6)
        portalInterventionToggleButton = action(
            if (getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE)
                    .getBoolean(NetworkWatchService.PREF_PORTAL_AUTO_OPEN_ENABLED, true))
                "DISABLE AUTOMATIC PORTAL OPEN" else "ENABLE AUTOMATIC PORTAL OPEN"
        ) { togglePortalIntervention() }
        addAction(portalCard, portalInterventionToggleButton!!, 0)
        root.addView(portalCard)
        gap(root, 14)

        heading(root, "03", "PRIVILEGED SYSTEM BRIDGE")
        val accessCard = card()
        addAction(accessCard, action("AUTHORISE / CONNECT SHIZUKU", true) { showShizukuSetup() }, 0)
        root.addView(accessCard)
        gap(root, 14)

        heading(root, "04", "COMMAND CONSOLE")
        val commandCard = card()
        terminalCommandInput = EditText(this).apply {
            hint = "help | wifi status | wifi diagnostics | wifi recover | wifi scan"
            setSingleLine(true)
            textSize = 11f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(phosphor)
            setHintTextColor(muted)
            setPadding(dp(11), dp(10), dp(11), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFF030904.toInt())
                cornerRadius = dp(4).toFloat()
                setStroke(dp(1), line)
            }
        }
        commandCard.addView(terminalCommandInput, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(48)
        ))
        gap(commandCard, 8)
        addAction(commandCard, action("EXECUTE APPROVED COMMAND") {
            executeTerminalCommand(terminalCommandInput.text.toString())
        }, 6)
        addAction(commandCard, action("INJECT ALL WI-FI WORKAROUNDS", true) {
            AlertDialog.Builder(this)
                .setTitle("Execute Wi-Fi recovery sequence?")
                .setMessage("Maino will verify Shizuku access, cycle the Wi-Fi radio, request a fresh scan and read back Wi-Fi service state. Your current Wi-Fi connection will briefly disconnect. Saved credentials are not changed. Continue?")
                .setPositiveButton("EXECUTE") { _, _ -> executeWorkaroundInjection() }
                .setNegativeButton("CANCEL", null)
                .show()
        }, 0)
        root.addView(commandCard)
        gap(root, 14)

        heading(root, "05", "CONNECTIVITY FALLBACK")
        val fallbackCard = card()
        smartMobileDataToggle = action("ENABLE / DISABLE SMART MOBILE DATA", true) { toggleSmartMobileData() }
        addAction(fallbackCard, smartMobileDataToggle, 0)
        root.addView(fallbackCard)
        gap(root, 14)

        heading(root, "06", "DEVICE ACCESS & TESTING")
        val deviceCard = card()
        addAction(deviceCard, action("OPTIMISE BACKGROUND EXECUTION") {
            if (Android14Workarounds.batteryOptimizationIgnored(this@MainActivity)) {
                Toast.makeText(this@MainActivity, "Background exemption is already active.", Toast.LENGTH_LONG).show()
            } else Android14Workarounds.requestBatteryExemption(this@MainActivity)
        }, 6)
        addAction(deviceCard, action("RUN CAPTIVE PORTAL SIMULATOR") {
            startActivity(Intent(this@MainActivity, PortalSimulationActivity::class.java))
        }, 0)
        root.addView(deviceCard)
        gap(root, 16)
        root.addView(text("END OF CONTROL INDEX  //  LOCAL DEVICE AUTHORITY", 8f, muted, true).apply {
            gravity = Gravity.CENTER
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
        val portalAutoOpen = getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE)
            .getBoolean(NetworkWatchService.PREF_PORTAL_AUTO_OPEN_ENABLED, true)
        portalInterventionToggleButton?.text = if (portalAutoOpen) "DISABLE AUTOMATIC PORTAL OPEN" else "ENABLE AUTOMATIC PORTAL OPEN"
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
        refreshTerminalDashboard()
    }

    private fun refreshTerminalDashboard() {
        if (!::terminalOutput.isInitialized || !::portalWorkflowStore.isInitialized) return
        val prefs = getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE)
        val monitor = isMonitorRunning()
        val wifiState = prefs.getString("wifi_state", "UNKNOWN") ?: "UNKNOWN"
        val rssi = prefs.getInt("wifi_rssi_dbm", -127)
        val signal = if (rssi in -100..-1) "$rssi dBm" else "not sampled"
        val stabilizer = prefs.getBoolean(NetworkWatchService.PREF_WIFI_STABILIZER_ENABLED, false)
        val portalOpen = prefs.getBoolean(NetworkWatchService.PREF_PORTAL_AUTO_OPEN_ENABLED, true)
        val accessibility = try {
            val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            val component = ComponentName(this, PortalAccessibilityService::class.java).flattenToString()
            enabled?.split(":")?.any { it.equals(component, true) } == true
        } catch (_: Throwable) { false }
        val savedSteps = portalWorkflowStore.loadSteps().size
        val replay = portalWorkflowStore.autoReplayEnabled && savedSteps > 0
        val recorder = when {
            portalWorkflowStore.recordingArmed -> "ARMED"
            savedSteps > 0 -> "$savedSteps ACTIONS SAVED"
            else -> "NOT CONFIGURED"
        }
        val battery = Android14Workarounds.batteryOptimizationIgnored(this)
        val shizukuInstalled = try {
            packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        } catch (_: Throwable) { false }
        val shizukuRunning = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        val shizukuGranted = shizukuRunning && try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) { false }
        val bridgeBound = prefs.getBoolean("user_service_bound", false)
        val prediction = prefs.getString("wifi_link_prediction", "INSUFFICIENT_DATA") ?: "INSUFFICIENT_DATA"
        val fault = prefs.getString("wifi_link_fault", "WAITING_FOR_LINK_PROPERTIES")
            ?: "WAITING_FOR_LINK_PROPERTIES"
        val recovery = prefs.getString("recovery_action", "OBSERVE") ?: "OBSERVE"
        val mobileData = prefs.getBoolean(NetworkWatchService.PREF_SMART_MOBILE_DATA_ENABLED, false)
        val lastProbe = prefs.getString("wifi_keepalive_result", "WAITING") ?: "WAITING"
        terminalOutput.text = buildString {
            append("MAINO // NETWORK CONTROL KERNEL v1.x\n")
            append("========================================\n")
            append("SYS.MONITOR      : ").append(if (monitor) "ACTIVE" else "STOPPED").append("\n")
            append("WIFI.LINK        : ").append(wifiState).append("  /  RSSI ").append(signal).append("\n")
            append("WIFI.STABILISER  : ").append(if (stabilizer) "ENABLED" else "DISABLED")
                .append("  /  PROBE ").append(lastProbe).append("\n")
            append("PORTAL.AUTO-OPEN : ").append(if (portalOpen) "ENABLED" else "DISABLED").append("\n")
            append("PORTAL.ACCESS    : ").append(if (accessibility) "AUTHORISED" else "NOT ENABLED").append("\n")
            append("PORTAL.RECORDER  : ").append(recorder).append("\n")
            append("PORTAL.REPLAY    : ").append(if (replay) "ARMED" else "OFF").append("\n")
            append("SHIZUKU.APP      : ").append(if (shizukuInstalled) "DETECTED" else "NOT INSTALLED").append("\n")
            append("SHIZUKU.DAEMON   : ").append(if (shizukuRunning) "RUNNING" else "OFFLINE").append("\n")
            append("SHIZUKU.ACCESS   : ").append(if (shizukuGranted) "GRANTED" else "NOT GRANTED").append("\n")
            append("USER.SERVICE     : ").append(if (bridgeBound) "CONNECTED" else "NOT CONNECTED").append("\n")
            append("BACKGROUND      : ").append(if (battery) "EXEMPTION ACTIVE" else "RESTRICTIONS PRESENT").append("\n")
            append("LINK.PREDICTION  : ").append(prediction.replace('_', ' ')).append("\n")
            append("FAULT.DIAGNOSIS  : ").append(fault.replace('_', ' ')).append("\n")
            append("RECOVERY.POLICY  : ").append(recovery.replace('_', ' ')).append("\n")
            append("MOBILE.DATA      : ").append(if (mobileData) "ENABLED" else "DISABLED").append("\n")
            append("----------------------------------------\n")
            append("> ").append(terminalEventLine.take(900)).append(if (terminalCursorVisible) "█" else " ")
        }
    }


    /**
     * Verified module state rendered as terminal output. Kept separate from
     * command transcripts so a command cannot hide the actual feature flags.
     */
    private fun renderDashboardTerminal() {
        if (!::dashboardStatusOutput.isInitialized || !::portalWorkflowStore.isInitialized) return
        val prefs = getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, MODE_PRIVATE)
        val monitorRunning = isMonitorRunning()
        val stabilizer = prefs.getBoolean(NetworkWatchService.PREF_WIFI_STABILIZER_ENABLED, false)
        val portalAutoOpen = prefs.getBoolean(NetworkWatchService.PREF_PORTAL_AUTO_OPEN_ENABLED, true)
        val replayEnabled = portalWorkflowStore.autoReplayEnabled
        val savedActions = portalWorkflowStore.loadSteps().size
        val accessibilityEnabled = try {
            val active = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            val expected = ComponentName(this, PortalAccessibilityService::class.java).flattenToString()
            active?.split(":")?.any { it.equals(expected, ignoreCase = true) } == true
        } catch (_: Throwable) { false }
        val notificationAllowed = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val batteryExempt = Android14Workarounds.batteryOptimizationIgnored(this)
        val shizukuRunning = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        val shizukuGranted = shizukuRunning && try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) { false }
        val bridgeBound = prefs.getBoolean("user_service_bound", false)
        val mobileData = prefs.getBoolean(NetworkWatchService.PREF_SMART_MOBILE_DATA_ENABLED, false)
        val wifiState = prefs.getString("wifi_state", "WAITING_FOR_SAMPLE") ?: "WAITING_FOR_SAMPLE"
        val linkFault = prefs.getString("wifi_link_fault", "AWAITING_DIAGNOSTICS") ?: "AWAITING_DIAGNOSTICS"
        val prediction = prefs.getString("wifi_link_prediction", "INSUFFICIENT_DATA") ?: "INSUFFICIENT_DATA"
        val rows = listOf(
            ">> maino.status --live",
            "CORE.MONITOR       = " + if (monitorRunning) "ONLINE" else "OFFLINE",
            "WIFI.STABILISER    = " + if (stabilizer) "ENABLED" else "DISABLED",
            "PORTAL.AUTO_OPEN   = " + if (portalAutoOpen) "ARMED" else "DISABLED",
            "PORTAL.AUTO_REPLAY = " + when {
                replayEnabled && savedActions > 0 -> "ENABLED [$savedActions ACTIONS]"
                replayEnabled -> "ENABLED [NO RECORDING]"
                savedActions > 0 -> "DISABLED [$savedActions SAVED]"
                else -> "NOT CONFIGURED"
            },
            "PORTAL.ACCESS      = " + if (accessibilityEnabled) "AUTHORISED" else "NOT ENABLED",
            "NOTIFICATIONS      = " + if (notificationAllowed) "GRANTED" else "BLOCKED",
            "SHIZUKU.BRIDGE     = " + when {
                bridgeBound -> "CONNECTED"
                shizukuGranted -> "PERMISSION GRANTED"
                shizukuRunning -> "DAEMON RUNNING / NOT AUTHORISED"
                else -> "OFFLINE"
            },
            "MOBILE.DATA.BACKUP = " + if (mobileData) "ENABLED" else "OFF",
            "BACKGROUND.MODE   = " + if (batteryExempt) "EXEMPT" else "BATTERY RESTRICTED",
            "WIFI.STATE         = $wifiState",
            "LINK.FAULT         = $linkFault",
            "LINK.PREDICTION    = $prediction",
            ">> status.refresh() = OK"
        )
        dashboardStatusOutput.text = rows.joinToString("\\n")
        renderDashboardTerminal()\n    }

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
        refreshTerminalDashboard()
        renderDashboardTerminal()\n    }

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
            terminalEventLine = "COMMAND BLOCKED // Shizuku is not connected; requesting authorisation."
            refreshTerminalDashboard()
            bindPrivilegedService()
            return
        }
        terminalEventLine = "EXECUTING: $command"
        refreshTerminalDashboard()
        Thread({
            val result = try { service.runTerminalCommand(command) }
            catch (t: Throwable) { "FAILED: ${t.javaClass.simpleName}: ${t.message}" }
            runOnUiThread {
                if (!isFinishing) {
                    terminalEventLine = "COMMAND: $command\n$result"
                    refreshTerminalDashboard()
                }
            }
        }, "MainoTerminalCommand").start()
    }

    private fun executeWorkaroundInjection() {
        val service = privilegedService
        if (service == null) {
            terminalEventLine = "WORKAROUND SEQUENCE BLOCKED // Shizuku is not connected."
            refreshTerminalDashboard()
            bindPrivilegedService()
            return
        }
        terminalEventLine = "WORKAROUND SEQUENCE RUNNING // Wi-Fi may briefly disconnect."
        refreshTerminalDashboard()
        Thread({
            val result = try { service.injectWifiWorkarounds() }
            catch (t: Throwable) { "FAILED: ${t.javaClass.simpleName}: ${t.message}" }
            runOnUiThread {
                if (!isFinishing) {
                    terminalEventLine = "WORKAROUND INJECTION REPORT\n$result"
                    refreshTerminalDashboard()
                }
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
