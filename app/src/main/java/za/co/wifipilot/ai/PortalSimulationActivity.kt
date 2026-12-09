package za.co.wifipilot.ai

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Credential-free local portal test using real native accessibility controls. */
class PortalSimulationActivity : Activity() {
    private lateinit var stage: FrameLayout
    private lateinit var page: LinearLayout
    private lateinit var status: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var countdown = 5
    private var completed = 0
    private val lime = Color.rgb(190, 235, 45)
    private val dark = Color.rgb(16, 19, 18)
    private val white = Color.WHITE
    private val timer = object : Runnable {
        override fun run() {
            if (countdown > 1) {
                countdown--
                status.text = "Redirecting you in $countdown..."
                handler.postDelayed(this, 1_000L)
            } else {
                status.text = "Redirecting you in 0..."
                showSuccessCard()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Captive Portal Simulation"
        stage = FrameLayout(this).apply { setBackgroundColor(dark) }
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(28), dp(24), dp(24))
        }
        stage.addView(page, FrameLayout.LayoutParams(-1, -1))
        setContentView(stage)
        showVisitorPage()
        showSessionEndedCard()
    }

    private fun showBase(titleText: String, subtitle: String) {
        handler.removeCallbacks(timer)
        while (stage.childCount > 1) stage.removeViewAt(stage.childCount - 1)
        page.removeAllViews()
        page.addView(text("MAINOWIFI PORTAL SIMULATOR • TEST ONLY", 12f, lime))
        page.addView(text(titleText, 25f, white).apply { setPadding(0, dp(26), 0, dp(10)) })
        page.addView(text(subtitle, 15f, white))
        page.addView(text("Guest Wi-Fi access • Terms and Conditions • Privacy Policy", 12f, Color.LTGRAY).apply { setPadding(0, dp(22), 0, 0) })
    }

    private fun showSessionEndedCard() {
        showCard("Session Ended", "Your previous Wi-Fi session has ended.", "CONTINUE") {
            completed++
            showVisitorPage()
        }
    }

    private fun showVisitorPage() {
        showBase("Welcome", "Please select the option that best describes your visit.")
        addMainButton("I have a Reservation") { showTermsPage() }
        addMainButton("I'm attending an Event") { showTermsPage() }
        addMainButton("I'm just visiting") { showTermsPage() }
    }

    private fun showTermsPage() {
        showBase("Visitor Access", "As a visitor, public Wi-Fi access is limited to a 2-hour session.")
        page.addView(text("Review the visitor conditions below.", 13f, Color.LTGRAY).apply {
            setPadding(0, dp(12), 0, dp(8))
        })
        val terms = ScrollView(this).apply {
            id = R.id.portal_terms_scroll
            isFillViewport = false
            setBackgroundColor(Color.rgb(25, 30, 28))
        }
        val termsContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        repeat(9) { index ->
            termsContent.addView(text(
                "${index + 1}. Visitor Wi-Fi is provided for temporary access. Please use the connection lawfully, protect other guests' privacy, and disconnect when your visit ends.",
                13f, white
            ).apply { gravity = Gravity.START; setPadding(0, 0, 0, dp(18)) })
        }
        terms.addView(termsContent, FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        page.addView(terms, LinearLayout.LayoutParams(-1, dp(210)).apply { topMargin = dp(6) })
        page.addView(CheckBox(this).apply {
            id = R.id.portal_remember_device
            text = "Remember this device"
            contentDescription = "Remember this device"
            setTextColor(white)
            buttonTintList = android.content.res.ColorStateList.valueOf(lime)
            setPadding(dp(4), dp(6), 0, dp(6))
        }, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        addMainButton("BACK") { showVisitorPage() }
        addMainButton("CONTINUE") { showConnectionPage() }
    }

    private fun showConnectionPage() {
        showBase("Connecting", "Your guest connection is being prepared.")
        page.addView(text("Download: 5 Mbps     Upload: 5 Mbps\nSession duration: 2 hours", 15f, white).apply { setPadding(0, dp(26), 0, dp(16)) })
        status = text("Redirecting you in 5...", 16f, lime)
        page.addView(status)
        countdown = 5
        handler.postDelayed(timer, 1_000L)
    }

    private fun showSuccessCard() {
        showCard("Connected Successfully", "Happy browsing!", "CONTINUE") {
            completed++
            showBase("Simulation Complete", "The five-stage portal sequence has finished.")
            page.addView(text("Accessibility events were generated by real native controls.", 15f, white).apply { setPadding(0, dp(24), 0, dp(24)) })
            page.addView(text("Steps advanced: $completed", 13f, lime))
            addMainButton("RUN AGAIN") { completed = 0; showVisitorPage(); showSessionEndedCard() }
            addMainButton("CLOSE TEST") { finish() }
        }
    }

    private fun showCard(heading: String, message: String, action: String, onAction: () -> Unit) {
        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
            setBackgroundColor(Color.rgb(31, 35, 33))
            elevation = dp(12).toFloat()
        }
        overlay.addView(text(heading, 22f, white))
        overlay.addView(text(message, 14f, white).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, dp(18)) })
        overlay.addView(button(action, onAction))
        val params = FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply { setMargins(dp(24), 0, dp(24), 0) }
        stage.addView(overlay, params)
    }

    private fun addMainButton(label: String, action: () -> Unit) {
        page.addView(button(label, action), LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(12) })
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = true
        setTextColor(dark)
        setBackgroundColor(lime)
        contentDescription = label
        setOnClickListener { action() }
    }

    private fun text(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}