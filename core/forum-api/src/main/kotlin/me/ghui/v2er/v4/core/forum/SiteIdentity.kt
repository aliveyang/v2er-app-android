package me.ghui.v2er.v4.core.forum

import kotlinx.serialization.Serializable

/**
 * 站点唯一标识，贯穿路由、Session、CookieJar、缓存与历史记录的命名空间隔离。
 */
@JvmInline
@Serializable
value class SiteId(val value: String) {
    init {
        require(value.isNotBlank()) { "SiteId must not be blank" }
    }

    override fun toString(): String = value

    companion object {
        val V2EX = SiteId("v2ex")
        val LINUX_DO = SiteId("linuxdo")
    }
}

@Serializable
enum class ReplyPaginationMode {
    /** 传统页码分页（如 V2EX） */
    PAGE_NUMBER,

    /** 基于楼层 ID 切片的流式分页（如 Discourse post_stream） */
    POST_STREAM,
}

@Serializable
enum class AuthMethod {
    /** 通过内置 WebView 完成登录并同步 Cookie（兼容 Cloudflare 盾与 2FA） */
    WEBVIEW_LOGIN,

    /** 原生账号密码表单登录 */
    PASSWORD,

    /** Personal Access Token / User API Key */
    API_TOKEN,
}

/**
 * 站点能力声明：UI 与业务层通过能力开关驱动行为，而非硬编码判断站点类型。
 */
@Serializable
data class SiteCapabilities(
    val supportsTags: Boolean = false,
    val supportsAppendix: Boolean = false,
    val supportsReactions: Boolean = false,
    val supportsQuoteReply: Boolean = false,
    val supportsFloorJump: Boolean = false,
    val supportsCreateTopic: Boolean = false,
    val supportsSearch: Boolean = true,
    val supportsNotifications: Boolean = true,
    val supportsBookmark: Boolean = true,
    val supportsBookmarkList: Boolean = false,
    val supportsLike: Boolean = true,
    val supportsMirrorOrigin: Boolean = false,
    val supportsApiV2Token: Boolean = false,
    val requiresChallengeBridge: Boolean = false,
    val replyPaginationMode: ReplyPaginationMode = ReplyPaginationMode.PAGE_NUMBER,
    val authMethods: Set<AuthMethod> = setOf(AuthMethod.WEBVIEW_LOGIN),
)

/**
 * 站点静态描述信息。
 */
@Serializable
data class SiteDescriptor(
    val id: SiteId,
    val displayName: String,
    val baseUrl: String,
    val engineType: String,
    val accentColorHex: Long? = null,
    val capabilities: SiteCapabilities = SiteCapabilities(),
)
