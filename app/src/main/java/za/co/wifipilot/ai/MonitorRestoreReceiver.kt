package za.co.wifipilot.ai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log

/**
 * Restores monitoring only when the user previously enabled Smart Stay Alive.
 * Android may still block a background foreground-service start; failures are
 * recorded and the user can relaunch Maino from its launcher.
 */
class MonitorRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != Intent.ACTION_USER_UNLOCKED) return

        val prefs = context.getSharedPreferences(NetworkWatchService.RUNTIME_PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("monitor_enabled", false)) return

        try {
            val serviceIntent = Intent(context, NetworkWatchService::class.java)
                .setAction(NetworkWatchService.ACTION_RESTORE_MONITOR)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(serviceIntent)
            } else {
                context.startService(serviceIntent)
            }
        } catch (t: Throwable) {
            Log.w("MainoWiFiPilot", "Monitor restore blocked for $action", t)
            prefs.edit()
                .putBoolean("monitor_restore_pending", true)
                .putString("monitor_restore_error", t.javaClass.simpleName)
                .apply()
        }
    }
}
