package za.co.wifipilot.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalHtmlFormAnalyzerTest {
    @Test fun detectsGenericUsernamePasswordFormAndRelativeAction() {
        val html = """
            <html><head><title>Guest Wi-Fi</title></head><body>
            <form method="post" action="/session/login">
              <label for="guest">Email</label>
              <input id="guest" name="guest_email" type="email" autocomplete="username" required>
              <input name="passcode" type="password" autocomplete="current-password">
              <input type="hidden" name="csrf_token" value="must-not-be-copied">
              <button type="submit">Connect</button>
            </form></body></html>
        """.trimIndent()
        val analysis = PortalHtmlFormAnalyzer.analyze(html, "http://portal.local/welcome")
        val form = analysis.preferredForm
        assertNotNull(form)
        assertEquals(PortalFormKind.LOGIN, form!!.kind)
        assertEquals("guest_email", form.usernameField)
        assertEquals("passcode", form.passwordField)
        assertEquals("http://portal.local/session/login", form.actionUrl)
        assertTrue(form.fields.any { it.name == "csrf_token" && it.hidden })
        assertFalse(form.fields.any { it.label.contains("must-not-be-copied") })
        assertEquals(PortalPageState.LOGIN_REQUIRED, PortalTextDetector.classifyHtml(html, "http://portal.local/welcome"))
    }

    @Test fun detectsTermsCheckboxWithoutCapturingItsValue() {
        val html = """
            <form action="/accept">
              <p>Terms and conditions. Please agree to continue.</p>
              <label><input name="accept_terms" type="checkbox"> I agree</label>
              <button type="submit">Continue</button>
            </form>
        """.trimIndent()
        val form = PortalHtmlFormAnalyzer.analyze(html, "https://guest.example/").preferredForm
        assertNotNull(form)
        assertEquals(PortalFormKind.TERMS, form!!.kind)
        assertEquals(PortalPageState.TERMS_ACCEPTANCE,
            PortalTextDetector.classifyHtml(html, "https://guest.example/"))
    }

    @Test fun rejectsJavascriptAndUnsupportedActionSchemes() {
        val html = """<form action="javascript:alert(1)"><input name="x"></form>"""
        val form = PortalHtmlFormAnalyzer.analyze(html, "https://guest.example/").preferredForm
        assertNotNull(form)
        assertEquals("https://guest.example/", form!!.actionUrl)
    }

    @Test fun ignoresOversizedOrEmptyMarkup() {
        assertTrue(PortalHtmlFormAnalyzer.analyze("", "https://guest.example").forms.isEmpty())
        assertTrue(PortalHtmlFormAnalyzer.analyze("x".repeat(1_000_001), "https://guest.example").forms.isEmpty())
    }
}
