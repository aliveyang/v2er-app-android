package me.ghui.v2er.v4.feature.forum

import kotlinx.coroutines.CancellationException
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteSessionGeneration

/**
 * 统一过盾重试辅助：调用任意 [me.ghui.v2er.v4.core.forum.ForumSite] 接口时，如果抛出
 * [ForumError.ChallengeRequired]，则挂起等待用户在 WebView 中完成安全验证，成功后再自动重试
 * 原请求一次；若用户取消验证则抛出友好错误提示。
 *
 * 当传入 [sessionGeneration] 与 [siteId] 时，会记录请求发出前的过盾代际；若捕获到
 * [ForumError.ChallengeRequired] 时该代际已经落后于站点当前代际（旧代际 403 残影），
 * [ChallengeBridge] 会直接放行而不弹窗，这里随即静默重试一次。
 */
suspend fun <T> runWithChallengeRetry(
    challengeBridge: ChallengeBridge,
    sessionGeneration: SiteSessionGeneration? = null,
    siteId: SiteId? = null,
    block: suspend () -> T,
): T {
    val clearanceGenBefore = siteId?.let { resolvedSiteId ->
        sessionGeneration?.currentClearanceGen(resolvedSiteId)
    }
    return try {
        block()
    } catch (first: ForumError.ChallengeRequired) {
        val usedClearanceGen = if (siteId == null || siteId == first.siteId) {
            clearanceGenBefore
        } else {
            null
        }
        val passed = challengeBridge.requestChallenge(
            first.siteId,
            first.challengeUrl,
            first.reason,
            usedClearanceGen,
        )
        if (!passed) {
            throw ForumError.NetworkFailure(
                siteId = first.siteId,
                message = "需要完成安全验证后才能继续操作",
            )
        }
        try {
            block()
        } catch (retryError: ForumError.ChallengeRequired) {
            throw ForumError.NetworkFailure(
                siteId = retryError.siteId,
                message = "安全验证未通过，请稍后重试",
            )
        }
    }
}

internal fun Throwable.toUserMessage(): String = when (this) {
    is ForumError.AuthRequired -> "请先登录后再操作"
    is ForumError.RateLimited -> {
        val seconds = retryAfterSeconds
        if (seconds != null && seconds > 0L) {
            "操作过于频繁，请 ${seconds} 秒后重试"
        } else {
            "操作过于频繁，请稍后重试"
        }
    }
    is ForumError.NotFound -> "内容不存在或已被删除"
    is ForumError.UnsupportedCapability -> "当前站点暂不支持该功能"
    is ForumError.ChallengeRequired -> "需要完成安全验证"
    is ForumError.NetworkFailure -> message?.substringAfter("] ")?.ifBlank { "网络请求失败" } ?: "网络请求失败"
    is CancellationException -> throw this
    else -> message?.ifBlank { "加载失败，请稍后重试" } ?: "加载失败，请稍后重试"
}
