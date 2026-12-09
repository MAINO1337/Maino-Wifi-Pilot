package za.co.wifipilot.ai

import android.os.Process
import android.system.Os
import java.util.concurrent.TimeUnit

/**
 * Runs inside Shizuku's UserService process under the granted shell/root identity.
 * Commands are fixed allow-listed operations; no user-supplied shell text is accepted.
 */
class PrivilegedUserService : IUserService.Stub() {
    override fun getSystemStatus(): String {
        val uid = try { Os.getuid() } catch (_: Throwable) { -1 }
        val sdk = runCommand("/system/bin/getprop", "ro.build.version.sdk")
        val mobile = runCommand("/system/bin/settings", "get", "global", "mobile_data")
        val telephony = runCommand("/system/bin/dumpsys", "telephony.registry")
        val wifi = runCommand("/system/bin/cmd", "wifi", "status")
        val telephonyState = MobileDataCommandVerifier.telephonyReadback(telephony)
        return "uid=$uid; pid=${Process.myPid()}; sdk=$sdk; wifi_status=$wifi; mobile_data_setting=$mobile; telephony_readback=$telephonyState"
    }

    override fun getWifiSystemStatus(): String {
        val uid = try { Os.getuid() } catch (_: Throwable) { -1 }
        if (uid != 2000 && uid != 0) return "NOT_EXECUTED: unexpected privilege UID $uid"
        return runCommand("/system/bin/cmd", "wifi", "status")
    }

    /** Fixed, allow-listed shell operation with a verified final radio state. */
    override fun recoverWifiConnection(): String {
        val uid = try { Os.getuid() } catch (_: Throwable) { -1 }
        if (uid != 2000 && uid != 0) return "NOT_EXECUTED: unexpected privilege UID $uid"
        val before = runCommand("/system/bin/cmd", "wifi", "status")
        if (!before.contains("Wifi is enabled", ignoreCase = true)) {
            return "NOT_EXECUTED: Wi-Fi was not confirmed enabled; status=$before"
        }
        val disable = runCommand("/system/bin/cmd", "wifi", "set-wifi-enabled", "disabled")
        if (commandFailed(disable)) return "FAILED: disable rejected; output=$disable"
        val disabledStatus = waitForWifiState(false, 3_000L)
        // Always issue enable after a successful disable request, even if the
        // disabled-state readback times out.
        val enable = runCommand("/system/bin/cmd", "wifi", "set-wifi-enabled", "enabled")
        if (commandFailed(enable)) {
            return "FAILED: enable rejected; manual Wi-Fi recovery may be required; output=$enable"
        }
        val finalStatus = waitForWifiState(true, 7_000L)
        val verified = WifiRadioCommandVerifier.isCycleVerified(
            disable, disabledStatus, enable, finalStatus
        )
        return buildString {
            append("uid=").append(uid)
            append("; wifi_radio_cycle=").append(if (verified) "VERIFIED" else "NOT_CONFIRMED")
            append("; disabled_readback=").append(disabledStatus.take(500))
            append("; disable_output=").append(disable.ifBlank { "(no output)" }.take(250))
            append("; enable_output=").append(enable.ifBlank { "(no output)" }.take(250))
            append("; final_status=").append(finalStatus.take(700))
        }
    }

    private fun waitForWifiState(expectedEnabled: Boolean, timeoutMs: Long): String {
        val expected = if (expectedEnabled) "Wifi is enabled" else "Wifi is disabled"
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        var last = ""
        while (System.nanoTime() < deadline) {
            last = runCommand("/system/bin/cmd", "wifi", "status")
            if (last.contains(expected, ignoreCase = true)) return last
            try { Thread.sleep(250L) } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return "INTERRUPTED; last_status=$last"
            }
        }
        return "TIMEOUT; expected=$expected; last_status=$last"
    }

    private fun commandFailed(output: String): Boolean =
        !WifiRadioCommandVerifier.commandAccepted(output)

    override fun runTerminalCommand(command: String): String {
        val action = SafeTerminalCommand.parse(command)
            ?: return "REJECTED: unsupported command. Type help for allowed commands."
        val uid = try { Os.getuid() } catch (_: Throwable) { -1 }
        if (uid != 2000 && uid != 0) return "NOT_EXECUTED: unexpected privilege UID $uid"
        return when (action) {
            SafeTerminalCommand.Action.HELP -> SafeTerminalCommand.helpText
            SafeTerminalCommand.Action.WIFI_STATUS -> runCommand("/system/bin/cmd", "wifi", "status")
            SafeTerminalCommand.Action.WIFI_DIAGNOSTICS -> buildString {
                appendLine("=== WIFI STATUS ===")
                appendLine(runCommand("/system/bin/cmd", "wifi", "status"))
                appendLine("=== WIFI SERVICE ===")
                append(runCommand("/system/bin/dumpsys", "wifi").take(5_000))
            }
            SafeTerminalCommand.Action.NETWORK_STATUS -> runCommand("/system/bin/dumpsys", "connectivity").take(8_000)
            SafeTerminalCommand.Action.SYSTEM_STATUS -> getSystemStatus()
            SafeTerminalCommand.Action.WIFI_RECOVER -> recoverWifiConnection()
            SafeTerminalCommand.Action.WIFI_SCAN -> {
                val start = runCommand("/system/bin/cmd", "wifi", "start-scan")
                val results = runCommand("/system/bin/cmd", "wifi", "list-scan-results")
                "SCAN_REQUEST=$start\nSCAN_RESULTS\n$results"
            }
        }
    }

    override fun injectWifiWorkarounds(): String {
        val uid = try { Os.getuid() } catch (_: Throwable) { -1 }
        if (uid != 2000 && uid != 0) return "NOT_EXECUTED: unexpected privilege UID $uid"
        val before = runCommand("/system/bin/cmd", "wifi", "status")
        if (!before.contains("Wifi is enabled", ignoreCase = true)) {
            return "PREFLIGHT=NOT_CONFIRMED\nWi-Fi status: $before\nNo radio changes were made."
        }
        val radio = recoverWifiConnection()
        val finalWifi = runCommand("/system/bin/cmd", "wifi", "status")
        if (!WifiRadioCommandVerifier.shouldRequestPostRecoveryScan(radio, finalWifi)) {
            return buildString {
                appendLine("1. PRIVILEGE UID: $uid")
                appendLine("2. INITIAL WIFI STATE: $before")
                appendLine("3. RADIO RECOVERY: $radio")
                appendLine("4. FINAL WIFI READ-BACK: $finalWifi")
                append("5. FOLLOW-UP SCAN: SKIPPED — radio recovery was not verified.")
            }
        }
        val scanStart = runCommand("/system/bin/cmd", "wifi", "start-scan")
        val scanAccepted = WifiRadioCommandVerifier.commandAccepted(scanStart)
        val serviceState = runCommand("/system/bin/dumpsys", "wifi").take(3_000)
        return buildString {
            appendLine("1. PRIVILEGE UID: $uid")
            appendLine("2. INITIAL WIFI STATE: $before")
            appendLine("3. RADIO RECOVERY: $radio")
            appendLine("4. SCAN REQUEST: " + if (scanAccepted) "ACCEPTED" else "NOT_CONFIRMED")
            appendLine("   $scanStart")
            appendLine("5. FINAL WIFI READ-BACK: $finalWifi")
            appendLine("6. WIFI SERVICE EVIDENCE:")
            append(serviceState)
            appendLine()
            append("REASSOCIATION: NOT CLAIMED VERIFIED — confirm INTERNET_OK in Maino's live network monitor.")
        }
    }

    override fun applyMobileDataPolicy(wifiInternetValidated: Boolean): String =
        setMobileDataEnabled(!wifiInternetValidated)

    override fun setMobileDataEnabled(enabled: Boolean): String {
        val uid = try { Os.getuid() } catch (_: Throwable) { -1 }
        if (uid != 2000 && uid != 0) return "NOT_EXECUTED: unexpected privilege UID $uid (expected ADB shell 2000 or root 0)"
        val shouldEnable = enabled
        val action = if (shouldEnable) "enable" else "disable"
        val expected = if (shouldEnable) "1" else "0"
        // svc is the actual telephony control path. The global setting is retained
        // as a compatibility fallback, but is not trusted when dumpsys exposes a
        // contradictory per-subscription user-data state.
        val command = runCommand("/system/bin/svc", "data", action)
        val settingWrite = runCommand("/system/bin/settings", "put", "global", "mobile_data", expected)
        val setting = runCommand("/system/bin/settings", "get", "global", "mobile_data")
        val telephony = runCommand("/system/bin/dumpsys", "telephony.registry")
        val telephonyState = MobileDataCommandVerifier.telephonyReadback(telephony)
        val verified = MobileDataCommandVerifier.isConfirmed(expected, settingWrite, command, setting, telephony)
        return buildString {
            append("uid=").append(uid)
            append("; requested_mobile_data=").append(if (shouldEnable) "ON" else "OFF")
            append("; settings_write=").append(settingWrite.ifBlank { "(no output)" })
            append("; svc_data_output=").append(command.ifBlank { "(no output)" })
            append("; mobile_data_setting=").append(setting.ifBlank { "(empty)" })
            append("; telephony_readback=").append(telephonyState)
            append("; setting_readback=").append(if (verified) "MATCH" else "NOT_CONFIRMED")
            if (!verified) append("; device may use per-subscription state or deny the operation")
        }
    }

    private fun runCommand(vararg args: String): String {
        return try {
            val process = ProcessBuilder(*args).redirectErrorStream(true).start()
            val output = StringBuilder()
            // Drain stdout while the process runs. Waiting before reading can
            // deadlock if a command fills the OS pipe buffer.
            val reader = Thread({
                try {
                    process.inputStream.bufferedReader().use { stream ->
                        val chunk = CharArray(256)
                        while (true) {
                            val count = stream.read(chunk)
                            if (count < 0) break
                            synchronized(output) {
                                val remaining = MAX_COMMAND_OUTPUT_CHARS - output.length
                                if (remaining > 0) output.append(chunk, 0, minOf(count, remaining))
                            }
                        }
                    }
                } catch (_: Throwable) {
                    // The process may be terminated after timeout.
                }
            }, "MainoCommandOutput").apply { isDaemon = true }
            reader.start()

            val finished = process.waitFor(COMMAND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (!finished) {
                process.destroy()
                if (!process.waitFor(250, TimeUnit.MILLISECONDS)) process.destroyForcibly()
                reader.join(250)
                "ERROR:TimeoutException:command exceeded ${COMMAND_TIMEOUT_MS}ms"
            } else {
                reader.join(250)
                val captured = synchronized(output) { output.toString().trim() }
                val exit = process.exitValue()
                if (exit == 0) captured else "exit=$exit $captured"
            }
        } catch (t: Throwable) {
            "ERROR:${t.javaClass.simpleName}:${t.message ?: "command failed"}"
        }
    }

    companion object {
        private const val COMMAND_TIMEOUT_MS = 5_000L
        private const val MAX_COMMAND_OUTPUT_CHARS = 16_000
    }

    override fun destroy() { System.exit(0) }
}
