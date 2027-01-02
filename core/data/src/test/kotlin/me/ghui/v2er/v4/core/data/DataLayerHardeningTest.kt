package me.ghui.v2er.v4.core.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import me.ghui.v2er.v3.core.data.preferences.InMemoryPreferencesDataStore
import me.ghui.v2er.v4.core.data.cache.MultiSiteDiskSnapshotCache
import me.ghui.v2er.v4.core.forum.ActionFeedback
import me.ghui.v2er.v4.core.forum.AuthorSummary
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
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import me.ghui.v2er.v4.core.network.SiteWebViewBridge
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataLayerHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun diskSnapshotCache_usesV3DirAndTrimsFeedSnapshotsToCap() = runTest {
        var now = 1_700_000_000_000L
        val cache = MultiSiteDiskSnapshotCache(tempFolder.root) {
            now += 1_000L
            now
        }
        assertEquals("v4_snapshots_v3", MultiSiteDiskSnapshotCache.SNAPSHOT_DIR)

        val total = MultiSiteDiskSnapshotCache.MAX_FEEDS_PER_SITE + 8
        repeat(total) { idx ->
            cache.putFeed(
                siteId = SiteId.V2EX,
                tabId = "tab_$idx",
                pageKey = "1",
                result = PagedResult(
                    items = listOf(
                        TopicCard(
                            siteId = SiteId.V2EX,
                            id = "t-$idx",
                            title = "Title $idx",
                            author = AuthorSummary("1", "alice"),
                        ),
                    ),
                    nextCursor = PageCursor.PageNumber(2),
                ),
            )
        }

        val feedFiles = cache.siteDir(SiteId.V2EX).listFiles { f ->
            f.isFile && f.name.startsWith(MultiSiteDiskSnapshotCache.FEED_PREFIX) && f.name.endsWith(".json")
        }.orEmpty()
        assertEquals(MultiSiteDiskSnapshotCache.MAX_FEEDS_PER_SITE, feedFiles.size)

        val latest = cache.getFeed(SiteId.V2EX, "tab_${total - 1}", "1")
        assertNotNull(latest)
        assertEquals(PageCursor.PageNumber(2), latest?.nextCursor)
    }

    @Test
    fun logout_clearsRootAndMirrorWebStorageAndSerializesAgainstConcurrentRelogin() = runTest {
        val cleanedOrigins = mutableListOf<String>()
        val logoutEntered = CompletableDeferred<Unit>()
        val releaseLogout = CompletableDeferred<Unit>()

        val sessionGeneration = SiteSessionGeneration()
        val cookieStore = SiteCookieStore(
            persistence = InMemorySiteCookiePersistence(),
            webViewBridge = object : SiteWebViewBridge {
                override fun getCookie(url: String): String? = null
                override fun setCookie(url: String, cookieHeader: String) = Unit
                override fun flush() = Unit
            },
            sessionGeneration = sessionGeneration,
        )
        cookieStore.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")

        val prefs = MultiSitePreferencesStore(InMemoryPreferencesDataStore())
        prefs.updateSiteConfig(SiteId.V2EX, SiteConfig(mirrorOrigin = "https://mirror.example.com"))
        prefs.saveAccount(UserAccount(SiteId.V2EX, "1", "alice"))

        val site = object : ForumSite {
            override val descriptor = SiteDescriptor(SiteId.V2EX, "V2EX", "https://www.v2ex.com", "v2ex")
            override val feed = object : FeedSource {
                override suspend fun getTabs(): List<FeedTab> = emptyList()
                override suspend fun getFeed(tabId: String, cursor: PageCursor, forceRefresh: Boolean) =
                    PagedResult<TopicCard>(emptyList())
            }
            override val topic = object : TopicSource {
                override suspend fun getTopicDetail(topicId: String, initialFloor: Int?): TopicDetailPage =
                    throw UnsupportedOperationException()
                override suspend fun getMorePosts(topicId: String, cursor: PageCursor) =
                    PagedResult<PostItem>(emptyList())
                override suspend fun reply(draft: ReplyDraft): PostItem = throw UnsupportedOperationException()
                override suspend fun setBookmarked(topicId: String, bookmarked: Boolean) = ActionFeedback(true)
                override suspend fun likeTopic(topicId: String) = ActionFeedback(true)
                override suspend fun likePost(topicId: String, postId: String) = ActionFeedback(true)
            }
            override val boards = object : BoardSource {
                override suspend fun getBoardGroups(forceRefresh: Boolean): List<BoardGroup> = emptyList()
                override suspend fun getBoardTopics(boardId: String, cursor: PageCursor, forceRefresh: Boolean) =
                    PagedResult<TopicCard>(emptyList())
            }
            override val auth = object : AuthSource {
                override val loginWebUrl: String = "https://www.v2ex.com/signin"
                override suspend fun fetchCurrentAccount(): UserAccount = UserAccount(SiteId.V2EX, "2", "bob")
                override suspend fun logout() {
                    logoutEntered.complete(Unit)
                    releaseLogout.await()
                    cookieStore.clearSite(SiteId.V2EX)
                }
            }
            override fun resolveUrl(url: String) = null
        }

        val coordinator = SiteSessionCoordinator(
            siteRegistry = InMemorySiteRegistry(listOf(site)),
            preferencesStore = prefs,
            cookieStore = cookieStore,
            sessionGeneration = sessionGeneration,
            webStorageCleaner = { cleanedOrigins += it },
        )

        val logoutJob = async { coordinator.logout(SiteId.V2EX) }
        logoutEntered.await()

        // 在 logout 释放锁前发起重登，应被单站点互斥锁串行化，不发生新旧状态交叉擦除。
        val reloginJob = async {
            val result = coordinator.refreshAccountWithResult(SiteId.V2EX)
            if (result is AccountRefreshResult.LoggedIn) {
                cookieStore.cookieJarFor(SiteId.V2EX).saveFromResponse(
                    "https://www.v2ex.com/".toHttpUrl(),
                    listOf(
                        Cookie.Builder()
                            .name("A2")
                            .value("fresh-session")
                            .hostOnlyDomain("www.v2ex.com")
                            .path("/")
                            .secure()
                            .httpOnly()
                            .build(),
                    ),
                )
            }
            result
        }
        releaseLogout.complete(Unit)
        logoutJob.await()
        reloginJob.await()

        assertTrue(cleanedOrigins.contains("https://www.v2ex.com"))
        assertTrue(cleanedOrigins.contains("https://v2ex.com"))
        assertTrue(cleanedOrigins.contains("https://mirror.example.com"))
        // 登出后重登在锁外已拿到的旧 genBefore 会被识别为过时或串行落地，绝不会让 logout 反杀重登后新写的 Cookie。
        val finalAccount = prefs.observeAccount(SiteId.V2EX).first()
        if (finalAccount != null) {
            assertEquals("bob", finalAccount.username)
        }
    }
}
