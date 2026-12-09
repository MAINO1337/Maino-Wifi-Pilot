package za.co.wifipilot.ai

import android.net.Network
import java.net.HttpURLConnection
import java.net.URL

/**
 * A conservative, network-bound captive portal probe.
 *
 * A 204 response is a clean probe. Redirects and intercepted non-204 responses
 * indicate a likely portal. Transport failures are inconclusive, never "portal".
 */
internal object CaptivePortalProbe {
    enum class Result { INTERNET_PROBE_OK, CAPTIVE_PORTAL, INDETERMINATE }

    fun classifyResponse(statusCode: Int, location: String?): Result = when {
        statusCode == HttpURLConnection.HTTP_NO_CONTENT -> Result.INTERNET_PROBE_OK
        statusCode in 300..399 || !location.isNullOrBlank() -> Result.CAPTIVE_PORTAL
        statusCode in 200..299 -> Result.CAPTIVE_PORTAL
        else -> Result.INDETERMINATE
    }

    fun probe(network: Network): Result {
        val connection = network.openConnection(
            URL("https://connectivitycheck.gstatic.com/generate_204")
        ) as HttpURLConnection
        return try {
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Cache-Control", "no-cache")
            connection.setRequestProperty("Connection", "close")
            val code = connection.responseCode
            classifyResponse(code, connection.getHeaderField("Location"))
        } finally {
            connection.disconnect()
        }
    }

    private const val CONNECT_TIMEOUT_MS = 3_500
    private const val READ_TIMEOUT_MS = 3_500
}
