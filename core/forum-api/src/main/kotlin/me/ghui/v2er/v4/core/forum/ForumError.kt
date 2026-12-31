package me.ghui.v2er.v4.core.forum

/**
 * 跨站点统一错误语义，使 UI 与过盾/登录中间件可以统一处理异常而不感知站点协议。
 */
sealed class ForumError(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {

    /**
     * 触发 Cloudflare 盾或人机风控，交由 WebView 过盾桥完成验证并重放请求。
     */
    class ChallengeRequired(
        val siteId: SiteId,
        val challengeUrl: String,
        val reason: String = "需要安全验证",
    ) : ForumError("[$siteId] $reason ($challengeUrl)")

    /**
     * 需要登录或登录态已过期。
     */
    class AuthRequired(
        val siteId: SiteId,
        reason: String = "请先登录",
    ) : ForumError("[$siteId] $reason")

    /**
     * 触发站点频率限制。
     */
    class RateLimited(
        val siteId: SiteId,
        val retryAfterSeconds: Long? = null,
    ) : ForumError("[$siteId] 请求过于频繁")

    class NotFound(
        val siteId: SiteId,
        val resource: String,
    ) : ForumError("[$siteId] 资源不存在: $resource")

    class UnsupportedCapability(
        val siteId: SiteId,
        val capability: String,
    ) : ForumError("[$siteId] 当前站点不支持: $capability")

    class NetworkFailure(
        val siteId: SiteId,
        message: String,
        cause: Throwable? = null,
    ) : ForumError("[$siteId] $message", cause)
}
