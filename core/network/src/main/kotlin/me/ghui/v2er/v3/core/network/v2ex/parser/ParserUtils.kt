package me.ghui.v2er.v3.core.network.v2ex.parser

import me.ghui.v2er.v3.core.network.client.V2exConstants

internal object ParserUtils {

    private val queryParamCache = Regex("[?&]([^=&#]+)=([^&#]*)")
    private val topicIdRegex = Regex("/t/(\\d+)")
    private val digitsRegex = Regex("\\d+")

    fun normalizeAvatar(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var url = raw.trim()
        if (url.startsWith("//")) {
            url = "https:$url"
        } else if (url.startsWith("/")) {
            url = "${V2exConstants.BASE_URL}$url"
        }
        url = url
            .replace("_mini.png", "_large.png")
            .replace("_normal.png", "_large.png")
            .replace("mini.png", "large.png")
            .replace("normal.png", "large.png")
        return url
    }

    fun normalizeUrl(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") -> "${V2exConstants.BASE_URL}$trimmed"
            else -> "${V2exConstants.BASE_URL}/$trimmed"
        }
    }

    fun extractTopicId(link: String?): String {
        if (link.isNullOrBlank()) return ""
        val match = topicIdRegex.find(link)
        if (match != null) return match.groupValues[1]
        val withoutHash = link.substringBefore('#').substringBefore('?')
        return withoutHash.substringAfterLast('/').trim()
    }

    fun extractNodeName(link: String?): String {
        if (link.isNullOrBlank()) return ""
        val withoutQuery = link.substringBefore('#').substringBefore('?')
        return withoutQuery.substringAfterLast('/').trim()
    }

    fun extractUsernameFromMemberLink(link: String?): String {
        if (link.isNullOrBlank()) return ""
        val withoutQuery = link.substringBefore('#').substringBefore('?')
        return withoutQuery.substringAfterLast('/').trim()
    }

    fun extractQueryParam(url: String?, key: String): String? {
        if (url.isNullOrBlank()) return null
        return queryParamCache.findAll(url)
            .firstOrNull { it.groupValues[1] == key }
            ?.groupValues
            ?.get(2)
            ?.trimEnd('\'', ';', ' ')
    }

    fun extractQuotedPathFromOnClick(onclick: String?, prefix: String): String? {
        if (onclick.isNullOrBlank()) return null
        val start = onclick.indexOf(prefix)
        if (start < 0) return null
        val endQuote = onclick.indexOf('\'', start).takeIf { it > start }
            ?: onclick.indexOf('"', start).takeIf { it > start }
            ?: onclick.length
        return onclick.substring(start, endQuote).trim()
    }

    fun extractLocationHref(onclick: String?): String? {
        if (onclick.isNullOrBlank()) return null
        val marker = "location.href = '"
        val idx = onclick.indexOf(marker)
        if (idx >= 0) {
            val start = idx + marker.length
            val end = onclick.indexOf('\'', start)
            if (end > start) return onclick.substring(start, end)
        }
        val altMarker = "location.href='"
        val altIdx = onclick.indexOf(altMarker)
        if (altIdx >= 0) {
            val start = altIdx + altMarker.length
            val end = onclick.indexOf('\'', start)
            if (end > start) return onclick.substring(start, end)
        }
        return null
    }

    fun parseIntSafe(raw: String?): Int {
        if (raw.isNullOrBlank()) return 0
        val cleaned = raw.replace(",", "").trim()
        cleaned.toIntOrNull()?.let { return it }
        return digitsRegex.find(cleaned)?.value?.toIntOrNull() ?: 0
    }
}
