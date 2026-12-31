package me.ghui.v2er.v4.core.network

import me.ghui.v2er.v4.core.forum.SiteId
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Singleton

/**
 * Single source of truth for the User-Agent used by OkHttp requests, image loading and the
 * WebView challenge/login bridge. Keeping one UA avoids Cloudflare treating the API client and
 * the WebView as different clients when sharing site cookies.
 */
@Singleton
class SiteUserAgentProvider {

    private val siteOverrides = ConcurrentHashMap<String, String>()

    @Volatile
    private var defaultUa: String = DEFAULT_MOBILE_CHROME_UA

    val defaultUserAgent: String
        get() = defaultUa

    fun userAgentFor(siteId: SiteId): String =
        siteOverrides[siteId.value] ?: defaultUa

    /**
     * Overrides the UA for a single site (e.g. after reading the actual WebView UA). Passing a
     * blank value removes the override and falls back to [defaultUserAgent].
     */
    fun setUserAgent(siteId: SiteId, userAgent: String) {
        val cleaned = sanitizeWebViewUserAgent(userAgent)
        if (cleaned.isEmpty()) {
            siteOverrides.remove(siteId.value)
        } else {
            siteOverrides[siteId.value] = cleaned
        }
    }

    fun setDefaultUserAgent(userAgent: String) {
        val cleaned = sanitizeWebViewUserAgent(userAgent)
        if (cleaned.isNotEmpty()) {
            defaultUa = cleaned
        }
    }

    companion object {
        /**
         * Standard mobile Chrome UA matching a modern Android WebView.
         */
        const val DEFAULT_MOBILE_CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val WV_TOKEN_REGEX = Regex(";\\s*wv(?=\\))", RegexOption.IGNORE_CASE)
        private val VERSION_TOKEN_REGEX = Regex("\\bVersion/\\d+(?:\\.\\d+)*\\s+", RegexOption.IGNORE_CASE)

        /**
         * Strips Android WebView markers (`; wv` and `Version/x.y`) while preserving the real
         * on-device Chrome version so Google OAuth / Cloudflare Turnstile do not reject the
         * browser with plugin or disallowed_useragent errors.
         */
        fun sanitizeWebViewUserAgent(rawUa: String): String {
            val trimmed = rawUa.trim()
            if (trimmed.isEmpty()) return ""
            return trimmed
                .replace(WV_TOKEN_REGEX, "")
                .replace(VERSION_TOKEN_REGEX, "")
                .replace(Regex("\\s{2,}"), " ")
                .trim()
        }
    }
}
