package me.ghui.v2er.v3.core.ui.html

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlSanitizerTest {

    @Test
    fun stripsScriptsAndDisallowedIframesWhileKeepingAllowlistedMedia() {
        val raw = """
            <p onclick="alert(1)">Hello</p>
            <script>alert('xss')</script>
            <iframe src="https://www.youtube.com/embed/dQw4w9WgXcQ"></iframe>
            <iframe src="//player.bilibili.com/player.html?bvid=BV1xx411c7mD"></iframe>
            <iframe src="https://evil.example.com/embed"></iframe>
            <img src="//i.imgur.com/1.png" />
            <img src="/static/img/logo.png" />
        """.trimIndent()

        val result = HtmlSanitizer.sanitizeTopicHtml(raw)
        assertFalse(result.bodyHtml.contains("<script"))
        assertFalse(result.bodyHtml.contains("onclick"))
        assertFalse(result.bodyHtml.contains("evil.example.com"))
        assertTrue(result.bodyHtml.contains("https://www.youtube.com/embed/dQw4w9WgXcQ"))
        assertTrue(result.bodyHtml.contains("https://player.bilibili.com/player.html?bvid=BV1xx411c7mD"))
        assertTrue(result.bodyHtml.contains("data-v2er-img-index=\"0\""))
        assertTrue(result.bodyHtml.contains("data-v2er-img-index=\"1\""))
        assertEquals(
            listOf("https://i.imgur.com/1.png", "https://www.v2ex.com/static/img/logo.png"),
            result.imageUrls,
        )
    }

    @Test
    fun iframeAllowlistMatchesExpectedHosts() {
        assertTrue(HtmlSanitizer.isAllowedIframeUrl("https://www.youtube.com/embed/abc"))
        assertTrue(HtmlSanitizer.isAllowedIframeUrl("https://player.vimeo.com/video/123"))
        assertTrue(HtmlSanitizer.isAllowedIframeUrl("https://open.spotify.com/embed/track/123"))
        assertTrue(HtmlSanitizer.isAllowedIframeUrl("//player.bilibili.com/player.html?aid=1"))
        assertFalse(HtmlSanitizer.isAllowedIframeUrl("javascript:alert(1)"))
        assertFalse(HtmlSanitizer.isAllowedIframeUrl("https://notyoutube.com/embed/abc"))
    }
}
