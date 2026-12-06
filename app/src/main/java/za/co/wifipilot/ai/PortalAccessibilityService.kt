package za.co.wifipilot.ai

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Detection-only service. It never clicks or submits forms.
 * Automated replay will require a user-approved domain profile and encrypted secrets.
 */
class PortalAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val root = rootInActiveWindow ?: return
        try {
            val pageText = collectText(root).lowercase()
            val likelyPortal = PORTAL_MARKERS.any(pageText::contains)
            if (likelyPortal) {
                // Reserved for a future approved-profile matching workflow.
            }
        } finally {
            root.recycle()
        }
    }

    private fun collectText(node: AccessibilityNodeInfo): String {
        val output = StringBuilder()
        node.text?.let { output.append(it).append(' ') }
        node.contentDescription?.let { output.append(it).append(' ') }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            try { output.append(collectText(child)) } finally { child.recycle() }
        }
        return output.toString()
    }

    override fun onInterrupt() = Unit

    companion object {
        private val PORTAL_MARKERS = listOf(
            "sign in to network", "captive portal", "log in to",
            "terms and conditions", "connect to wi-fi"
        )
    }
}
