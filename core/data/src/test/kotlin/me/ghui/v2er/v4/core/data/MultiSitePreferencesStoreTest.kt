package me.ghui.v2er.v4.core.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.data.preferences.InMemoryPreferencesDataStore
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
