package me.ghui.v2er.v4.site.linuxdo

import me.ghui.v2er.v4.core.forum.FeedTab
import me.ghui.v2er.v4.core.forum.SiteDescriptor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.engine.discourse.DiscourseSiteConfig
import me.ghui.v2er.v4.engine.discourse.toSiteDescriptor

/**
 * Linux.do site instance configuration consumed by the generic Discourse engine.
 */
object LinuxDoSiteConfig {

    const val BASE_URL: String = "https://linux.do"

    val tabs: List<FeedTab> = listOf(
        FeedTab(id = "latest", title = "最新"),
        FeedTab(id = "top", title = "热门"),
        FeedTab(id = "new", title = "新帖", requiresAuth = true),
        FeedTab(id = "unread", title = "未读", requiresAuth = true),
    )

    val config: DiscourseSiteConfig = DiscourseSiteConfig(
        siteId = SiteId.LINUX_DO,
        displayName = "LINUX DO",
        baseUrl = BASE_URL,
        accentColorHex = 0xFF1F2937L,
        defaultTabs = tabs,
    )

    val descriptor: SiteDescriptor
        get() = config.toSiteDescriptor()
}
