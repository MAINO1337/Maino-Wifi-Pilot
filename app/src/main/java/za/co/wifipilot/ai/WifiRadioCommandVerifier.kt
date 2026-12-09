package za.co.wifipilot.ai

/** Strict readback verification for allow-listed Android Wi-Fi shell commands. */
internal object WifiRadioCommandVerifier {
    enum class RadioState { ENABLED, DISABLED, UNKNOWN }

    fun parseState(output: String): RadioState = when {
        output.contains("Wifi is enabled", ignoreCase = true) -> RadioState.ENABLED
        output.contains("Wifi is disabled", ignoreCase = true) -> RadioState.DISABLED
        else -> RadioState.UNKNOWN
    }

    fun commandAccepted(output: String): Boolean =
        !output.startsWith("ERROR:", ignoreCase = true) &&
            !output.startsWith("exit=", ignoreCase = true) &&
            !output.contains("Permission Denial", ignoreCase = true) &&
            !output.contains("not allowed", ignoreCase = true)

    /** Do not start the follow-up scan unless the radio cycle and enabled readback both pass. */
    fun shouldRequestPostRecoveryScan(radioRecovery: String, wifiStatus: String): Boolean =
        radioRecovery.contains("wifi_radio_cycle=VERIFIED", ignoreCase = true) &&
            parseState(wifiStatus) == RadioState.ENABLED

    fun isCycleVerified(
        disableCommand: String,
        disabledReadback: String,
        enableCommand: String,
        enabledReadback: String
    ): Boolean =
        commandAccepted(disableCommand) &&
            parseState(disabledReadback) == RadioState.DISABLED &&
            commandAccepted(enableCommand) &&
            parseState(enabledReadback) == RadioState.ENABLED
}
