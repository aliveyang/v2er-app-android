package me.ghui.v2er.v4.engine.discourse

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import me.ghui.v2er.v4.core.forum.FeedTab
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.ChallengeDetector
import me.ghui.v2er.v4.core.network.SiteCookieStore
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class DiscourseHardeningTest {

    private fun testConfig(baseUrl: String) = DiscourseSiteConfig(
        siteId = SiteId.LINUX_DO,
        displayName = "LINUX DO",
        baseUrl = baseUrl.trimEnd('/'),
        defaultTabs = listOf(FeedTab("latest", "最新")),
    )

    @Test
    fun linkResolver_rejectsPathTraversalSegments() {
        assertNull(DiscourseLinkResolver.resolve("https://linux.do/c/%2E%2E", SiteId.LINUX_DO, "https://linux.do"))
        assertNull(DiscourseLinkResolver.resolve("https://linux.do/u/%2E%2E", SiteId.LINUX_DO, "https://linux.do"))
        assertNull(DiscourseLinkResolver.resolve("https://linux.do/u/.", SiteId.LINUX_DO, "https://linux.do"))
        assertNotNull(DiscourseLinkResolver.resolve("https://linux.do/u/alice", SiteId.LINUX_DO, "https://linux.do"))
    }

    @Test
    fun feed_rejectsCrossOriginCursorAndPathTraversalTabId() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val site = DiscourseForumSite(
                config = testConfig(baseUrl),
                http = DiscourseHttpClient(SiteId.LINUX_DO, baseUrl, OkHttpClient(), ChallengeDetector()),
                cookieStore = SiteCookieStore(),
            )

            try {
                site.feed.getFeed("latest", PageCursor.Token("https://evil.com/admin/users?page=2"))
                fail("Expected cross-origin cursor to be rejected")
            } catch (e: ForumError.NetworkFailure) {
                assertTrue(e.message.orEmpty().contains("跨站"))
            }

            try {
                site.feed.getFeed("../admin", PageCursor.Initial)
                fail("Expected path traversal tabId to be rejected")
            } catch (e: ForumError.NetworkFailure) {
                assertTrue(e.message.orEmpty().contains("非法"))
            }

            try {
                site.feed.getFeed("latest", PageCursor.Token("/latest/%2e%2e/admin"))
                fail("Expected encoded path traversal cursor to be rejected")
            } catch (e: ForumError.NetworkFailure) {
                assertTrue(e.message.orEmpty().contains("非法"))
            }

            try {
                site.members.getMemberProfile("..")
                fail("Expected path traversal username to be rejected")
            } catch (e: ForumError.NetworkFailure) {
                assertTrue(e.message.orEmpty().contains("非法"))
            }
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun getTopicDetail_ignoresNonPositiveInitialFloorAndCapsPostIdChunkSize() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "id": 100,
                      "title": "Test",
                      "posts_count": 5,
                      "post_stream": {
                        "posts": [{"id": 1, "post_number": 1, "username": "op", "cooked": "<p>OP</p>"}],
                        "stream": [1, 2, 3, 4, 5]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "post_stream": {
                        "posts": [
                          {"id": 2, "post_number": 2, "username": "u2", "cooked": "<p>2</p>"},
                          {"id": 3, "post_number": 3, "username": "u3", "cooked": "<p>3</p>"}
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            val baseUrl = server.url("/").toString().trimEnd('/')
            val config = testConfig(baseUrl).copy(postsPerChunk = 2)
            val site = DiscourseForumSite(
                config = config,
                http = DiscourseHttpClient(SiteId.LINUX_DO, baseUrl, OkHttpClient(), ChallengeDetector()),
                cookieStore = SiteCookieStore(),
            )
            site.topic.getTopicDetail("100", initialFloor = 0)
            assertEquals("/t/100.json", server.takeRequest().path)

            // 传入超长 PostIds 列表时，必须截断为 postsPerChunk=2，避免 414/422。
            val res = site.topic.getMorePosts("100", PageCursor.PostIds(listOf("2", "3", "4", "5")))
            val morePath = server.takeRequest().path.orEmpty()
            assertTrue(morePath.contains("post_ids%5B%5D=2"))
            assertTrue(morePath.contains("post_ids%5B%5D=3"))
            assertTrue(!morePath.contains("post_ids%5B%5D=4"))
            assertEquals(PageCursor.PostIds(listOf("4", "5")), res.nextCursor)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun bookmarks_fallsBackToCurrentSessionWhenExternalCachedUsernameIsStale() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"errors":["not logged in"]}"""))
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"current_user":{"id":2,"username":"new_user"}}""",
                ),
            )
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"user_bookmark_list":{"bookmarks":[{"topic_id":42,"title":"Saved"}]}}""",
                ),
            )
            val baseUrl = server.url("/").toString().trimEnd('/')
            val site = DiscourseForumSite(
                config = testConfig(baseUrl),
                http = DiscourseHttpClient(SiteId.LINUX_DO, baseUrl, OkHttpClient(), ChallengeDetector()),
                cookieStore = SiteCookieStore(),
                cachedUsernameProvider = { "stale_user" },
            )

            try {
                site.bookmarks.getBookmarkedTopics(PageCursor.Initial)
                fail("Expected AuthRequired on stale_user 401")
            } catch (_: ForumError.AuthRequired) {
                // expected
            }

            // 第二次调用应跳过已失效的 external cachedUsernameProvider，走 /session/current.json 拉取 new_user。
            val result = site.bookmarks.getBookmarkedTopics(PageCursor.Initial)
            assertEquals(1, result.items.size)
            assertEquals("42", result.items.first().id)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun httpClient_cancelsInFlightCallWhenCoroutineIsCancelled() = runTest {
        val server = MockWebServer()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                entered.countDown()
                release.await(10, TimeUnit.SECONDS)
                return MockResponse().setResponseCode(200).setBody("{}")
            }
        }
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val client = DiscourseHttpClient(SiteId.LINUX_DO, baseUrl, OkHttpClient(), ChallengeDetector())
            val job = async(Dispatchers.IO) { client.get("/latest.json") }
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
        } finally {
            release.countDown()
            server.shutdown()
        }
    }
}
