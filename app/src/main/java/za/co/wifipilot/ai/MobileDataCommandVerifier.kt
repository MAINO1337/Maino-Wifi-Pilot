package za.co.wifipilot.ai

/**
 * Verifies the actual telephony user-data state when Android exposes it in
 * dumpsys. Older/OEM builds that omit these fields fall back to the global
 * compatibility setting, but a contradictory or mixed telephony dump fails
 * closed instead of reporting a false success.
 */
internal object MobileDataCommandVerifier {
    fun telephonyReadback(dumpsys: String): String {
        val states = Regex(
            """(?:mUserDataEnabled|mDataEnabled)\\s*[=:]\\s*(true|false)""",
            RegexOption.IGNORE_CASE
        ).findAll(dumpsys).map { it.groupValues[1].equals("true", ignoreCase = true) }
            .toSet()
        return when {
            states.isEmpty() -> "UNAVAILABLE"
            states.size > 1 -> "CONFLICTING"
            states.single() -> "ON"
            else -> "OFF"
        }
    }

    fun isConfirmed(
        expectedSetting: String,
        settingsWriteOutput: String,
        serviceCommandOutput: String,
        settingReadback: String,
        telephonyDumpsys: String = ""
    ): Boolean {
        fun commandSucceeded(output: String): Boolean =
            !output.trimStart().startsWith("exit=") &&
                !output.trimStart().startsWith("ERROR:") &&
                !output.trimStart().startsWith("NOT_EXECUTED:")

        if (!commandSucceeded(serviceCommandOutput)) return false

        return when (telephonyReadback(telephonyDumpsys)) {
            "ON" -> expectedSetting == "1"
            "OFF" -> expectedSetting == "0"
            "CONFLICTING" -> false
            else -> settingReadback.trim() == expectedSetting &&
                commandSucceeded(settingsWriteOutput)
        }
    }
}
