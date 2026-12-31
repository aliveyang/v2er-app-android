package me.ghui.v2er.v4.navigation

import kotlinx.serialization.Serializable
import me.ghui.v2er.v3.navigation.DeepLinkParser
import me.ghui.v2er.v3.navigation.V2erRoute
import me.ghui.v2er.v4.core.forum.ResolvedSiteLink
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry

/**
 * V4 统一多站点类型安全路由：除全局设置/图库/内置浏览器外，全部强携带 `siteId`。
 */
@Serializable
sealed interface V4Route {
    @Serializable
    data object Home : V4Route

    @Serializable
    data class Topic(
        val siteId: String,
        val topicId: String,
        val initialFloor: Int? = null,
    ) : V4Route

    @Serializable
    data class Boards(val siteId: String) : V4Route

    @Serializable
    data class BoardTopics(
        val siteId: String,
        val boardId: String,
        val boardName: String = "",
    ) : V4Route

    @Serializable
    data class Search(val siteId: String) : V4Route

    @Serializable
    data class Member(val siteId: String, val username: String) : V4Route

    @Serializable
    data class Notifications(val siteId: String) : V4Route

    @Serializable
    data class WebAuth(
        val siteId: String,
        val url: String,
        val title: String = "",
    ) : V4Route

    @Serializable
    data class Gallery(
        val galleryId: String,
        val initialIndex: Int = 0,
    ) : V4Route

    @Serializable
    data object Settings : V4Route

    @Serializable
    data object DarkModeSettings : V4Route

    @Serializable
    data object NetworkSettings : V4Route

    @Serializable
    data object MyUploads : V4Route

    @Serializable
    data object Faq : V4Route

    @Serializable
    data class SiteSettings(val siteId: String) : V4Route

    @Serializable
    data class WapBrowser(
        val url: String,
        val title: String? = null,
    ) : V4Route
}

/**
 * 将站点契约层的深链解析结果映射为 V4 路由。
 */
fun ResolvedSiteLink.toV4Route(): V4Route = when (this) {
    is ResolvedSiteLink.Topic -> V4Route.Topic(
        siteId = siteId.value,
        topicId = topicId,
        initialFloor = floor,
    )

    is ResolvedSiteLink.Board -> V4Route.BoardTopics(
        siteId = siteId.value,
        boardId = boardId,
        boardName = boardId,
    )

    is ResolvedSiteLink.Member -> V4Route.Member(
        siteId = siteId.value,
        username = usernameOrId,
    )
}

/**
 * 跨站深链解析：优先交给 [SiteRegistry] 识别 V2EX / Linux.do 等已注册站点链接。
 */
fun resolveV4Route(siteRegistry: SiteRegistry, url: String): V4Route? {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return null
    return siteRegistry.resolveUrl(trimmed)?.toV4Route()
}

/**
 * 外部 Intent / 站内链接的完整路由解析：站点深链优先，其次兼容 v2er:// 快捷方式与未知 https 链接。
 */
fun resolveV4IntentRoute(
    siteRegistry: SiteRegistry,
    rawUrl: String?,
    mirrorOrigin: String = "",
): V4Route? {
    val trimmed = rawUrl?.trim().orEmpty()
    if (trimmed.isEmpty()) return null

    val candidates = buildList {
        add(trimmed)
        if (trimmed.startsWith("//")) add("https:$trimmed")
        if (trimmed.startsWith("/")) add("https://www.v2ex.com$trimmed")
    }
    for (candidate in candidates) {
        resolveV4Route(siteRegistry, candidate)?.let { return it }
    }

    val parsed = DeepLinkParser.parse(trimmed, mirrorOrigin)
    if (parsed == null) {
        val browserUrl = when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            else -> null
        }
        return browserUrl?.let { V4Route.WapBrowser(url = it) }
    }
    return when (val route = parsed.route) {
        V2erRoute.DailyHot,
        is V2erRoute.Star,
        is V2erRoute.CreateTopic,
        -> V4Route.Home

        is V2erRoute.Topic -> V4Route.Topic(
            siteId = SiteId.V2EX.value,
            topicId = route.topicId,
        )

        is V2erRoute.Node -> V4Route.BoardTopics(
            siteId = SiteId.V2EX.value,
            boardId = route.nodeName,
            boardName = route.nodeName,
        )

        is V2erRoute.Member -> V4Route.Member(
            siteId = SiteId.V2EX.value,
            username = route.username,
        )

        is V2erRoute.WapBrowser -> V4Route.WapBrowser(
            url = route.url,
            title = route.title,
        )

        else -> null
    }
}
