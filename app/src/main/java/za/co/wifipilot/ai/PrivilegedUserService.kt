package za.co.wifipilot.ai

import android.os.Process
import android.system.Os
import java.io.File

/**
 * Runs inside Shizuku's UserService process under the granted shell/root identity.
 * Commands are fixed allow-listed operations; no user-supplied shell text is accepted.
 */
class PrivilegedUserService : IUserService.Stub() {
    override fun getSystemStatus(): String {
        val uid = try { Os.getuid() } catch (_: Throwable) { -1 }
        val sdk = runCommand("/system/bin/getprop", "ro.build.version.sdk")
        val mobile = runCommand("/system/bin/settings", "get", "global", "mobile_data")
        return "uid=$uid; pid=${'${'}Process.myPid()}; sdk=$sdk; mobile_data_setting=$mobile"
    }

    override fun applyMobileDataPolicy(wifiInternetValidated: Boolean): String {
        val uid = try { Os.getuid() } catch (_: Throwable) { -1 }
        if (uid != 2000 && uid != 0) return "NOT_EXECUTED: unexpected privilege UID $uid (expected ADB shell 2000 or root 0)"
        val shouldEnable = !wifiInternetValidated
        val action = if (shouldEnable) "enable" else "disable"
        val command = runCommand("/system/bin/svc", "data", action)
        val setting = runCommand("/system/bin/settings", "get", "global", "mobile_data")
        val expected = if (shouldEnable) "1" else "0"
        val verified = setting.trim() == expected
        return buildString {
            append("uid=").append(uid)
            append("; requested_mobile_data=").append(if (shouldEnable) "ON" else "OFF")
            append("; svc_data_output=").append(command.ifBlank { "(no output)" })
            append("; mobile_data_setting=").append(setting.ifBlank { "(empty)" })
            append("; setting_readback=").append(if (verified) "MATCH" else "NOT_CONFIRMED")
            if (!verified) append("; device may use per-subscription state or deny the operation")
        }
    }

    private fun runCommand(vararg args: String): String = try {
        val process = ProcessBuilder(*args).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().use { it.readText().trim() }
        val exit = process.waitFor()
        if (exit == 0) output else "exit=$exit $output"
    } catch (t: Throwable) {
        "ERROR:${'${'}t.javaClass.simpleName}:${'${'}t.message ?: "command failed"}"
    }

    override fun destroy() { System.exit(0) }
}
