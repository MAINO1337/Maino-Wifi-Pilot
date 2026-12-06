package za.co.wifipilot.ai

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var status: TextView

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
            setPadding(0, 20, 0, 24)
        }
        val start = Button(this).apply {
            text = "Start monitoring"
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
            }
        }
        val portal = Button(this).apply {
            text = "Configure portal detection"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val wifi = Button(this).apply {
            text = "Open Android Wi-Fi settings"
            setOnClickListener { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
        }
        val limitations = TextView(this).apply {
            text = "CURRENT BUILD: Network monitoring and portal detection only. Android controls saved-network reconnection. Portal clicks and credential submission are not enabled."
            textSize = 12f
            setTextColor(0xFF526777.toInt())
            setPadding(0, 24, 0, 0)
        }
        root.addView(heading)
        root.addView(subtitle)
        root.addView(status)
        root.addView(start)
        root.addView(stop)
        root.addView(portal)
        root.addView(wifi)
        root.addView(limitations)
        setContentView(root)
    }

    private fun startMonitor() {
        val intent = Intent(this, NetworkWatchService::class.java)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        status.text = "● Monitoring active\nAndroid network events are being observed."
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
