package me.ghui.v2er.v4.engine.discourse

import me.ghui.v2er.v4.core.forum.AuthMethod
import me.ghui.v2er.v4.core.forum.FeedTab
import me.ghui.v2er.v4.core.forum.ReplyPaginationMode
import me.ghui.v2er.v4.core.forum.SiteCapabilities
import me.ghui.v2er.v4.core.forum.SiteDescriptor
import me.ghui.v2er.v4.core.forum.SiteId

/**
 * Static configuration of a Discourse site. Any Discourse instance can be plugged into
 * [DiscourseForumSite] by supplying this config; nothing in the engine is Linux.do specific.
 */
data class DiscourseSiteConfig(
    val siteId: SiteId,
    val displayName: String,
    val baseUrl: String,
    val accentColorHex: Long? = null,
    val defaultTabs: List<FeedTab> = DEFAULT_TABS,
    val loginPath: String = "/login",
    val postsPerChunk: Int = 20,
    val requiresChallengeBridge: Boolean = true,
) {
    init {
        require(siteId.value.isNotBlank()) { "siteId must not be blank" }
        require(displayName.isNotBlank()) { "displayName must not be blank" }
        require(baseUrl.isNotBlank()) { "baseUrl must not be blank" }
        require(loginPath.startsWith("/")) { "loginPath must start with '/': $loginPath" }
        require(postsPerChunk > 0) { "postsPerChunk must be > 0, was $postsPerChunk" }
    }

    /** [baseUrl] with any trailing slashes stripped. */
    val normalizedBaseUrl: String
        get() = baseUrl.trimEnd('/')

    companion object {
        val DEFAULT_TABS: List<FeedTab> = listOf(
            FeedTab(id = "latest", title = "最新"),
            FeedTab(id = "top", title = "热门"),
            FeedTab(id = "new", title = "新帖", requiresAuth = true),
            FeedTab(id = "unread", title = "未读", requiresAuth = true),
        )
    }
}

/**
 * Builds the protocol-independent [SiteDescriptor] for a Discourse site config.
 */
fun DiscourseSiteConfig.toSiteDescriptor(): SiteDescriptor = SiteDescriptor(
    id = siteId,
    displayName = displayName,
    baseUrl = normalizedBaseUrl,
    engineType = ENGINE_TYPE,
    accentColorHex = accentColorHex,
    capabilities = SiteCapabilities(
        supportsTags = true,
        supportsAppendix = false,
        supportsReactions = true,
        supportsQuoteReply = true,
        supportsFloorJump = true,
        supportsCreateTopic = false,
        supportsSearch = true,
        supportsNotifications = true,
        supportsBookmark = true,
        supportsBookmarkList = true,
        supportsLike = true,
        supportsMirrorOrigin = false,
        supportsApiV2Token = false,
        requiresChallengeBridge = requiresChallengeBridge,
        replyPaginationMode = ReplyPaginationMode.POST_STREAM,
        authMethods = setOf(AuthMethod.WEBVIEW_LOGIN),
    ),
)

const val DISCOURSE_ENGINE_TYPE: String = "discourse"

private const val ENGINE_TYPE: String = DISCOURSE_ENGINE_TYPE
