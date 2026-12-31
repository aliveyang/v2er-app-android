package me.ghui.v2er.v4.site.v2ex

import me.ghui.v2er.v4.core.forum.AuthMethod
import me.ghui.v2er.v4.core.forum.FeedTab
import me.ghui.v2er.v4.core.forum.ReplyPaginationMode
import me.ghui.v2er.v4.core.forum.SiteCapabilities
import me.ghui.v2er.v4.core.forum.SiteDescriptor
import me.ghui.v2er.v4.core.forum.SiteId

/**
 * V2EX 站点元信息、能力声明与信息流 Tab 定义。
 */
object V2exSiteConfig {

    const val BASE_URL: String = "https://www.v2ex.com"
    const val ALT_BASE_URL: String = "https://v2ex.com"
    const val ENGINE_TYPE: String = "v2ex-html"

    val capabilities: SiteCapabilities = SiteCapabilities(
        supportsAppendix = true,
        supportsTags = false,
        supportsReactions = false,
        supportsQuoteReply = true,
        supportsFloorJump = false,
        supportsCreateTopic = false,
        supportsSearch = true,
        supportsNotifications = true,
        supportsBookmark = true,
        supportsBookmarkList = true,
        supportsLike = true,
        supportsMirrorOrigin = true,
        supportsApiV2Token = true,
        requiresChallengeBridge = true,
        replyPaginationMode = ReplyPaginationMode.PAGE_NUMBER,
        authMethods = setOf(AuthMethod.WEBVIEW_LOGIN),
    )

    val descriptor: SiteDescriptor = SiteDescriptor(
        id = SiteId.V2EX,
        displayName = "V2EX",
        baseUrl = BASE_URL,
        engineType = ENGINE_TYPE,
        accentColorHex = 0xFF333344L,
        capabilities = capabilities,
    )

    val tabs: List<FeedTab> = listOf(
        FeedTab(id = "all", title = "全部"),
        FeedTab(id = "tech", title = "技术"),
        FeedTab(id = "creative", title = "创意"),
        FeedTab(id = "play", title = "好玩"),
        FeedTab(id = "apple", title = "Apple"),
        FeedTab(id = "jobs", title = "酷工作"),
        FeedTab(id = "deals", title = "交易"),
        FeedTab(id = "city", title = "城市"),
        FeedTab(id = "qna", title = "问与答"),
        FeedTab(id = "hot", title = "最热"),
        FeedTab(id = "recent", title = "最新"),
        FeedTab(id = "members", title = "关注", requiresAuth = true),
    )
}
