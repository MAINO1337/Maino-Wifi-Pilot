package za.co.wifipilot.ai

/**
 * Prevents delayed Shizuku commands from applying a policy that no longer
 * matches the current network state.
 */
internal object MobileDataPolicyGate {
    fun shouldExecute(
        requestedWifiValidated: Boolean,
        currentWifiState: SmartConnectivityPolicy.WifiState,
        fallbackDue: Boolean
    ): Boolean = if (requestedWifiValidated) {
        currentWifiState == SmartConnectivityPolicy.WifiState.INTERNET_OK
    } else {
        fallbackDue && currentWifiState != SmartConnectivityPolicy.WifiState.INTERNET_OK
    }
}
