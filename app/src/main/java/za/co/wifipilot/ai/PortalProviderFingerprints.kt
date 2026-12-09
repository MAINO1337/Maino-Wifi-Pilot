package za.co.wifipilot.ai

import java.net.URI
import java.util.Locale

/**
 * Identifies common captive-portal platforms from URL and page fingerprints.
 *
 * This is a detection-only layer: a match does not imply that the app is
 * authorised or able to authenticate. It never submits forms, executes scripts,
 * handles credentials, or claims that internet access has been restored.
 */
internal data class PortalProviderMatch(
    val providerId: String,
    val displayName: String,
    val confidence: Int,
    val evidence: List<String>
)

internal object PortalProviderFingerprints {
    private data class PageIdentity(val host: String, val path: String, val query: String)

    fun identify(pageUrl: String, html: String = ""): PortalProviderMatch? {
        val identity = parse(pageUrl) ?: return null
        val body = html.lowercase(Locale.ROOT).take(MAX_HTML_CHARS)
        val candidates = listOfNotNull(
            unifi(identity, body),
            aruba(identity, body),
            cisco(identity, body),
            fortinet(identity, body),
            wifiDog(identity, body)
        )
        return candidates.maxByOrNull { it.confidence }
            ?.takeIf { it.confidence >= MIN_CONFIDENCE }
    }

    private fun unifi(page: PageIdentity, body: String): PortalProviderMatch? {
        val evidence = buildList {
            if (page.path.startsWith("/guest/")) add("guest-path")
            if (page.path.contains("/guest/s/")) add("guest-session-path")
            if (page.host.contains("unifi")) add("unifi-host")
            if (body.contains("unifi") || body.contains("ubiquiti")) add("vendor-marker")
            if (body.contains("hotspotconfig") || body.contains("authorized")) add("hotspot-api-marker")
        }
        val score = evidence.fold(0) { total, item -> total + if (item == "guest-session-path") 55 else if (item == "hotspot-api-marker") 30 else 20 }
        return match("unifi", "UniFi", score, evidence)
    }

    private fun aruba(page: PageIdentity, body: String): PortalProviderMatch? {
        val evidence = buildList {
            if (page.host.endsWith(".cloudguest.central.arubanetworks.com")) add("aruba-cloudguest-host")
            if (page.host.contains("arubanetworks.com")) add("aruba-domain")
            if (page.path.startsWith("/portal/") && page.path.endsWith("/login")) add("portal-login-path")
            if (page.query.contains("capture=")) add("capture-query")
            if (body.contains("portal_login_page_config")) add("aruba-page-config")
            if (body.contains("aruba")) add("vendor-marker")
        }
        val score = evidence.fold(0) { total, item -> total + when (item) {
            "aruba-cloudguest-host" -> 65
            "aruba-page-config" -> 45
            "portal-login-path" -> 20
            else -> 15
        } }
        return match("aruba", "Aruba", score, evidence)
    }

    private fun cisco(page: PageIdentity, body: String): PortalProviderMatch? {
        val evidence = buildList {
            if (page.host.contains("cisco")) add("cisco-host")
            if (page.path.contains("webauth") || page.path.contains("web_auth")) add("web-auth-path")
            if (body.contains("cisco") && (body.contains("webauth") || body.contains("web auth"))) add("cisco-web-auth-marker")
            if (body.contains("switch_url") && body.contains("magic")) add("network-auth-parameters")
        }
        val score = evidence.fold(0) { total, item -> total + if (item == "cisco-web-auth-marker") 55 else if (item == "web-auth-path") 50 else 25 }
        return match("cisco", "Cisco", score, evidence)
    }

    private fun fortinet(page: PageIdentity, body: String): PortalProviderMatch? {
        val evidence = buildList {
            if (page.host.contains("forti")) add("fortinet-host")
            if (page.path.contains("fgtauth")) add("fortigate-auth-path")
            if (body.contains("fortinet") || body.contains("fortigate")) add("vendor-marker")
            if (body.contains("magic") && body.contains("redir")) add("redirect-parameters")
        }
        val score = evidence.fold(0) { total, item -> total + if (item == "fortigate-auth-path") 55 else 25 }
        return match("fortinet", "Fortinet", score, evidence)
    }

    private fun wifiDog(page: PageIdentity, body: String): PortalProviderMatch? {
        val evidence = buildList {
            if (page.path.contains("wifidog")) add("wifidog-path")
            if (body.contains("wifidog")) add("wifidog-page-marker")
            if (body.contains("chilli_query") || body.contains("uamip")) add("chilli-auth-marker")
        }
        val score = evidence.fold(0) { total, item -> total + if (item == "wifidog-page-marker") 55 else 35 }
        return match("wifidog_or_chilli", "WiFiDog / CoovaChilli", score, evidence)
    }

    private fun match(
        id: String,
        name: String,
        score: Int,
        evidence: List<String>
    ): PortalProviderMatch? = if (evidence.isEmpty()) null else
        PortalProviderMatch(id, name, score.coerceAtMost(100), evidence)

    private fun parse(value: String): PageIdentity? = try {
        val uri = URI(value)
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.")
        if (scheme !in setOf("http", "https") || host.isNullOrBlank()) null
        else PageIdentity(host, uri.path.orEmpty().lowercase(Locale.ROOT), uri.rawQuery.orEmpty().lowercase(Locale.ROOT))
    } catch (_: Exception) {
        null
    }

    private const val MIN_CONFIDENCE = 45
    private const val MAX_HTML_CHARS = 500_000
}
