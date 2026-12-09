package za.co.wifipilot.ai

/**
 * Normalised state of a captive-portal page. These states describe visible UI,
 * not proof that authentication succeeded; Android's VALIDATED capability remains
 * the authority for internet availability.
 */
internal enum class PortalPageState {
    NOT_PORTAL,
    SESSION_EXPIRED,
    VISITOR_SELECTION,
    TERMS_ACCEPTANCE,
    COUNTDOWN_OR_CONNECTING,
    LOGIN_REQUIRED,
    PORTAL_COMPLETE
}

internal data class PortalHandlerMatch(
    val handlerId: String,
    val state: PortalPageState
)

/**
 * Small handler registry inspired by provider-adapter architectures used by
 * open-source captive-portal clients. Handlers are deliberately text-only:
 * they never submit credentials, execute page scripts, or bypass portal security.
 */
internal interface PortalPageHandler {
    val id: String
    fun match(normalizedText: String): PortalPageState?
}

internal object PortalTextDetector {
    private fun containsAny(text: String, vararg markers: String): Boolean =
        markers.any(text::contains)

    private val handlers: List<PortalPageHandler> = listOf(
        object : PortalPageHandler {
            override val id = "capital_guest_flow"
            override fun match(normalizedText: String): PortalPageState? = when {
                containsAny(normalizedText, "connected successfully", "you are now connected") ->
                    PortalPageState.PORTAL_COMPLETE
                containsAny(normalizedText, "session ended", "session has expired", "session expired") &&
                    containsAny(normalizedText, "continue", "start again", "reconnect") ->
                    PortalPageState.SESSION_EXPIRED
                containsAny(normalizedText, "i'm just visiting", "i am just visiting", "just visiting", "visitor access") ->
                    PortalPageState.VISITOR_SELECTION
                containsAny(normalizedText, "terms and conditions", "terms of service", "privacy policy") &&
                    containsAny(normalizedText, "continue", "accept", "agree") ->
                    PortalPageState.TERMS_ACCEPTANCE
                containsAny(normalizedText, "please wait", "connecting", "connection in", "seconds remaining") &&
                    containsAny(normalizedText, "continue", "connect", "internet") ->
                    PortalPageState.COUNTDOWN_OR_CONNECTING
                else -> null
            }
        },
        object : PortalPageHandler {
            override val id = "generic_captive_portal"
            private val markers = listOf(
                "sign in to network",
                "captive portal",
                "log in to",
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

            override fun match(normalizedText: String): PortalPageState? {
                // Generic pages often contain legal terms without being a portal.
                // Require an actionable acceptance/connect phrase before classifying
                // a terms-only page as a captive portal.
                val actionableTerms = containsAny(
                    normalizedText,
                    "terms and conditions",
                    "terms of service",
                    "privacy policy"
                ) && containsAny(normalizedText, "continue", "accept", "agree", "connect")
                return if (actionableTerms || markers.any(normalizedText::contains)) {
                    PortalPageState.LOGIN_REQUIRED
                } else null
            }
        }
    )

    /** Returns the first provider-specific or generic handler that recognises the page. */
    fun findHandler(visibleText: String): PortalHandlerMatch? {
        val normalized = normalize(visibleText)
        if (normalized.isBlank()) return null
        for (handler in handlers) {
            val state = handler.match(normalized) ?: continue
            return PortalHandlerMatch(handler.id, state)
        }
        return null
    }

    fun classify(visibleText: String): PortalPageState =
        findHandler(visibleText)?.state ?: PortalPageState.NOT_PORTAL

    /** Detects a known portal platform from its URL and optional HTML fingerprint. */
    fun identifyProvider(pageUrl: String, html: String = ""): PortalProviderMatch? =
        PortalProviderFingerprints.identify(pageUrl, html)

    /**
     * HTML-aware fallback for a controlled portal WebView.
     * Provider fingerprints improve recognition, but never imply authentication.
     * No form values are read or submitted.
     */
    fun classifyHtml(html: String, pageUrl: String): PortalPageState {
        val provider = identifyProvider(pageUrl, html)
        if (provider != null) return PortalPageState.LOGIN_REQUIRED
        val analysis = PortalHtmlFormAnalyzer.analyze(html, pageUrl)
        return when (analysis.preferredForm?.kind) {
            PortalFormKind.LOGIN -> PortalPageState.LOGIN_REQUIRED
            PortalFormKind.TERMS -> PortalPageState.TERMS_ACCEPTANCE
            else -> classify(analysis.visibleText)
        }
    }

    /**
     * Completion screens are recognised for diagnostics but must not trigger
     * another replay while Android is finishing internet validation.
     */
    fun isLikelyPortal(visibleText: String): Boolean = when (classify(visibleText)) {
        PortalPageState.NOT_PORTAL, PortalPageState.PORTAL_COMPLETE -> false
        else -> true
    }

    private fun normalize(value: String): String =
        value.lowercase().replace(Regex("\\s+"), " ").trim()
}
