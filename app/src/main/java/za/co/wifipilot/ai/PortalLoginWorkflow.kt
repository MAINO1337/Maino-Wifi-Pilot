package za.co.wifipilot.ai

import android.content.Context
import android.net.wifi.WifiManager
import java.util.Base64

internal data class PortalClickStep(
    val delayMs: Long,
    val viewId: String,
    val text: String,
    val className: String,
    val xNorm: Float = -1f,
    val yNorm: Float = -1f,
    val xPx: Int = -1,
    val yPx: Int = -1,
    val screenWidthPx: Int = -1,
    val screenHeightPx: Int = -1,
    val displayRotation: Int = -1,
    val coordinateSource: String = "bounds",
    val actionType: String = "CLICK",
    val durationMs: Long = 0L,
    val path: List<PortalGesturePoint> = emptyList(),
    val isChecked: Boolean? = null
)

internal data class PortalGesturePoint(
    val xNorm: Float,
    val yNorm: Float,
    val timeMs: Long,
    val pointerId: Int = 0
)

internal object PortalWorkflowCodec {
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    fun encode(steps: List<PortalClickStep>): String = steps.joinToString("\n") { step ->
        listOf(
            step.delayMs.coerceIn(0L, 30_000L).toString(),
            encodeField(step.viewId),
            encodeField(step.text),
            encodeField(step.className),
            step.xNorm.toString(),
            step.yNorm.toString(),
            step.xPx.toString(),
            step.yPx.toString(),
            step.screenWidthPx.toString(),
            step.screenHeightPx.toString(),
            step.displayRotation.toString(),
            step.coordinateSource,
            step.actionType,
            step.durationMs.toString(),
            encodeField(step.path.joinToString(";") { "${it.xNorm},${it.yNorm},${it.timeMs},${it.pointerId}" }),
            when (step.isChecked) { true -> "1"; false -> "0"; null -> "" }
        ).joinToString("|")
    }

    fun decode(value: String): List<PortalClickStep> = value.lineSequence()
        .filter { it.isNotBlank() }
        .take(MAX_STEPS)
        .mapNotNull { line ->
            // A positive limit preserves trailing empty selector fields in legacy rows
            // such as "0|||" and in newly encoded rows with empty metadata.
            val fields = line.split("|", ignoreCase = false, limit = 16)
            if (fields.size !in setOf(4, 5, 6, 12, 16)) return@mapNotNull null
            val delay = fields[0].toLongOrNull() ?: return@mapNotNull null
            if (delay < 0L) return@mapNotNull null
            try {
                PortalClickStep(
                    delayMs = delay.coerceAtMost(30_000L),
                    viewId = decodeField(fields[1]),
                    text = decodeField(fields[2]),
                    className = decodeField(fields[3]),
                    xNorm = fields.getOrNull(4)?.toFloatOrNull() ?: -1f,
                    yNorm = fields.getOrNull(5)?.toFloatOrNull() ?: -1f,
                    xPx = fields.getOrNull(6)?.toIntOrNull() ?: -1,
                    yPx = fields.getOrNull(7)?.toIntOrNull() ?: -1,
                    screenWidthPx = fields.getOrNull(8)?.toIntOrNull() ?: -1,
                    screenHeightPx = fields.getOrNull(9)?.toIntOrNull() ?: -1,
                    displayRotation = fields.getOrNull(10)?.toIntOrNull() ?: -1,
                    coordinateSource = fields.getOrNull(11) ?: "bounds",
                    actionType = fields.getOrNull(12) ?: "CLICK",
                    durationMs = fields.getOrNull(13)?.toLongOrNull()?.coerceIn(0L, 60_000L) ?: 0L,
                    path = decodePath(fields.getOrNull(14).orEmpty()),
                    isChecked = when (fields.getOrNull(15)) { "1" -> true; "0" -> false; else -> null }
                )
            } catch (_: IllegalArgumentException) {
                null
            }
        }.toList()

    private fun decodePath(value: String): List<PortalGesturePoint> {
        if (value.isBlank()) return emptyList()
        return try {
            decodeField(value).split(";").take(250).mapNotNull { token ->
                val parts = token.split(",")
                if (parts.size !in 3..4) return@mapNotNull null
                val x = parts[0].toFloatOrNull() ?: return@mapNotNull null
                val y = parts[1].toFloatOrNull() ?: return@mapNotNull null
                val t = parts[2].toLongOrNull() ?: return@mapNotNull null
                val pointerId = parts.getOrNull(3)?.toIntOrNull() ?: 0
                if (x !in 0f..1f || y !in 0f..1f || t < 0L || pointerId !in 0..31) null
                else PortalGesturePoint(x, y, t.coerceAtMost(60_000L), pointerId)
            }
        } catch (_: IllegalArgumentException) { emptyList() }
    }

    private fun encodeField(value: String): String =
        encoder.encodeToString(value.toByteArray(Charsets.UTF_8))

    private fun decodeField(value: String): String =
        String(decoder.decode(value), Charsets.UTF_8)

    const val MAX_STEPS = 60
}

/**
 * Stores interaction selectors, timing and gesture paths. It deliberately does not record
 * typed text, passwords, cookies, page contents, or form values.
 */
internal class PortalWorkflowStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var recordingArmed: Boolean
        get() = prefs.getBoolean(KEY_RECORDING, false)
        set(value) { prefs.edit().putBoolean(KEY_RECORDING, value).apply() }

    /** Armed means the floating panel is ready; active means the user tapped Start Recording. */
    var recordingActive: Boolean
        get() = prefs.getBoolean(KEY_RECORDING_ACTIVE, false)
        set(value) { prefs.edit().putBoolean(KEY_RECORDING_ACTIVE, value).apply() }

    var autoReplayEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_REPLAY, false)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_REPLAY, value).apply() }

    var recordingPaused: Boolean
        get() = prefs.getBoolean(KEY_RECORDING_PAUSED, false)
        set(value) { prefs.edit().putBoolean(KEY_RECORDING_PAUSED, value).apply() }

    var profileSsid: String?
        get() = prefs.getString(KEY_SSID, null)
        private set(value) { prefs.edit().putString(KEY_SSID, value).apply() }

    fun bindProfileToCurrentWifi(context: Context): Boolean {
        val ssid = currentSsid(context) ?: return false
        profileSsid = ssid
        prefs.edit().putString(KEY_STEPS, "").putBoolean(KEY_RECORDING, false).putBoolean(KEY_RECORDING_ACTIVE, false).putBoolean(KEY_RECORDING_PAUSED, false).putBoolean(KEY_AUTO_REPLAY, false).apply()
        return true
    }

    fun isCurrentWifiProfile(context: Context): Boolean {
        val expected = profileSsid ?: return false
        return currentSsid(context) == expected
    }

    fun saveDraftSteps(steps: List<PortalClickStep>) {
        prefs.edit()
            .putString(KEY_STEPS, PortalWorkflowCodec.encode(steps.take(PortalWorkflowCodec.MAX_STEPS)))
            .apply()
    }

    fun saveSteps(steps: List<PortalClickStep>) {
        prefs.edit()
            .putString(KEY_STEPS, PortalWorkflowCodec.encode(steps.take(PortalWorkflowCodec.MAX_STEPS)))
            .putBoolean(KEY_RECORDING, false)
            .putBoolean(KEY_RECORDING_ACTIVE, false)
            .putBoolean(KEY_RECORDING_PAUSED, false)
            .apply()
    }

    fun loadSteps(): List<PortalClickStep> =
        PortalWorkflowCodec.decode(prefs.getString(KEY_STEPS, "") ?: "")

    fun clearProfile() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREFS = "portal_login_workflow"
        private const val KEY_RECORDING = "recording_armed"
        private const val KEY_RECORDING_ACTIVE = "recording_active"
        private const val KEY_RECORDING_PAUSED = "recording_paused"
        private const val KEY_AUTO_REPLAY = "auto_replay"
        private const val KEY_SSID = "profile_ssid"
        private const val KEY_STEPS = "click_steps"

        @Suppress("DEPRECATION")
        fun currentSsid(context: Context): String? {
            val manager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return null
            val raw = try { manager.connectionInfo?.ssid } catch (_: SecurityException) { null }
                ?: return null
            val value = raw.removeSurrounding("\"").trim()
            return value.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
        }
    }
}
