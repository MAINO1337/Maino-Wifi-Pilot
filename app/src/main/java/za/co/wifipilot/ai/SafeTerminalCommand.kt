package za.co.wifipilot.ai

/** Exact command allowlist for the integrated Shizuku console. */
internal object SafeTerminalCommand {
    enum class Action { HELP, WIFI_STATUS, WIFI_DIAGNOSTICS, NETWORK_STATUS, SYSTEM_STATUS, WIFI_RECOVER, WIFI_SCAN }

    fun parse(raw: String): Action? = when (raw.trim().lowercase()) {
        "help" -> Action.HELP
        "wifi status" -> Action.WIFI_STATUS
        "wifi diagnostics" -> Action.WIFI_DIAGNOSTICS
        "network status" -> Action.NETWORK_STATUS
        "system status" -> Action.SYSTEM_STATUS
        "wifi recover" -> Action.WIFI_RECOVER
        "wifi scan" -> Action.WIFI_SCAN
        else -> null
    }

    const val helpText = "Allowed commands:\nhelp\nwifi status\nwifi diagnostics\nwifi recover\nwifi scan\nnetwork status\nsystem status\n\nArbitrary shell commands and command chaining are disabled."
}
