package za.co.wifipilot.ai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * Manual captive-portal intervention UI. The process is temporarily bound to
 * the affected Wi-Fi Network so WebView does not silently use cellular fallback.
 * No JavaScript bridge, credential capture, form inspection or auto-submit is used.
 */
class PortalInterventionActivity : Activity() {
    private lateinit var connectivity: ConnectivityManager
    private lateinit var portalWebView: WebView
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private lateinit var network: Network
    private var previousBoundNetwork: Network? = null
    private var networkCallbackRegistered = false
    private var portalPageFinished = false
    private var portalCapabilitySeen = false
    private var portalUiSignalled = false
    private val probeExecutor = Executors.newSingleThreadExecutor()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(changed: Network, caps: NetworkCapabilities) {
            if (changed != network) return
            runOnUiThread {
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                    status.text = "INTERNET RESTORED • Wi-Fi is validated. You can close this screen."
                    status.setTextColor(0xFF16834A.toInt())
                }
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) {
                    portalCapabilitySeen = true
                    if (portalPageFinished) signalPortalUiReady()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        network = readNetworkExtra() ?: findCaptiveWifiNetwork() ?: run {
            finishWithMessage("The affected Wi-Fi network is no longer available.")
            return
        }

        previousBoundNetwork = readPreviousBoundNetwork(savedInstanceState)
            ?: if (savedInstanceState == null) connectivity.boundNetworkForProcess else null

        val bound = try { connectivity.bindProcessToNetwork(network) } catch (_: SecurityException) { false }
        buildInterface()
        status.text = if (bound) {
            "CONNECTED TO THE AFFECTED WI-FI • Complete the sign-in page below."
        } else {
            "Could not bind this screen to the affected Wi-Fi. Check Wi-Fi settings and try again."
        }
        if (bound) portalWebView.loadUrl(PORTAL_TRIGGER_URL)
        registerNetworkCallback()
    }

    @Suppress("DEPRECATION")
    private fun readPreviousBoundNetwork(state: Bundle?): Network? {
        if (state == null) return null
        return if (Build.VERSION.SDK_INT >= 33) state.getParcelable(STATE_PREVIOUS_NETWORK, Network::class.java)
        else state.getParcelable(STATE_PREVIOUS_NETWORK)
    }

    @Suppress("DEPRECATION")
    private fun readNetworkExtra(): Network? = try {
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_WIFI_NETWORK, Network::class.java)
        else intent.getParcelableExtra(EXTRA_WIFI_NETWORK)
    } catch (_: Exception) { null }

    private fun findCaptiveWifiNetwork(): Network? {
        val wifiNetworks = connectivity.allNetworks.filter { candidate ->
            connectivity.getNetworkCapabilities(candidate)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        return wifiNetworks.firstOrNull { candidate ->
            connectivity.getNetworkCapabilities(candidate)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true
        } ?: wifiNetworks.firstOrNull { candidate ->
            connectivity.getNetworkCapabilities(candidate)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true
        }
    }

    private fun buildInterface() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(10))
            setBackgroundColor(0xFF080E18.toInt())
        }
        val heading = TextView(this).apply {
            text = "WI-FI SIGN-IN REQUIRED"
            textSize = 18f
            setTextColor(0xFF5DE1F2.toInt())
            setPadding(0, dp(4), 0, dp(8))
        }
        status = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFFF0C477.toInt())
            setPadding(0, 0, 0, dp(8))
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
        }
        portalWebView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            if (Build.VERSION.SDK_INT >= 26) settings.safeBrowsingEnabled = true
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: android.webkit.WebResourceRequest?
                ): Boolean {
                    val scheme = request?.url?.scheme?.lowercase()
                    return scheme != "http" && scheme != "https"
                }
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    portalPageFinished = false
                    this@PortalInterventionActivity.progress.visibility = android.view.View.VISIBLE
                    status.text = "Loading the Wi-Fi sign-in page…"
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    portalPageFinished = true
                    this@PortalInterventionActivity.progress.visibility = android.view.View.GONE
                    val caps = connectivity.getNetworkCapabilities(network)
                    if (caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) {
                        status.text = "INTERNET RESTORED • Wi-Fi is validated. You can close this screen."
                        status.setTextColor(0xFF16834A.toInt())
                        return
                    }
                    val redirectedToPortal = isPortalRedirect(url)
                    portalCapabilitySeen = portalCapabilitySeen ||
                        caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true
                    status.text = when {
                        url?.startsWith("https://", ignoreCase = true) == true ->
                            "Complete the network's sign-in or visitor acceptance steps. Maino does not enter credentials or submit forms for you."
                        redirectedToPortal || portalCapabilitySeen ->
                            "CAPTIVE PORTAL DETECTED • Saved, user-approved actions can now be replayed."
                        else ->
                            "No portal redirect confirmed yet. Use RELOAD SIGN-IN or CHECK INTERNET if this network remains offline."
                    }
                    status.setTextColor(0xFFF0C477.toInt())
                    if (redirectedToPortal || portalCapabilitySeen) signalPortalUiReady()
                }
            }
        }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val retry = Button(this).apply {
            text = "RELOAD SIGN-IN"
            setOnClickListener { portalWebView.reload() }
        }
        val check = Button(this).apply {
            text = "CHECK INTERNET"
            setOnClickListener { recheckNetwork() }
        }
        val close = Button(this).apply {
            text = "CLOSE"
            setOnClickListener { finish() }
        }
        controls.addView(retry, LinearLayout.LayoutParams(0, dp(46), 1f))
        controls.addView(check, LinearLayout.LayoutParams(0, dp(46), 1f))
        controls.addView(close, LinearLayout.LayoutParams(0, dp(46), 1f))
        root.addView(heading)
        root.addView(status)
        root.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)))
        root.addView(portalWebView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(controls)
        setContentView(root)
    }

    private fun isPortalRedirect(url: String?): Boolean {
        val host = try { android.net.Uri.parse(url).host?.lowercase() } catch (_: Throwable) { null }
        return !host.isNullOrBlank() && host != "neverssl.com" && !host.endsWith(".neverssl.com")
    }

    private fun signalPortalUiReady() {
        if (portalUiSignalled) return
        portalUiSignalled = true
        sendBroadcast(Intent(PortalAccessibilityService.ACTION_PORTAL_UI_READY).setPackage(packageName))
    }

    private fun recheckNetwork() {
        status.text = "Checking internet access over the affected Wi-Fi…"
        probeExecutor.execute {
            val result = try { CaptivePortalProbe.probe(network) } catch (_: Throwable) {
                CaptivePortalProbe.Result.INDETERMINATE
            }
            runOnUiThread {
                status.text = when (result) {
                    CaptivePortalProbe.Result.INTERNET_PROBE_OK ->
                        "INTERNET RESTORED • Wi-Fi reachability check passed."
                    CaptivePortalProbe.Result.CAPTIVE_PORTAL ->
                        "PORTAL STILL ACTIVE • Complete the sign-in page above."
                    CaptivePortalProbe.Result.INDETERMINATE ->
                        "CHECK INCONCLUSIVE • Reload the sign-in page or check Wi-Fi settings."
                }
            }
        }
    }

    private fun registerNetworkCallback() {
        try {
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            connectivity.registerNetworkCallback(request, networkCallback)
            networkCallbackRegistered = true
        } catch (_: Exception) { }
    }

    private fun finishWithMessage(message: String) {
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putParcelable(STATE_PREVIOUS_NETWORK, previousBoundNetwork)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        sendBroadcast(Intent(PortalAccessibilityService.ACTION_PORTAL_UI_CLOSED).setPackage(packageName))
        if (networkCallbackRegistered) {
            try { connectivity.unregisterNetworkCallback(networkCallback) } catch (_: Exception) { }
        }
        // Avoid reverting the process route during a configuration recreation.
        if (!isChangingConfigurations) {
            try { connectivity.bindProcessToNetwork(previousBoundNetwork) } catch (_: Exception) { }
        }
        if (::portalWebView.isInitialized) {
            try { portalWebView.stopLoading() } catch (_: Exception) { }
            try { portalWebView.clearHistory(); portalWebView.clearCache(true) } catch (_: Exception) { }
            if (!isChangingConfigurations) {
                try { CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush() } catch (_: Exception) { }
            }
            try { portalWebView.destroy() } catch (_: Exception) { }
        }
        probeExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun Boolean?.orFalse(): Boolean = this ?: false

    companion object {
        const val EXTRA_WIFI_NETWORK = "za.co.wifipilot.ai.extra.PORTAL_WIFI_NETWORK"
        private const val PORTAL_TRIGGER_URL = "http://neverssl.com/"
        private const val STATE_PREVIOUS_NETWORK = "previous_bound_network"
    }
}
