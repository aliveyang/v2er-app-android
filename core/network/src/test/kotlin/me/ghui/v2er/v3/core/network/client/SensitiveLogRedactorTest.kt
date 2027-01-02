package me.ghui.v2er.v3.core.network.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveLogRedactorTest {

    @Test
    fun redactsDiscourseAndV2exCookieKeysInQueryAndJson() {
        val query = SensitiveLogRedactor.redact(
            "GET /session?cookie=abc&_t=tok123&_forum_session=sess456&A2=v2val&cf_clearance=cf789",
        )
        assertTrue(query.contains("cookie=<REDACTED>"))
        assertTrue(query.contains("_t=<REDACTED>"))
        assertTrue(query.contains("_forum_session=<REDACTED>"))
        assertTrue(query.contains("A2=<REDACTED>"))
        assertTrue(query.contains("cf_clearance=<REDACTED>"))
        assertFalse(query.contains("tok123"))
        assertFalse(query.contains("sess456"))
        assertFalse(query.contains("v2val"))
        assertFalse(query.contains("cf789"))

        val json = SensitiveLogRedactor.redact(
            """{"_t":"secret_t","_forum_session":"secret_fs","A2":"secret_a2","cf_clearance":"secret_cf","cookie":"raw_cookie"}""",
        )
        assertFalse(json.contains("secret_t"))
        assertFalse(json.contains("secret_fs"))
        assertFalse(json.contains("secret_a2"))
        assertFalse(json.contains("secret_cf"))
        assertFalse(json.contains("raw_cookie"))
        assertTrue(json.contains("\"_t\":<REDACTED>"))
        assertTrue(json.contains("\"cf_clearance\":<REDACTED>"))
    }

    @Test
    fun redactsSingleLineAndInlineHeaders() {
        val inlineAuth = SensitiveLogRedactor.redact("request failed Authorization: Bearer inline_secret_123")
        assertTrue(inlineAuth.contains("Authorization: Bearer <REDACTED>"))
        assertFalse(inlineAuth.contains("inline_secret_123"))

        val inlineCsrf = SensitiveLogRedactor.redact("headers X-CSRF-Token: csrf_inline_999")
        assertTrue(inlineCsrf.contains("X-CSRF-Token: <REDACTED>"))
        assertFalse(inlineCsrf.contains("csrf_inline_999"))

        val inlineApiKey = SensitiveLogRedactor.redact("headers User-Api-Key: uak_secret_456")
        assertTrue(inlineApiKey.contains("User-Api-Key: <REDACTED>"))
        assertFalse(inlineApiKey.contains("uak_secret_456"))

        val inlineCookie = SensitiveLogRedactor.redact("log Cookie: _t=abc; _forum_session=def")
        assertTrue(inlineCookie.contains("Cookie: <REDACTED>"))
        assertFalse(inlineCookie.contains("abc"))
        assertFalse(inlineCookie.contains("def"))
    }

    @Test
    fun preservesNormalLogMessagesAndLineStartHeaders() {
        val benign = "GET https://linux.do/latest.json -> 200 OK (120ms)"
        assertEquals(benign, SensitiveLogRedactor.redact(benign))

        val multiline = "GET /latest.json\nX-CSRF-Token: secret_csrf\nSet-Cookie: _t=secret_t; HttpOnly"
        val redacted = SensitiveLogRedactor.redact(multiline)
        assertTrue(redacted.contains("GET /latest.json"))
        assertTrue(redacted.contains("X-CSRF-Token: <REDACTED>"))
        assertTrue(redacted.contains("Set-Cookie: <REDACTED>"))
        assertFalse(redacted.contains("secret_csrf"))
        assertFalse(redacted.contains("secret_t"))
    }
}
