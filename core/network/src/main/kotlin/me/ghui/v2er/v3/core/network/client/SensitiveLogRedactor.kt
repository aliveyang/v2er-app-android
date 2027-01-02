package me.ghui.v2er.v3.core.network.client

import java.util.Locale

/**
 * Redacts credentials, tokens, `once` CSRF tokens, `/signin` form bodies,
 * `Authorization` headers, and `Cookie`/`Set-Cookie` headers from network logs.
 */
object SensitiveLogRedactor {

    private const val SENSITIVE_KEYS =
        "password|passwd|pwd|pass|code|once|token|access_token|refresh_token|" +
            "auth|authorization|csrf|csrf_token|nonce|secret|session|api_key|apikey|" +
            "user_api_key|api_username|cookie|_t|_forum_session|A2|PB3_SESSION|cf_clearance"

    private val queryOrFormRegex = Regex(
        pattern = "(?i)\\b($SENSITIVE_KEYS)=([^&\\s]+)",
    )

    private val jsonFieldRegex = Regex(
        pattern = "(?i)(\"(?:$SENSITIVE_KEYS)\"\\s*:\\s*)(\"(?:\\\\.|[^\"\\\\])*\"|[^,}\\s]+)",
    )

    private val inputNameFirstRegex = Regex(
        pattern = "(?i)(<input\\b[^>]*name\\s*=\\s*[\"'](?:$SENSITIVE_KEYS)[\"'][^>]*value\\s*=\\s*[\"'])[^\"']*([\"'])",
    )

    private val inputValueFirstRegex = Regex(
        pattern = "(?i)(<input\\b[^>]*value\\s*=\\s*[\"'])[^\"']*([\"'][^>]*name\\s*=\\s*[\"'](?:$SENSITIVE_KEYS)[\"'])",
    )

    private val authHeaderRegex = Regex(
        pattern = "(?i)(^|[\\r\\n]|(?<=\\s))((?:Proxy-)?Authorization\\s*:\\s*)(Bearer|Client-ID|Basic)?\\s*([^\\r\\n]+)",
    )

    private val apiKeyHeaderRegex = Regex(
        pattern = "(?i)(^|[\\r\\n]|(?<=\\s))((?:User-Api-Key|Api-Key|X-Api-Key|X-CSRF-Token)\\s*:\\s*)([^\\r\\n]+)",
    )

    private val cookieHeaderRegex = Regex(
        pattern = "(?i)(^|[\\r\\n]|(?<=\\s))((?:Set-)?Cookie2?\\s*:\\s*)([^\\r\\n]+)",
    )

    private val bearerInlineRegex = Regex(
        pattern = "(?i)\\b((?:Bearer|Basic)\\s+)([A-Za-z0-9._~+/=-]+)",
    )

    private val signInPairRegex = Regex(
        pattern = "(?i)([^=&\\s]+)=([^&\\s]+)",
    )

    fun redact(message: String, isSignInContext: Boolean = false): String {
        if (message.isEmpty()) return message
        var out = message
        out = authHeaderRegex.replace(out) { m ->
            val prefix = m.groupValues[1]
            val header = m.groupValues[2]
            val scheme = m.groupValues[3]
            if (scheme.isNotEmpty()) "$prefix$header$scheme <REDACTED>" else "$prefix$header<REDACTED>"
        }
        out = apiKeyHeaderRegex.replace(out, "$1$2<REDACTED>")
        out = cookieHeaderRegex.replace(out, "$1$2<REDACTED>")
        out = bearerInlineRegex.replace(out, "$1<REDACTED>")
        out = queryOrFormRegex.replace(out, "$1=<REDACTED>")
        out = jsonFieldRegex.replace(out, "$1<REDACTED>")
        out = inputNameFirstRegex.replace(out, "$1<REDACTED>$2")
        out = inputValueFirstRegex.replace(out, "$1<REDACTED>$2")

        if (isSignInContext || out.lowercase(Locale.ROOT).contains("/signin")) {
            if (!out.startsWith("http", ignoreCase = true) && out.contains("=") && !out.contains("\n")) {
                out = signInPairRegex.replace(out, "$1=<REDACTED>")
            }
        }
        return out
    }
}
