package za.co.wifipilot.ai

/**
 * Conservative connectivity policy. This class recommends the desired radio
 * priority; it does not claim authority to toggle mobile data or force Wi-Fi.
 */
internal object SmartConnectivityPolicy {
    enum class WifiState { DISCONNECTED, NO_INTERNET, CAPTIVE_PORTAL, INTERNET_OK }

    data class Decision(
        val state: WifiState,
        val mobileDataShouldBeEnabled: Boolean,
        val message: String
    )

    fun evaluate(state: WifiState): Decision = when (state) {
        WifiState.INTERNET_OK -> Decision(
            state = state,
            mobileDataShouldBeEnabled = false,
            message = "Wi-Fi internet verified • mobile data should be OFF"
        )
        WifiState.DISCONNECTED -> Decision(
            state = state,
            mobileDataShouldBeEnabled = true,
            message = "Wi-Fi disconnected • mobile data should be ON"
        )
        WifiState.NO_INTERNET -> Decision(
            state = state,
            mobileDataShouldBeEnabled = true,
            message = "Wi-Fi has no verified internet • mobile data should be ON"
        )
        WifiState.CAPTIVE_PORTAL -> Decision(
            state = state,
            mobileDataShouldBeEnabled = true,
            message = "Wi-Fi login required • mobile data should remain available"
        )
    }
}
