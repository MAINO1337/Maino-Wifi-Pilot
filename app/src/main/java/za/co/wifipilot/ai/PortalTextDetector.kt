package za.co.wifipilot.ai

/** Conservative text-only heuristic; it does not interact with page controls. */
internal object PortalTextDetector {
    private val markers = listOf(
        "sign in to network",
        "captive portal",
        "log in to",
        "terms and conditions",
        "connect to wi-fi"
    )

    fun isLikelyPortal(visibleText: String): Boolean {
        val normalized = visibleText.lowercase()
        return markers.any(normalized::contains)
    }
}
