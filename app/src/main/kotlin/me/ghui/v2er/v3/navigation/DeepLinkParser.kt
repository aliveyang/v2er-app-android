package me.ghui.v2er.v3.navigation

import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.navigation.V4Route
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

data class ParsedDeepLink(
    val route: V4Route,
    val shortcutId: String? = null,
)

object DeepLinkParser {
    const val SHORTCUT_SCHEME = "v2er"
    const val SHORTCUT_HOST = "me.ghui.v2er.v4"
    const val LEGACY_SHORTCUT_HOST = "me.ghui.v2er.v3"

    private val SHORTCUT_HOSTS = setOf(SHORTCUT_HOST, LEGACY_SHORTCUT_HOST)

    const val SHORTCUT_ID_DAILY_HOT = "dailyHot"
    const val SHORTCUT_ID_MY_STAR = "myStar"
    const val SHORTCUT_ID_NEW_POST = "newPost"

    const val SHORTCUT_URI_DAILY_HOT = "$SHORTCUT_SCHEME://$SHORTCUT_HOST/daily_hot"
    const val SHORTCUT_URI_MY_STAR = "$SHORTCUT_SCHEME://$SHORTCUT_HOST/my_star"
    const val SHORTCUT_URI_CREATE_TOPIC = "$SHORTCUT_SCHEME://$SHORTCUT_HOST/create_topic"

    private const val DEFAULT_V2EX_ORIGIN = "https://www.v2ex.com"

    fun parse(
        rawUrl: String?,
        mirrorOrigin: String = "",
        allowWapFallback: Boolean = true,
    ): ParsedDeepLink? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        val normalizedInput = when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") -> "$DEFAULT_V2EX_ORIGIN$trimmed"
            else -> trimmed
        }

        val uri = runCatching { URI(normalizedInput) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null

        if (scheme == SHORTCUT_SCHEME && host in SHORTCUT_HOSTS) {
            return parseShortcut(uri.path.orEmpty())
        }

        if (scheme != "https" && scheme != "http") return null
        if (!isTrustedV2exHost(host, mirrorOrigin)) return null

        val segments = uri.rawPath
            .orEmpty()
            .split('/')
            .filter { it.isNotEmpty() }
            .map { decodeSegment(it) }

        if (segments.size >= 2) {
            when (segments[0].lowercase()) {
                "t" -> {
                    val topicId = segments[1].trim()
                    if (topicId.isNotEmpty() && topicId.all(Char::isDigit)) {
                        return ParsedDeepLink(
                            route = V4Route.Topic(siteId = SiteId.V2EX.value, topicId = topicId),
                        )
                    }
                }
                "go" -> {
                    val nodeName = segments[1].trim()
                    if (isValidPathSegment(nodeName)) {
                        return ParsedDeepLink(
                            route = V4Route.BoardTopics(
                                siteId = SiteId.V2EX.value,
                                boardId = nodeName,
                                boardName = nodeName,
                            ),
                        )
                    }
                }
                "member" -> {
                    val username = segments[1].trim()
                    if (isValidPathSegment(username)) {
                        return ParsedDeepLink(
                            route = V4Route.Member(siteId = SiteId.V2EX.value, username = username),
                        )
                    }
                }
            }
        }

        if (allowWapFallback && scheme == "https") {
            return ParsedDeepLink(route = V4Route.WapBrowser(url = normalizedInput))
        }

        return null
    }

    private fun parseShortcut(path: String): ParsedDeepLink? {
        val normalizedPath = path.trimEnd('/').lowercase()
        return when (normalizedPath) {
            "/daily_hot" -> ParsedDeepLink(
                route = V4Route.Home,
                shortcutId = SHORTCUT_ID_DAILY_HOT,
            )
            "/my_star" -> ParsedDeepLink(
                route = V4Route.Home,
                shortcutId = SHORTCUT_ID_MY_STAR,
            )
            "/create_topic" -> ParsedDeepLink(
                route = V4Route.Home,
                shortcutId = SHORTCUT_ID_NEW_POST,
            )
            else -> null
        }
    }

    private fun isTrustedV2exHost(host: String, mirrorOrigin: String): Boolean {
        if (host == "v2ex.com" || host.endsWith(".v2ex.com")) {
            return true
        }
        val mirrorHost = extractMirrorHost(mirrorOrigin) ?: return false
        return host.equals(mirrorHost, ignoreCase = true)
    }

    private fun extractMirrorHost(mirrorOrigin: String): String? {
        val trimmed = mirrorOrigin.trim()
        if (trimmed.isEmpty()) return null
        val candidate = if ("://" in trimmed) trimmed else "https://$trimmed"
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        return uri.host?.lowercase()?.takeIf { it.isNotBlank() }
    }

    private fun decodeSegment(raw: String): String {
        // URL 路径段中 `+` 是字面量（如 /go/c++），不能使用 URLDecoder 直接将 `+` 视作空格。
        return runCatching {
            URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.UTF_8.name())
        }.getOrDefault(raw)
    }

    private fun isValidPathSegment(segment: String): Boolean =
        segment.isNotEmpty() &&
            !segment.contains('/') &&
            !segment.contains('\\') &&
            !segment.contains('?') &&
            !segment.contains('#') &&
            !segment.contains("..")
}
