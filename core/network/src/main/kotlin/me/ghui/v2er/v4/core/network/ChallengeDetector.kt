package me.ghui.v2er.v4.core.network

import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Detects Cloudflare challenge/interstitial responses from HTTP status, headers and body so the
 * networking layer can surface [me.ghui.v2er.v4.core.forum.ForumError.ChallengeRequired] and let
 * the WebView bridge solve the challenge.
 */
@Singleton
class ChallengeDetector @Inject constructor() {

    fun isCloudflareChallenge(
        statusCode: Int,
        headers: Map<String, String>,
        body: String,
    ): Boolean {
        val mitigated = headerValue(headers, HEADER_CF_MITIGATED)
        if (mitigated != null && mitigated.contains("challenge", ignoreCase = true)) {
            return true
        }

        if (statusCode != 403 && statusCode != 503 && statusCode != 429) return false

        val contentType = headerValue(headers, HEADER_CONTENT_TYPE)
            ?.trim()
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        if (contentType.contains(CONTENT_TYPE_JSON)) return false

        val allowsBodyMarkers = contentType.isEmpty() ||
            contentType.contains(CONTENT_TYPE_HTML) ||
            headerValue(headers, HEADER_CF_RAY)?.isNotBlank() == true ||
            headerValue(headers, HEADER_SERVER)?.contains(CLOUDFLARE_SERVER, ignoreCase = true) == true
        if (!allowsBodyMarkers) return false

        return CHALLENGE_BODY_MARKERS.any { marker ->
            body.contains(marker, ignoreCase = true)
        }
    }

    private fun headerValue(headers: Map<String, String>, name: String): String? =
        headers.entries
            .firstOrNull { it.key.equals(name, ignoreCase = true) }
            ?.value

    companion object {
        private const val HEADER_CF_MITIGATED = "cf-mitigated"
        private const val HEADER_CONTENT_TYPE = "content-type"
        private const val HEADER_CF_RAY = "cf-ray"
        private const val HEADER_SERVER = "server"
        private const val CONTENT_TYPE_JSON = "application/json"
        private const val CONTENT_TYPE_HTML = "text/html"
        private const val CLOUDFLARE_SERVER = "cloudflare"

        private val CHALLENGE_BODY_MARKERS = listOf(
            "cf-challenge",
            "Just a moment",
            "_cf_chl_opt",
            "challenge-platform",
            "Enable JavaScript and cookies to continue",
        )
    }
}
