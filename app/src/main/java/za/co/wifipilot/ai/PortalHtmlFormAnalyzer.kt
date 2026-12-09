package za.co.wifipilot.ai

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI

/**
 * Generic captive-portal form inspection.
 *
 * The provider-adapter and HTML form-analysis approach is informed by the Apache-2.0
 * WiFiAfterConnect project (Sasha Vasko, 2013). This implementation is Kotlin-native
 * and intentionally does not read input values, submit forms or store credentials.
 */
internal enum class PortalFormKind { LOGIN, TERMS, GENERIC }

internal data class PortalFormField(
    val name: String,
    val type: String,
    val label: String,
    val required: Boolean,
    val hidden: Boolean,
    val autocomplete: String
)

internal data class PortalFormCandidate(
    val actionUrl: String,
    val method: String,
    val kind: PortalFormKind,
    val fields: List<PortalFormField>,
    val usernameField: String?,
    val passwordField: String?,
    val submitLabel: String,
    val confidence: Int
)

internal data class PortalHtmlAnalysis(
    val pageTitle: String,
    val visibleText: String,
    val forms: List<PortalFormCandidate>
) {
    val preferredForm: PortalFormCandidate?
        get() = forms.maxByOrNull { it.confidence }
}

internal object PortalHtmlFormAnalyzer {
    private val usernameHints = listOf("user", "email", "login", "account", "identity", "member")
    private val termsHints = listOf("terms", "conditions", "privacy", "accept", "agree", "consent")

    fun analyze(html: String, pageUrl: String): PortalHtmlAnalysis {
        if (html.isBlank() || html.length > MAX_HTML_CHARS) {
            return PortalHtmlAnalysis("", "", emptyList())
        }
        val document = try { Jsoup.parse(html, pageUrl) } catch (_: Throwable) {
            return PortalHtmlAnalysis("", "", emptyList())
        }
        val forms = document.select("form").mapNotNull { form ->
            analyzeForm(form, pageUrl)
        }
        return PortalHtmlAnalysis(
            pageTitle = document.title().trim(),
            visibleText = document.text().take(MAX_VISIBLE_TEXT_CHARS),
            forms = forms
        )
    }

    private fun analyzeForm(form: Element, pageUrl: String): PortalFormCandidate? {
        val fields = form.select("input[name], select[name], textarea[name], button[name]")
            .mapNotNull { element ->
                val name = element.attr("name").trim()
                if (name.isBlank()) return@mapNotNull null
                val type = when (element.tagName().lowercase()) {
                    "select" -> "select"
                    "textarea" -> "textarea"
                    "button" -> element.attr("type").ifBlank { "submit" }.lowercase()
                    else -> element.attr("type").ifBlank { "text" }.lowercase()
                }
                val id = element.attr("id")
                val explicitLabel = if (id.isBlank()) null else
                    element.ownerDocument()?.select("label")?.firstOrNull { it.attr("for") == id }?.text()
                val wrappingLabel = element.parents().firstOrNull { it.tagName() == "label" }?.text()
                val label = sequenceOf(
                    explicitLabel,
                    wrappingLabel,
                    element.attr("aria-label"),
                    element.attr("placeholder"),
                    element.attr("title"),
                    name
                ).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty()
                val hidden = type == "hidden" || element.hasAttr("hidden") ||
                    element.attr("style").contains("display:none", ignoreCase = true)
                PortalFormField(
                    name = name,
                    type = type,
                    label = label,
                    required = element.hasAttr("required"),
                    hidden = hidden,
                    autocomplete = element.attr("autocomplete").lowercase()
                )
            }
        if (fields.isEmpty()) return null

        val formText = form.text().lowercase()
        val username = fields.firstOrNull { field ->
            !field.hidden && field.type != "password" &&
                (field.autocomplete == "username" ||
                    field.type == "email" ||
                    usernameHints.any { hint -> field.name.lowercase().contains(hint) || field.label.lowercase().contains(hint) })
        }?.name
        val password = fields.firstOrNull { !it.hidden && it.type == "password" }?.name
        val termsCheckbox = fields.any { !it.hidden && it.type == "checkbox" }
        val termsContext = termsHints.any(formText::contains)
        val submit = fields.firstOrNull { it.type == "submit" || it.type == "image" }?.label
            ?: form.select("button:not([type=button])").firstOrNull()?.text()?.trim().orEmpty()
        val kind = when {
            password != null -> PortalFormKind.LOGIN
            termsCheckbox && termsContext -> PortalFormKind.TERMS
            else -> PortalFormKind.GENERIC
        }
        val action = resolveAction(pageUrl, form.attr("action")) ?: pageUrl
        val method = form.attr("method").uppercase().takeIf { it in setOf("GET", "POST") } ?: "GET"
        val confidence = (if (password != null) 100 else 0) +
            (if (username != null) 25 else 0) +
            (if (submit.isNotBlank()) 10 else 0) +
            (if (termsCheckbox && termsContext) 15 else 0) +
            fields.count { it.hidden }.coerceAtMost(5)
        return PortalFormCandidate(action, method, kind, fields, username, password, submit, confidence)
    }

    private fun resolveAction(pageUrl: String, action: String): String? = try {
        val resolved = URI(pageUrl).resolve(action.ifBlank { pageUrl }).normalize()
        resolved.takeIf { it.scheme.equals("http", true) || it.scheme.equals("https", true) }?.toString()
    } catch (_: Throwable) { null }

    private const val MAX_HTML_CHARS = 1_000_000
    private const val MAX_VISIBLE_TEXT_CHARS = 20_000
}
