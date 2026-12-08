internal object MobileDataCommandVerifier {
    /**
     * Android 14+ exposes per-phone user-data state as mIsDataEnabled=[...].
     * Select the entry for TelephonyRegistry's default phone instead of
     * treating two SIMs with different settings as an ambiguous global state.
     */
    private fun defaultPhoneDataState(dumpsys: String): String? {
        val arrays = Regex(
            """mIsDataEnabled\s*=\s*\[([^\]]*)\]""",
            RegexOption.IGNORE_CASE
        ).findAll(dumpsys).toList()
        if (arrays.isEmpty()) return null
        if (arrays.size != 1) return "CONFLICTING"

        val defaultPhoneId = Regex(
            """mDefaultPhoneId\s*=\s*(-?\d+)""",
            RegexOption.IGNORE_CASE
        ).find(dumpsys)?.groupValues?.get(1)?.toIntOrNull()
            ?: return "CONFLICTING"
        val values = arrays.single().groupValues[1]
            .split(',')
            .map { it.trim().lowercase() }
        if (values.isEmpty() || values.any { it != "true" && it != "false" }) {
            return "CONFLICTING"
        }
        if (defaultPhoneId !in values.indices) return "CONFLICTING"
        return if (values[defaultPhoneId] == "true") "ON" else "OFF"
    }

    fun telephonyReadback(dumpsys: String): String {
        defaultPhoneDataState(dumpsys)?.let { return it }
        val states = Regex(
            """(?:mUserDataEnabled|mDataEnabled)\s*[=:]\s*(true|false)""",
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
