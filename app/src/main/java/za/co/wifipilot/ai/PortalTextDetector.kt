package za.co.wifipilot.ai

/** Text heuristic for common captive-portal and guest-access pages. */
internal object PortalTextDetector {
    private val markers = listOf(
        "sign in to network",
        "captive portal",
        "log in to",
        "terms and conditions",
        "connect to wi-fi",
        "i'm just visiting",
        "i am just visiting",
        "visitor access",
        "guest access",
        "accept and connect",
        "sign in required",
        "you must sign in",
        "connect to the internet",
        "internet access is restricted",
        "mainowifi portal simulator"
    )

    fun isLikelyPortal(visibleText: String): Boolean {
        val normalized = visibleText.lowercase().replace(Regex("\\s+"), " ")
        return markers.any(normalized::contains)
    }
}
