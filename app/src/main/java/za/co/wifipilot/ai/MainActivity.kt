package za.co.wifipilot.ai

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var compatibility: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 48, 40, 32)
            gravity = Gravity.TOP
        }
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
        compatibility = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF526777.toInt())
            setPadding(0, 4, 0, 16)
        }
        val start = Button(this).apply {
            text = "Start Smart Stay Alive"
            setOnClickListener {
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
                } else startMonitor()
            }
        }
        val stop = Button(this).apply {
            text = "Emergency stop"
            setOnClickListener {
                stopService(Intent(this@MainActivity, NetworkWatchService::class.java))
                status.text = "● Monitoring stopped\nThe background observer has been stopped."
                refreshCompatibility()
            }
        }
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
        val background = Button(this).apply {
            text = "HONOR / Android background settings"
            setOnClickListener { Android14Workarounds.openAppDetails(this@MainActivity) }
        }
        val internet = Button(this).apply {
            text = "Open Android Internet controls"
            setOnClickListener { Android14Workarounds.openInternetPanel(this@MainActivity) }
        }
        val portal = Button(this).apply {
            text = "Configure portal detection"
            setOnClickListener { startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        root.addView(heading)
        root.addView(subtitle)
        root.addView(status)
        root.addView(compatibility)
        root.addView(start)
        root.addView(stop)
        root.addView(battery)
        root.addView(background)
        root.addView(internet)
        root.addView(portal)
        setContentView(root)
        refreshCompatibility()
    }

    override fun onResume() {
        super.onResume()
        if (::compatibility.isInitialized) refreshCompatibility()
    }

    private fun refreshCompatibility() {
        val exempt = Android14Workarounds.batteryOptimizationIgnored(this)
        compatibility.text = if (exempt) {
            "ANDROID COMPATIBILITY\n✓ Battery optimisation exemption active\nBackground execution can still be limited by HONOR system management."
        } else {
            "ANDROID COMPATIBILITY\n! Battery optimisation is active\nEnable background survival for more reliable monitoring."
        }
    }

    private fun startMonitor() {
        val intent = Intent(this, NetworkWatchService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        status.text = "● Smart Stay Alive active\nMonitoring Wi-Fi and validated internet separately."
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == REQUEST_NOTIFICATIONS && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startMonitor()
        } else if (requestCode == REQUEST_NOTIFICATIONS) {
            Toast.makeText(this, "Allow notifications to see persistent monitoring status.", Toast.LENGTH_LONG).show()
        }
    }

    companion object { private const val REQUEST_NOTIFICATIONS = 10 }
}
