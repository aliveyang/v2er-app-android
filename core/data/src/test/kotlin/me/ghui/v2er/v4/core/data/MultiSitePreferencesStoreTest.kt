package me.ghui.v2er.v4.core.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.data.preferences.InMemoryPreferencesDataStore
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ProxyType
import me.ghui.v2er.v4.core.forum.ActionFeedback
import me.ghui.v2er.v4.core.forum.AuthSource
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.BoardSource
import me.ghui.v2er.v4.core.forum.FeedSource
import me.ghui.v2er.v4.core.forum.FeedTab
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.InMemorySiteRegistry
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.PagedResult
import me.ghui.v2er.v4.core.forum.PostItem
import me.ghui.v2er.v4.core.forum.ReplyDraft
import me.ghui.v2er.v4.core.forum.SiteCapabilities
import me.ghui.v2er.v4.core.forum.SiteDescriptor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import me.ghui.v2er.v4.core.forum.TopicSource
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.InMemorySiteCookiePersistence
import me.ghui.v2er.v4.core.network.SiteCookieStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiSitePreferencesStoreTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun createStore(): MultiSitePreferencesStore =
        MultiSitePreferencesStore(InMemoryPreferencesDataStore(), json)

    @Test
    fun activeSiteId_defaultsToV2ex_andPersistsSwitch() = runTest {
        val store = createStore()
        assertEquals(SiteId.V2EX, store.activeSiteId.first())

        store.setActiveSiteId(SiteId.LINUX_DO)
        assertEquals(SiteId.LINUX_DO, store.activeSiteId.first())

        store.setActiveSiteId(SiteId.V2EX)
        assertEquals(SiteId.V2EX, store.activeSiteId.first())
    }

    @Test
    fun account_isIsolatedPerSite_andClearingOneSiteKeepsOther() = runTest {
        val store = createStore()
        val v2exAccount = UserAccount(
            siteId = SiteId.V2EX,
            userId = "v2ex-1",
            username = "alice",
            displayName = "Alice",
        )
        val linuxAccount = UserAccount(
            siteId = SiteId.LINUX_DO,
            userId = "linux-2",
            username = "bob",
            displayName = "Bob",
        )

        store.saveAccount(v2exAccount)
        store.saveAccount(linuxAccount)

        assertEquals(v2exAccount, store.observeAccount(SiteId.V2EX).first())
        assertEquals(linuxAccount, store.observeAccount(SiteId.LINUX_DO).first())

        store.clearAccount(SiteId.V2EX)
        assertNull(store.observeAccount(SiteId.V2EX).first())
        assertEquals(linuxAccount, store.observeAccount(SiteId.LINUX_DO).first())
    }

    @Test
    fun readTopicIds_areIsolatedPerSite_andClearOnlyTargetSite() = runTest {
        val store = createStore()

        store.markTopicRead(SiteId.V2EX, "t1")
        store.markTopicRead(SiteId.V2EX, "t2")
        store.markTopicRead(SiteId.LINUX_DO, "l1")

        assertEquals(setOf("t1", "t2"), store.observeReadTopicIds(SiteId.V2EX).first())
        assertEquals(setOf("l1"), store.observeReadTopicIds(SiteId.LINUX_DO).first())

        store.markTopicRead(SiteId.LINUX_DO, "l2")
        assertEquals(setOf("l1", "l2"), store.observeReadTopicIds(SiteId.LINUX_DO).first())
        assertEquals(setOf("t1", "t2"), store.observeReadTopicIds(SiteId.V2EX).first())

        store.clearReadHistory(SiteId.V2EX)
        assertEquals(emptySet<String>(), store.observeReadTopicIds(SiteId.V2EX).first())
        assertEquals(setOf("l1", "l2"), store.observeReadTopicIds(SiteId.LINUX_DO).first())
    }

    @Test
    fun readTopicIds_capsAt500MostRecentPerSite() = runTest {
        val store = createStore()

        for (i in 1..510) {
            store.markTopicRead(SiteId.V2EX, "topic_$i")
        }

        val ids = store.observeReadTopicIds(SiteId.V2EX).first()
        assertEquals(MultiSitePreferencesStore.MAX_READ_TOPICS, ids.size)
        assertTrue("topic_510" in ids)
        assertTrue("topic_11" in ids)
        assertFalse("topic_1" in ids)
        assertFalse("topic_10" in ids)
    }

    @Test
    fun refreshAccount_clearsAccountWhenServerReturnsNull_andRetainsOnException() = runTest {
        val store = createStore()
        val site = AccountFakeSite(SiteId.V2EX)
        val coordinator = SiteSessionCoordinator(
            siteRegistry = InMemorySiteRegistry(listOf(site)),
            preferencesStore = store,
            cookieStore = SiteCookieStore(InMemorySiteCookiePersistence()),
        )
        val account = UserAccount(
            siteId = SiteId.V2EX,
            userId = "v2ex-1",
            username = "alice",
            displayName = "Alice",
        )
        store.saveAccount(account)

        site.accountProvider = { null }
        assertNull(coordinator.refreshAccount(SiteId.V2EX))
        assertNull(store.observeAccount(SiteId.V2EX).first())

        store.saveAccount(account)
        site.accountProvider = { throw IllegalStateException("network down") }
        assertNull(coordinator.refreshAccount(SiteId.V2EX))
        assertEquals(account, store.observeAccount(SiteId.V2EX).first())
    }

    @Test
    fun siteConfig_isIsolatedPerSite_andEnforcesCapabilityScoping() = runTest {
        val store = createStore()
        val v2exConfig = SiteConfig(
            enabled = true,
            networkMode = SiteNetworkMode.CUSTOM,
            proxyEnabled = true,
            proxyType = ProxyType.SOCKS5,
            proxyHost = "127.0.0.1",
            proxyPort = 1080,
            dohUrl = "https://dns.example/dns-query",
            mirrorOrigin = "https://mirror.example.com/",
            apiV2Token = "secret-token",
        )
        store.updateSiteConfig(SiteId.V2EX, v2exConfig)

        val savedV2ex = store.observeSiteConfig(SiteId.V2EX).first()
        val savedLinuxDo = store.observeSiteConfig(SiteId.LINUX_DO).first()

        assertEquals("https://mirror.example.com", savedV2ex.mirrorOrigin)
        assertEquals("secret-token", savedV2ex.apiV2Token)
        assertEquals(SiteNetworkMode.FOLLOW_GLOBAL, savedLinuxDo.networkMode)
        assertFalse(savedLinuxDo.proxyEnabled)

        val globalConfig = NetworkExitConfig(
            proxyEnabled = true,
            proxyType = ProxyType.HTTP,
            proxyHost = "127.0.0.1",
            proxyPort = 7890,
            dohUrl = "https://global.dns/dns-query",
        )
        val effectiveV2ex = savedV2ex.toEffectiveNetworkConfig(
            globalConfig = globalConfig,
            capabilities = SiteCapabilities(supportsMirrorOrigin = true, supportsApiV2Token = true),
        )
        assertEquals(ProxyType.SOCKS5, effectiveV2ex.proxyType)
        assertEquals(1080, effectiveV2ex.proxyPort)
        assertEquals("https://mirror.example.com", effectiveV2ex.mirrorOrigin)
        assertEquals("secret-token", effectiveV2ex.v2exApiV2Token)

        val effectiveLinuxDo = savedLinuxDo.copy(
            mirrorOrigin = "https://should-be-stripped.example",
            apiV2Token = "should-be-stripped",
        ).toEffectiveNetworkConfig(
            globalConfig = globalConfig,
            capabilities = SiteCapabilities(supportsMirrorOrigin = false, supportsApiV2Token = false),
        )
        assertEquals(ProxyType.HTTP, effectiveLinuxDo.proxyType)
        assertEquals(7890, effectiveLinuxDo.proxyPort)
        assertEquals("", effectiveLinuxDo.mirrorOrigin)
        assertEquals("", effectiveLinuxDo.v2exApiV2Token)
    }

    @Test
    fun bottomTabs_defaultsToFirstFour_andAlwaysPreservesFeed() = runTest {
        val store = createStore()
        assertEquals(
            listOf(HomeNavTab.FEED, HomeNavTab.BOARDS, HomeNavTab.NOTIFICATIONS, HomeNavTab.BOOKMARKS),
            store.observeBottomTabs().first(),
        )

        store.setBottomTabs(listOf(HomeNavTab.PROFILE, HomeNavTab.BOOKMARKS))
        assertEquals(
            listOf(HomeNavTab.FEED, HomeNavTab.BOOKMARKS, HomeNavTab.PROFILE),
            store.observeBottomTabs().first(),
        )
    }

    @Test
    fun startupSitePolicy_persistsFixedSite() = runTest {
        val store = createStore()
        assertEquals(StartupSiteMode.LAST_ACTIVE, store.observeStartupSitePolicy().first().mode)

        store.setStartupSitePolicy(
            StartupSitePolicy(mode = StartupSiteMode.FIXED, fixedSiteId = SiteId.LINUX_DO.value),
        )
        val loaded = store.observeStartupSitePolicy().first()
        assertEquals(StartupSiteMode.FIXED, loaded.mode)
        assertEquals(SiteId.LINUX_DO, loaded.resolveFixedSiteId())
    }

    private class AccountFakeSite(siteId: SiteId) : ForumSite {
        var accountProvider: suspend () -> UserAccount? = { null }

        override val descriptor: SiteDescriptor = SiteDescriptor(
            id = siteId,
            displayName = "Fake",
            baseUrl = "https://example.com",
            engineType = "fake",
        )

        override val feed: FeedSource = object : FeedSource {
            override suspend fun getTabs(): List<FeedTab> = emptyList()

            override suspend fun getFeed(
                tabId: String,
                cursor: PageCursor,
                forceRefresh: Boolean,
            ): PagedResult<TopicCard> = PagedResult(items = emptyList())
        }

        override val topic: TopicSource = object : TopicSource {
            override suspend fun getTopicDetail(
                topicId: String,
                initialFloor: Int?,
            ): TopicDetailPage = error("unused")

            override suspend fun getMorePosts(
                topicId: String,
                cursor: PageCursor,
            ): PagedResult<PostItem> = error("unused")

            override suspend fun reply(draft: ReplyDraft): PostItem = error("unused")

            override suspend fun setBookmarked(
                topicId: String,
                bookmarked: Boolean,
            ): ActionFeedback = error("unused")

            override suspend fun likeTopic(topicId: String): ActionFeedback = error("unused")

            override suspend fun likePost(
                topicId: String,
                postId: String,
            ): ActionFeedback = error("unused")
        }

        override val boards: BoardSource = object : BoardSource {
            override suspend fun getBoardGroups(forceRefresh: Boolean): List<BoardGroup> =
                emptyList()

            override suspend fun getBoardTopics(
                boardId: String,
                cursor: PageCursor,
                forceRefresh: Boolean,
            ): PagedResult<TopicCard> = PagedResult(items = emptyList())
        }

        override val auth: AuthSource = object : AuthSource {
            override val loginWebUrl: String = "https://example.com/signin"

            override suspend fun fetchCurrentAccount(): UserAccount? = accountProvider()

            override suspend fun logout() = Unit
        }
    }
}
