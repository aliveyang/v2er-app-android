package me.ghui.v2er.v4.site.linuxdo

import me.ghui.v2er.v4.core.forum.AuthMethod
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.ReplyPaginationMode
import me.ghui.v2er.v4.core.forum.ResolvedSiteLink
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.ChallengeDetector
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteUserAgentProvider
import me.ghui.v2er.v4.engine.discourse.DiscourseForumSite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinuxDoSiteConfigTest {

    @Test
    fun config_exposesLinuxDoIdentityColorsAndTabs() {
        val config = LinuxDoSiteConfig.config
        assertEquals(SiteId.LINUX_DO, config.siteId)
        assertEquals("LINUX DO", config.displayName)
        assertEquals("https://linux.do", config.baseUrl)
        assertEquals("https://linux.do", config.normalizedBaseUrl)
        assertEquals(0xFF1F2937L, config.accentColorHex)

        val tabs = config.defaultTabs
        assertEquals(listOf("latest", "top", "new", "unread"), tabs.map { it.id })
        assertEquals(listOf("最新", "热门", "新帖", "未读"), tabs.map { it.title })
        assertFalse(tabs.first { it.id == "latest" }.requiresAuth)
        assertFalse(tabs.first { it.id == "top" }.requiresAuth)
        assertTrue(tabs.first { it.id == "new" }.requiresAuth)
        assertTrue(tabs.first { it.id == "unread" }.requiresAuth)
    }

    @Test
    fun descriptor_declaresDiscourseCapabilities() {
        val descriptor = LinuxDoSiteConfig.descriptor
        assertEquals(SiteId.LINUX_DO, descriptor.id)
        assertEquals("LINUX DO", descriptor.displayName)
        assertEquals("https://linux.do", descriptor.baseUrl)
        assertEquals("discourse", descriptor.engineType)
        assertEquals(0xFF1F2937L, descriptor.accentColorHex)

        val capabilities = descriptor.capabilities
        assertTrue(capabilities.supportsTags)
        assertFalse(capabilities.supportsAppendix)
        assertTrue(capabilities.supportsReactions)
        assertTrue(capabilities.supportsQuoteReply)
        assertTrue(capabilities.supportsFloorJump)
        assertTrue(capabilities.supportsSearch)
        assertTrue(capabilities.supportsNotifications)
        assertTrue(capabilities.supportsBookmark)
        assertTrue(capabilities.supportsLike)
        assertTrue(capabilities.requiresChallengeBridge)
        assertEquals(ReplyPaginationMode.POST_STREAM, capabilities.replyPaginationMode)
        assertTrue(capabilities.authMethods.contains(AuthMethod.WEBVIEW_LOGIN))
    }

    @Test
    fun site_matchesLinuxDoLinksViaDiscourseEngine() {
        val store = SiteCookieStore()
        val site: ForumSite = DiscourseForumSite(
            config = LinuxDoSiteConfig.config,
            httpClientFactory = SiteHttpClientFactory(store, SiteUserAgentProvider()),
            challengeDetector = ChallengeDetector(),
            cookieStore = store,
        )

        assertEquals(
            ResolvedSiteLink.Topic(SiteId.LINUX_DO, "123"),
            site.resolveUrl("https://linux.do/t/slug/123"),
        )
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.LINUX_DO, "123", floor = 45),
            site.resolveUrl("https://linux.do/t/slug/123/45"),
        )
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.LINUX_DO, "456"),
            site.resolveUrl("https://linux.do/t/topic/456"),
        )
        assertEquals(
            ResolvedSiteLink.Board(SiteId.LINUX_DO, "7"),
            site.resolveUrl("https://linux.do/c/dev/7"),
        )
        assertEquals(
            ResolvedSiteLink.Member(SiteId.LINUX_DO, "alice"),
            site.resolveUrl("https://linux.do/u/alice"),
        )
        assertNull(site.resolveUrl("https://example.com/t/slug/123"))
        assertEquals("https://linux.do/login", site.auth.loginWebUrl)
    }
}
