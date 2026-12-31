package me.ghui.v2er.v4.core.data

import kotlinx.serialization.Serializable
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ProxyType
import me.ghui.v2er.v4.core.forum.SiteCapabilities
import me.ghui.v2er.v4.core.forum.SiteId

/**
 * 站点网络路由模式：跟随全局默认代理/DoH，或使用本站独立网络配置。
 */
@Serializable
enum class SiteNetworkMode {
    FOLLOW_GLOBAL,
    CUSTOM,
}

/**
 * 首页底部导航栏候选 Tab（动态常驻，其余 4 项可在通用设置中自由勾选）。
 */
@Serializable
enum class HomeNavTab(val label: String) {
    FEED("动态"),
    BOARDS("板块"),
    NOTIFICATIONS("通知"),
    BOOKMARKS("收藏"),
    PROFILE("我的"),
    ;

    companion object {
        val DEFAULT_TABS: List<HomeNavTab> = listOf(
            FEED,
            BOARDS,
            NOTIFICATIONS,
            BOOKMARKS,
        )

        fun normalize(tabs: List<HomeNavTab>): List<HomeNavTab> {
            val selected = tabs.toSet() + FEED
            return entries.filter { it in selected }
        }
    }
}

/**
 * 启动时默认进入站点的策略。
 */
@Serializable
enum class StartupSiteMode {
    LAST_ACTIVE,
    FIXED,
}

@Serializable
data class StartupSitePolicy(
    val mode: StartupSiteMode = StartupSiteMode.LAST_ACTIVE,
    val fixedSiteId: String = SiteId.V2EX.value,
) {
    fun resolveFixedSiteId(): SiteId = runCatching { SiteId(fixedSiteId) }.getOrDefault(SiteId.V2EX)
}

/**
 * 单个站点的隔离配置：站点启用态、分站网络覆盖、以及站点专属适配参数。
 */
@Serializable
data class SiteConfig(
    val enabled: Boolean = true,
    val networkMode: SiteNetworkMode = SiteNetworkMode.FOLLOW_GLOBAL,
    val proxyEnabled: Boolean = false,
    val proxyType: ProxyType = ProxyType.HTTP,
    val proxyHost: String = "",
    val proxyPort: Int = 7890,
    val dohUrl: String = "",
    val mirrorOrigin: String = "",
    val apiV2Token: String = "",
) {
    val hasCustomProxy: Boolean
        get() = proxyEnabled && proxyHost.isNotBlank() && proxyPort in 1..65535

    val hasCustomDoh: Boolean
        get() = dohUrl.isNotBlank()

    val hasMirror: Boolean
        get() = mirrorOrigin.isNotBlank()

    val hasApiV2Token: Boolean
        get() = apiV2Token.isNotBlank()

    /**
     * 结合全局默认网络配置与站点能力声明，计算该站点实际生效的 [NetworkExitConfig]。
     * 站点不支持的专属字段（例如非 V2EX 站点的镜像源与 API v2 Token）会被强制清空，避免跨站串扰。
     */
    fun toEffectiveNetworkConfig(
        globalConfig: NetworkExitConfig,
        capabilities: SiteCapabilities = SiteCapabilities(),
    ): NetworkExitConfig {
        val useCustom = networkMode == SiteNetworkMode.CUSTOM
        return NetworkExitConfig(
            proxyEnabled = if (useCustom) proxyEnabled else globalConfig.proxyEnabled,
            proxyType = if (useCustom) proxyType else globalConfig.proxyType,
            proxyHost = if (useCustom) proxyHost.trim() else globalConfig.proxyHost.trim(),
            proxyPort = if (useCustom) proxyPort else globalConfig.proxyPort,
            dohUrl = if (useCustom) dohUrl.trim() else globalConfig.dohUrl.trim(),
            mirrorOrigin = if (capabilities.supportsMirrorOrigin) mirrorOrigin.trim() else "",
            v2exApiV2Token = if (capabilities.supportsApiV2Token) apiV2Token.trim() else "",
        )
    }
}
