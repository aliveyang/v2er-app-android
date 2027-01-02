package me.ghui.v2er.v4.site.v2ex

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import me.ghui.v2er.v3.core.network.v2ex.parser.FeedParser
import me.ghui.v2er.v3.core.network.v2ex.parser.TopicParser
import me.ghui.v2er.v3.core.network.v2ex.parser.UserParser
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.ChallengeDetector
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteUserAgentProvider
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2exHardeningTest {

    @Test
    fun feedParser_doesNotReportHasMoreOnLastRecentPageWithPreviousPageLink() {
        val html = """
            <div id="Wrapper">
              <div class="box">
                <div class="cell item">
                  <span class="item_title"><a href="/t/100">Only one item on last page</a></span>
                  <span class="small fade"><strong><a href="/member/alice">alice</a></strong></span>
                </div>
                <div class="cell">
                  <a class="page_normal" href="/recent?p=1">1</a>
                  <span class="page_current">2</span>
                </div>
              </div>
            </div>
        """.trimIndent()

        val page = FeedParser.parseNewsPage(html, page = 2)
        assertEquals(1, page.items.size)
        assertFalse("Last page with only previous page link must not claim hasMore", page.hasMore)
    }

    @Test
    fun topicParser_scopesFavoriteLinkToTopicButtonsAndExtractsOnceOnLockedTopic() {
        val html = """
            <div id="Wrapper"><div id="Main"><div class="box">
              <div class="header"><h1>Locked Topic</h1></div>
              <div class="cell">
                <div class="topic_content">
                  <p>Malicious body link: <a href="https://evil.example/unfavorite/topic/123?once=fake">click</a></p>
                </div>
              </div>
              <div class="topic_buttons">
                <a href="/favorite/topic/123?once=98765" class="tb">加入收藏</a>
              </div>
            </div></div></div>
        """.trimIndent()

        val parsed = TopicParser.parseTopicPage(html, fallbackTopicId = "123", requestedPage = 1)
        assertFalse("Body link must not spoof isStarred", parsed.actionState.isStarred)
        assertEquals("98765", parsed.actionState.once)
        assertEquals("/favorite/topic/123?once=98765", parsed.actionState.starUrl)
    }

    @Test
    fun userParser_extractsMemberNoTaglineWebsiteLocationAndJoinedTime() {
        val html = """
            <div id="Wrapper"><div id="Main"><div class="box">
              <div class="cell">
                <table><tr>
                  <td valign="top">
                    <h1>livid</h1>
                    <span class="bigger">Way to Explore</span>
                    <span class="gray">V2EX 第 1 号会员，加入于 2010-04-25 18:09:42 +08:00</span>
                    <strong class="online">ONLINE</strong>
                  </td>
                </tr></table>
              </div>
              <div class="widgets">
                <a class="social_label" href="https://www.v2ex.com">Website</a>
                <a class="social_label" href="https://www.google.com/maps?q=Tokyo">Tokyo</a>
              </div>
            </div></div></div>
        """.trimIndent()

        val profile = UserParser.parseUserProfile(html, fallbackUsername = "livid")
        assertEquals("1", profile.userId)
        assertEquals("Way to Explore", profile.tagline)
        assertEquals("https://www.v2ex.com", profile.website)
        assertEquals("Tokyo", profile.location)
        assertTrue(profile.createdEpochSeconds > 0L)
    }

    @Test
    fun v2exForumSite_invalidatesStaleOnceAcrossTopicsAfterWrite() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            fun topicHtml(id: String, once: String, starred: Boolean = false): String {
                val favHref = if (starred) "/unfavorite/topic/$id?once=$once" else "/favorite/topic/$id?once=$once"
                return """
                    <div id="Wrapper"><div id="Main"><div class="box">
                      <div class="header"><h1>Topic $id</h1><small class="gray"><a href="/member/op">op</a></small></div>
                      <div class="cell"><div class="topic_content">body $id</div></div>
                      <div class="topic_buttons"><a href="$favHref" class="tb">收藏</a></div>
                      <form><input type="hidden" name="once" value="$once" /></form>
                    </div></div></div>
                """.trimIndent()
            }

            // 1. 打开话题 A 和 B，均拿到 once-1
            server.enqueue(MockResponse().setResponseCode(200).setBody(topicHtml("1", "once-1")))
            server.enqueue(MockResponse().setResponseCode(200).setBody(topicHtml("2", "once-1")))
            // 2. 收藏话题 A 消费 once-1（响应不含新 once，模拟服务端未返回新 once 场景）
            server.enqueue(MockResponse().setResponseCode(200).setBody(topicHtml("1", "", starred = true)))
            // 3. 收藏话题 B 时，B 缓存的 once-1 应因跨帖消费而失效，先重新拉取 /t/2 拿 once-2，再用 once-2 收藏
            server.enqueue(MockResponse().setResponseCode(200).setBody(topicHtml("2", "once-2")))
            server.enqueue(MockResponse().setResponseCode(200).setBody(topicHtml("2", "once-3", starred = true)))

            val cookieStore = SiteCookieStore()
            val factory = SiteHttpClientFactory(cookieStore, SiteUserAgentProvider())
            val site = V2exForumSite(
                httpClientFactory = factory,
                cookieStore = cookieStore,
                challengeDetector = ChallengeDetector(),
                baseUrl = baseUrl,
            )

            site.topic.getTopicDetail("1")
            site.topic.getTopicDetail("2")
            assertTrue(site.topic.setBookmarked("1", true).success)
            assertTrue(site.topic.setBookmarked("2", true).success)

            val paths = List(5) { server.takeRequest().path.orEmpty() }
            assertEquals("/favorite/topic/1?once=once-1", paths[2])
            assertTrue("Expected topic 2 to re-fetch fresh once instead of reusing consumed once-1", paths[3].startsWith("/t/2"))
            assertEquals("/favorite/topic/2?once=once-2", paths[4])
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun v2exForumSite_concurrentReadDuringWriteDoesNotResurrectStaleOnce() = runTest {
        val server = MockWebServer()
        val writeEntered = java.util.concurrent.CountDownLatch(1)
        val allowWriteFinish = java.util.concurrent.CountDownLatch(1)
        val requestedPaths = java.util.Collections.synchronizedList(mutableListOf<String>())
        var topic2Fetches = 0

        fun topicHtml(id: String, once: String, starred: Boolean = false): String {
            val favHref = if (starred) "/unfavorite/topic/$id?once=$once" else "/favorite/topic/$id?once=$once"
            return """
                <div id="Wrapper"><div id="Main"><div class="box">
                  <div class="header"><h1>Topic $id</h1><small class="gray"><a href="/member/op">op</a></small></div>
                  <div class="cell"><div class="topic_content">body $id</div></div>
                  <div class="topic_buttons"><a href="$favHref" class="tb">收藏</a></div>
                  <form><input type="hidden" name="once" value="$once" /></form>
                </div></div></div>
            """.trimIndent()
        }

        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                requestedPaths += path
                return when {
                    path.startsWith("/t/1") -> MockResponse().setResponseCode(200).setBody(topicHtml("1", "once-1"))
                    path.startsWith("/favorite/topic/1") -> {
                        writeEntered.countDown()
                        allowWriteFinish.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        // 收藏响应不返回新 once
                        MockResponse().setResponseCode(200).setBody(topicHtml("1", "", starred = true))
                    }
                    path.startsWith("/t/2") -> {
                        topic2Fetches++
                        val once = if (topic2Fetches == 1) "once-1-stale" else "once-2-fresh"
                        MockResponse().setResponseCode(200).setBody(topicHtml("2", once))
                    }
                    path.startsWith("/favorite/topic/2") -> {
                        MockResponse().setResponseCode(200).setBody(topicHtml("2", "once-3", starred = true))
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val cookieStore = SiteCookieStore()
            val site = V2exForumSite(
                httpClientFactory = SiteHttpClientFactory(cookieStore, SiteUserAgentProvider()),
                cookieStore = cookieStore,
                challengeDetector = ChallengeDetector(),
                baseUrl = baseUrl,
            )

            site.topic.getTopicDetail("1")
            withContext(Dispatchers.Default) {
                coroutineScope {
                    val favJob = launch {
                        assertTrue(site.topic.setBookmarked("1", true).success)
                    }
                    assertTrue(writeEntered.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    // 写操作 1 在途期间并发读话题 2，返回了已过期的 once-1-stale
                    site.topic.getTopicDetail("2")
                    allowWriteFinish.countDown()
                    favJob.join()
                }
            }

            // 写操作 1 完成后，收藏话题 2 绝不能误用并发读写入的 once-1-stale，必须重拉 /t/2 拿 once-2-fresh
            assertTrue(site.topic.setBookmarked("2", true).success)
            assertTrue(
                "Expected /favorite/topic/2 to use fresh once-2-fresh, paths=$requestedPaths",
                requestedPaths.contains("/favorite/topic/2?once=once-2-fresh"),
            )
            assertFalse(
                "Must not reuse stale once from concurrent read during write, paths=$requestedPaths",
                requestedPaths.contains("/favorite/topic/2?once=once-1-stale"),
            )
        } finally {
            allowWriteFinish.countDown()
            server.shutdown()
        }
    }

    @Test
    fun v2exForumSite_stopsBoardPaginationWhenItemsAreEmpty() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    <div id="Wrapper"><div id="Main"><div class="box">
                      <div class="header"><span>主题总数</span><strong class="gray">100</strong></div>
                    </div></div></div>
                    """.trimIndent(),
                ),
            )
            val cookieStore = SiteCookieStore()
            val site = V2exForumSite(
                httpClientFactory = SiteHttpClientFactory(cookieStore, SiteUserAgentProvider()),
                cookieStore = cookieStore,
                challengeDetector = ChallengeDetector(),
                baseUrl = baseUrl,
            )
            val res = site.boards.getBoardTopics("python", PageCursor.PageNumber(2))
            assertTrue(res.items.isEmpty())
            assertNull("Empty board page must not expose nextCursor", res.nextCursor)
        } finally {
            server.shutdown()
        }
    }
}
