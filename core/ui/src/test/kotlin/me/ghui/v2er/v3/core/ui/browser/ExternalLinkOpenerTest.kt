package me.ghui.v2er.v3.core.ui.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalLinkOpenerTest {

    @Test
    fun allowsHttpHttpsAndMailtoSchemes() {
        assertTrue(ExternalLinkOpener.isAllowedUrl("http://example.com"))
        assertTrue(ExternalLinkOpener.isAllowedUrl("https://example.com/path?q=1"))
        assertTrue(ExternalLinkOpener.isAllowedUrl("mailto:user@example.com"))
        assertTrue(ExternalLinkOpener.isAllowedUrl("HTTPS://EXAMPLE.COM"))
    }

    @Test
    fun rejectsDangerousAndInternalSchemes() {
        assertFalse(ExternalLinkOpener.isAllowedUrl("v2er://topic/1"))
        assertFalse(ExternalLinkOpener.isAllowedUrl("v2er://me.ghui.v2er.v4/auth/discourse?payload=abc"))
        assertFalse(ExternalLinkOpener.isAllowedUrl("javascript:alert(1)"))
        assertFalse(ExternalLinkOpener.isAllowedUrl("JavaScript:alert(1)"))
        assertFalse(ExternalLinkOpener.isAllowedUrl("file:///etc/passwd"))
        assertFalse(ExternalLinkOpener.isAllowedUrl("content://com.example/secret"))
        assertFalse(ExternalLinkOpener.isAllowedUrl("intent:#Intent;end"))
        assertFalse(ExternalLinkOpener.isAllowedUrl("data:text/html,hello"))
        assertFalse(ExternalLinkOpener.isAllowedUrl("  javascript:alert(1)  "))
        assertFalse(ExternalLinkOpener.isAllowedUrl("java\nscript:alert(1)"))
    }

    @Test
    fun rejectsBlankInput() {
        assertFalse(ExternalLinkOpener.isAllowedUrl(""))
        assertFalse(ExternalLinkOpener.isAllowedUrl("   "))
        assertNull(ExternalLinkOpener.normalizeUrl(""))
    }

    @Test
    fun normalizesSchemelessAndProtocolRelativeUrls() {
        assertEquals("https://example.com/a", ExternalLinkOpener.normalizeUrl("example.com/a"))
        assertEquals("https://cdn.example.com/a.png", ExternalLinkOpener.normalizeUrl("//cdn.example.com/a.png"))
        assertTrue(ExternalLinkOpener.isAllowedUrl("example.com/a"))
        assertTrue(ExternalLinkOpener.isAllowedUrl("//cdn.example.com/a.png"))
        assertNull(ExternalLinkOpener.normalizeUrl("javascript:alert(1)"))
    }
}
