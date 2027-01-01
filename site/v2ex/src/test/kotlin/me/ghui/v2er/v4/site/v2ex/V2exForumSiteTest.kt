package me.ghui.v2er.v4.site.v2ex

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import me.ghui.v2er.v4.core.forum.AuthMethod
import me.ghui.v2er.v4.core.forum.ContentBlock
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.InlineSpan
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.ReplyDraft
import me.ghui.v2er.v4.core.forum.ReplyPaginationMode
import me.ghui.v2er.v4.core.forum.ResolvedSiteLink
import me.ghui.v2er.v4.core.forum.SearchQuery
import me.ghui.v2er.v4.core.forum.SearchSort
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.InMemorySiteCookiePersistence
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteTrafficGate
import me.ghui.v2er.v4.core.network.SiteUserAgentProvider
import me.ghui.v2er.v4.core.network.SiteWebViewBridge
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class V2exForumSiteTest {

    // ---------------------------------------------------------------------
    // Config & capabilities
    // ---------------------------------------------------------------------

    @Test
    fun descriptor_declaresV2exIdentityAndCapabilities() {
        val descriptor = V2exSiteConfig.descriptor
        assertEquals(SiteId.V2EX, descriptor.id)
        assertEquals("V2EX", descriptor.displayName)
        assertEquals("https://www.v2ex.com", descriptor.baseUrl)
        assertEquals("v2ex-html", descriptor.engineType)
        assertEquals(0xFF333344L, descriptor.accentColorHex)

        val capabilities = descriptor.capabilities
        assertTrue(capabilities.supportsAppendix)
        assertFalse(capabilities.supportsTags)
        assertFalse(capabilities.supportsReactions)
        assertTrue(capabilities.supportsQuoteReply)
        assertFalse(capabilities.supportsFloorJump)
        assertFalse(capabilities.supportsCreateTopic)
        assertTrue(capabilities.supportsSearch)
        assertTrue(capabilities.supportsNotifications)
        assertTrue(capabilities.supportsBookmark)
        assertTrue(capabilities.supportsLike)
        assertTrue(capabilities.requiresChallengeBridge)
        assertEquals(ReplyPaginationMode.PAGE_NUMBER, capabilities.replyPaginationMode)
        assertEquals(setOf(AuthMethod.WEBVIEW_LOGIN), capabilities.authMethods)
    }

    @Test
    fun feedTabs_exposeV2exTabsAndMembersRequiresAuth() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            val tabs = site.feed.getTabs()
            assertEquals(
                listOf(
                    "all", "tech", "creative", "play", "apple", "jobs",
                    "deals", "city", "qna", "hot", "recent", "members",
                ),
                tabs.map { it.id },
            )
            assertEquals(
                listOf(
                    "全部", "技术", "创意", "好玩", "Apple", "酷工作",
                    "交易", "城市", "问与答", "最热", "最新", "关注",
                ),
                tabs.map { it.title },
            )
            assertTrue(tabs.last().requiresAuth)
            assertFalse(tabs.first().requiresAuth)
        } finally {
            server.shutdown()
        }
    }

    // ---------------------------------------------------------------------
    // Feed
    // ---------------------------------------------------------------------

    @Test
    fun feed_parsesHomeAndRecentPagesWithPageNumberCursor() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(feedHtml("100", "Topic One", hasNextPage = true)))
            val first = site.feed.getFeed("all", PageCursor.Initial)
            assertEquals("/?tab=all", server.takeRequest().path)

            val card = first.items.single()
            assertEquals(SiteId.V2EX, card.siteId)
            assertEquals("100", card.id)
            assertEquals("Topic One", card.title)
            assertEquals("alice", card.author.username)
            assertEquals("tech", card.board?.id)
            assertEquals("技术", card.board?.name)
            assertEquals(5, card.replyCount)
            assertEquals("2 小时前", card.lastActivityLabel)
            assertEquals("https://www.v2ex.com/t/100", card.webUrl)
            assertNull(first.nextCursor)
            assertFalse(first.hasMore)

            server.enqueue(htmlResponse(feedHtml("102", "Recent First", hasNextPage = true)))
            val recent = site.feed.getFeed("recent", PageCursor.Initial)
            assertEquals("/recent?p=1", server.takeRequest().path)
            assertEquals("102", recent.items.single().id)
            assertEquals(PageCursor.PageNumber(2), recent.nextCursor)
            assertTrue(recent.hasMore)

            server.enqueue(htmlResponse(feedHtml("101", "Topic Two", hasNextPage = false)))
            val second = site.feed.getFeed("recent", PageCursor.PageNumber(2))
            assertEquals("/recent?p=2", server.takeRequest().path)
            assertEquals("101", second.items.single().id)
            assertNull(second.nextCursor)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun feed_followingTabPaginatesAndNonRecentHomeTabDoesNotCallRecent() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(feedHtml("110", "All First", hasNextPage = true)))
            val all = site.feed.getFeed("all", PageCursor.PageNumber(2))
            assertEquals("/?tab=all", server.takeRequest().path)
            assertEquals("110", all.items.single().id)
            assertNull(all.nextCursor)

            server.enqueue(htmlResponse(followingHtml("120", total = 50, hasNextPage = true)))
            val following = site.feed.getFeed("members", PageCursor.Initial)
            assertEquals("/my/following?p=1", server.takeRequest().path)
            assertEquals("120", following.items.single().id)
            assertEquals(PageCursor.PageNumber(2), following.nextCursor)
        } finally {
            server.shutdown()
        }
    }

    // ---------------------------------------------------------------------
    // Topic detail & pagination
    // ---------------------------------------------------------------------

    @Test
    fun topicDetail_convertsBodyAppendicesAndRepliesIntoContentBlocks() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(defaultTopicHtml()))
            val page = site.topic.getTopicDetail("123")
            assertEquals("/t/123?p=1", server.takeRequest().path)

            val detail = page.detail
            assertEquals(SiteId.V2EX, detail.siteId)
            assertEquals("123", detail.id)
            assertEquals("Test Topic", detail.title)
            assertEquals("alice", detail.author.username)
            assertEquals("tech", detail.board?.id)
            assertEquals("技术", detail.board?.name)
            assertEquals("2025-01-02 03:04:05", detail.createdLabel)
            assertEquals(123, detail.viewCount)
            assertEquals(2, detail.replyCount)
            assertTrue(detail.blocks.any { it is ContentBlock.Paragraph })
            assertTrue(detail.blocks.any { it is ContentBlock.CodeBlock })

            assertEquals(1, detail.appendices.size)
            val appendix = detail.appendices.single()
            assertEquals(1, appendix.index)
            assertEquals("2025-01-03 10:00:00", appendix.metaLabel)
            assertTrue(appendix.blocks.any { it is ContentBlock.Paragraph })

            assertEquals(2, page.posts.items.size)
            val bob = page.posts.items[0]
            assertEquals("456", bob.id)
            assertEquals(2, bob.floor)
            assertEquals("bob", bob.author.username)
            assertFalse(bob.isOp)
            assertTrue(
                bob.blocks.any { block ->
                    block is ContentBlock.Paragraph && block.spans.any { it is InlineSpan.Code }
                },
            )
            assertEquals(3, bob.likeCount)
            val alice = page.posts.items[1]
            assertEquals("457", alice.id)
            assertEquals(3, alice.floor)
            assertTrue(alice.isOp)

            assertEquals(PageCursor.PageNumber(2), page.posts.nextCursor)
            assertTrue(page.posts.hasMore)
            assertFalse(detail.interaction.isBookmarked)
            assertEquals(2, page.totalFloors)

            server.enqueue(
                htmlResponse(
                    topicHtml(
                        currentPage = 2,
                        totalPages = 2,
                        replies = listOf(
                            ReplyFixture("458", 101, "carol", "<p>Page two reply</p>"),
                        ),
                    ),
                ),
            )
            val more = site.topic.getMorePosts("123", PageCursor.PageNumber(2))
            assertEquals("/t/123?p=2", server.takeRequest().path)
            assertEquals(101, more.items.single().floor)
            assertEquals("carol", more.items.single().author.username)
            assertNull(more.nextCursor)

            server.enqueue(
                htmlResponse(
                    topicHtml(
                        currentPage = 2,
                        totalPages = 3,
                        lastNormalPage = 3,
                        replies = listOf(
                            ReplyFixture("459", 102, "dave", "<p>Not the last page</p>"),
                        ),
                    ),
                ),
            )
            val nonFinal = site.topic.getMorePosts("123", PageCursor.PageNumber(2))
            assertEquals("/t/123?p=2", server.takeRequest().path)
            assertEquals(PageCursor.PageNumber(3), nonFinal.nextCursor)
        } finally {
            server.shutdown()
        }
    }

    // ---------------------------------------------------------------------
    // Writes & internal once cache
    // ---------------------------------------------------------------------

    @Test
    fun writes_reuseCachedOnceForStarUnstarThankAndReply() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(defaultTopicHtml(once = "once-abc")))
            site.topic.getTopicDetail("123")
            assertEquals("/t/123?p=1", server.takeRequest().path)

            server.enqueue(
                htmlResponse(
                    defaultTopicHtml(
                        once = "once-abc",
                        favoriteHref = "/unfavorite/topic/123?t=abc",
                    ),
                ),
            )
            val starFeedback = site.topic.setBookmarked("123", true)
            val starRequest = server.takeRequest()
            assertTrue(starFeedback.success)
            assertEquals("GET", starRequest.method)
            assertEquals("/favorite/topic/123?once=once-abc", starRequest.path)

            server.enqueue(htmlResponse(defaultTopicHtml(once = "once-abc")))
            val unstarFeedback = site.topic.setBookmarked("123", false)
            val unstarRequest = server.takeRequest()
            assertTrue(unstarFeedback.success)
            assertEquals("/unfavorite/topic/123?once=once-abc", unstarRequest.path)

            server.enqueue(jsonResponse("""{"success": true}"""))
            server.enqueue(jsonResponse("""{"balance": "100"}"""))
            val thankFeedback = site.topic.likeTopic("123")
            val thankRequest = server.takeRequest()
            assertTrue(thankFeedback.success)
            assertEquals("POST", thankRequest.method)
            assertEquals("/thank/topic/123?once=once-abc", thankRequest.path)
            val moneyRequest = server.takeRequest()
            assertEquals("POST", moneyRequest.method)
            assertEquals("/ajax/money", moneyRequest.path)

            // Thank success without a refreshed `once` clears the cached token; reply re-fetches it.
            server.enqueue(htmlResponse(defaultTopicHtml(once = "once-abc")))
            server.enqueue(
                htmlResponse(
                    topicHtml(
                        once = "once-abc",
                        replies = listOf(
                            ReplyFixture("456", 2, "bob", "<p>old</p>"),
                            ReplyFixture("457", 3, "alice", "<p>Hello reply</p>"),
                        ),
                    ),
                ),
            )
            val posted = site.topic.reply(ReplyDraft(topicId = "123", content = "Hello reply"))
            assertEquals("/t/123?p=1", server.takeRequest().path)
            val replyRequest = server.takeRequest()
            assertEquals("POST", replyRequest.method)
            assertEquals("/t/123", replyRequest.path)
            val body = replyRequest.body.readUtf8()
            assertTrue(body.contains("once=once-abc"))
            assertTrue(body.contains("content=Hello+reply") || body.contains("content=Hello%20reply"))
            assertEquals(3, posted.floor)
            assertEquals("alice", posted.author.username)
            assertTrue(posted.isOp)
            assertTrue(posted.blocks.isNotEmpty())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun writes_thankSuccessStoresRefreshedOnceAndPreservesFlags() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                htmlResponse(
                    defaultTopicHtml(
                        once = "once-old",
                        favoriteHref = "/unfavorite/topic/123?t=abc",
                    ),
                ),
            )
            site.topic.getTopicDetail("123")
            server.takeRequest()

            server.enqueue(jsonResponse("""{"success":true,"once":"once-new"}"""))
            server.enqueue(jsonResponse("""{"balance":"100"}"""))
            assertTrue(site.topic.likeTopic("123").success)
            assertEquals("/thank/topic/123?once=once-old", server.takeRequest().path)
            assertEquals("/ajax/money", server.takeRequest().path)

            // The refreshed token is reused without a topic re-fetch.
            server.enqueue(
                htmlResponse(
                    topicHtml(
                        once = "once-new",
                        favoriteHref = "/unfavorite/topic/123?t=abc",
                        replies = listOf(ReplyFixture("456", 2, "bob", "<p>new</p>")),
                    ),
                ),
            )
            val posted = site.topic.reply(ReplyDraft(topicId = "123", content = "new"))
            val replyRequest = server.takeRequest()
            assertEquals("POST", replyRequest.method)
            assertEquals("/t/123", replyRequest.path)
            assertTrue(replyRequest.body.readUtf8().contains("once=once-new"))
            assertEquals(2, posted.floor)

            // Thank success without a new token clears `once` but keeps the starred flag.
            server.enqueue(jsonResponse("""{"success":true}"""))
            server.enqueue(jsonResponse("""{"balance":"99"}"""))
            assertTrue(site.topic.likePost("123", "456").success)
            server.takeRequest()
            server.takeRequest()
            server.enqueue(
                htmlResponse(
                    defaultTopicHtml(
                        once = "once-after-refetch",
                        favoriteHref = "/unfavorite/topic/123?t=abc",
                    ),
                ),
            )
            server.enqueue(
                htmlResponse(
                    defaultTopicHtml(
                        once = "once-after-refetch",
                        favoriteHref = "/unfavorite/topic/123?t=abc",
                    ),
                ),
            )
            assertTrue(site.topic.setBookmarked("123", true).success)
            assertEquals("/t/123?p=1", server.takeRequest().path)
            val starRequest = server.takeRequest()
            assertEquals("/favorite/topic/123?once=once-after-refetch", starRequest.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun writes_retryOnceAfter403ByRefreshingActionState() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(defaultTopicHtml(once = "once-old")))
            site.topic.getTopicDetail("123")
            server.takeRequest()

            server.enqueue(MockResponse().setResponseCode(403).setBody("Forbidden"))
            server.enqueue(htmlResponse(defaultTopicHtml(once = "once-fresh")))
            server.enqueue(
                htmlResponse(
                    topicHtml(
                        once = "once-fresh",
                        replies = listOf(ReplyFixture("900", 2, "bob", "<p>retried</p>")),
                    ),
                ),
            )
            val posted = site.topic.reply(ReplyDraft(topicId = "123", content = "retried"))
            assertEquals(2, posted.floor)
            val failedWrite = server.takeRequest()
            assertEquals("POST", failedWrite.method)
            assertEquals("/t/123", failedWrite.path)
            assertEquals("/t/123?p=1", server.takeRequest().path)
            val retriedWrite = server.takeRequest()
            assertEquals("POST", retriedWrite.method)
            assertTrue(retriedWrite.body.readUtf8().contains("once=once-fresh"))

            server.enqueue(htmlResponse(defaultTopicHtml(topicId = "124", once = "once-old-2")))
            server.enqueue(MockResponse().setResponseCode(403).setBody("Forbidden"))
            server.enqueue(htmlResponse(defaultTopicHtml(topicId = "124", once = "once-fresh-2")))
            server.enqueue(jsonResponse("""{"success":true,"once":"once-latest"}"""))
            server.enqueue(jsonResponse("""{"balance":"1"}"""))
            val feedback = site.topic.likeTopic("124")
            assertTrue(feedback.success)
            assertEquals("/t/124?p=1", server.takeRequest().path)
            assertEquals("/thank/topic/124?once=once-old-2", server.takeRequest().path)
            assertEquals("/t/124?p=1", server.takeRequest().path)
            assertEquals("/thank/topic/124?once=once-fresh-2", server.takeRequest().path)
            assertEquals("/ajax/money", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun writes_autoFetchTopicWhenOnceMissing_andMapMissingOnceToAuthRequired() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(defaultTopicHtml(topicId = "999", once = "once-999")))
            server.enqueue(jsonResponse("""{"success": true}"""))
            server.enqueue(jsonResponse("""{"balance": "99"}"""))
            val feedback = site.topic.likePost("999", "456")
            assertTrue(feedback.success)
            assertEquals("/t/999?p=1", server.takeRequest().path)
            val thankRequest = server.takeRequest()
            assertEquals("POST", thankRequest.method)
            assertEquals("/thank/reply/456?once=once-999", thankRequest.path)
            assertEquals("/ajax/money", server.takeRequest().path)

            server.enqueue(htmlResponse(defaultTopicHtml(topicId = "777", once = "")))
            var authError: ForumError.AuthRequired? = null
            try {
                site.topic.setBookmarked("777", true)
            } catch (e: ForumError.AuthRequired) {
                authError = e
            }
            assertNotNull(authError)
            assertEquals(SiteId.V2EX, authError!!.siteId)
            assertEquals("/t/777?p=1", server.takeRequest().path)

            server.enqueue(htmlResponse(defaultTopicHtml(topicId = "778", once = "")))
            var replyAuthError: ForumError.AuthRequired? = null
            try {
                site.topic.reply(ReplyDraft(topicId = "778", content = "hello"))
            } catch (e: ForumError.AuthRequired) {
                replyAuthError = e
            }
            assertNotNull(replyAuthError)
            assertEquals("/t/778?p=1", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun writes_treatSigninRedirectAsAuthRequiredAndDoNotPoisonCache() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(defaultTopicHtml(once = "topic-once")))
            site.topic.getTopicDetail("123")
            server.takeRequest()

            // Stale session: server follows redirect to /signin, whose form also carries an `once`.
            server.enqueue(htmlResponse(signinHtml(once = "login-once")))
            var starError: ForumError.AuthRequired? = null
            try {
                site.topic.setBookmarked("123", true)
            } catch (e: ForumError.AuthRequired) {
                starError = e
            }
            assertNotNull(starError)
            assertEquals("/favorite/topic/123?once=topic-once", server.takeRequest().path)

            // Cache must keep topic-once rather than the signin form's once.
            server.enqueue(jsonResponse("""{"success": true}"""))
            server.enqueue(jsonResponse("""{"balance": "1"}"""))
            site.topic.likeTopic("123")
            assertEquals("/thank/topic/123?once=topic-once", server.takeRequest().path)
            server.takeRequest()

            server.enqueue(htmlResponse(defaultTopicHtml(once = "topic-once")))
            site.topic.getTopicDetail("123")
            server.takeRequest()
            server.enqueue(htmlResponse(signinHtml(once = "login-once-2")))
            var replyError: ForumError.AuthRequired? = null
            try {
                site.topic.reply(ReplyDraft(topicId = "123", content = "hello"))
            } catch (e: ForumError.AuthRequired) {
                replyError = e
            }
            assertNotNull(replyError)
            val replyRequest = server.takeRequest()
            assertEquals("POST", replyRequest.method)
            assertEquals("/t/123", replyRequest.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun topicDetail_signinRedirectThrowsAuthRequired() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(signinHtml(once = "login-once")))
            val error = runCatching { site.topic.getTopicDetail("123") }.exceptionOrNull()
            assertTrue("expected AuthRequired, got $error", error is ForumError.AuthRequired)
            assertEquals(SiteId.V2EX, (error as ForumError.AuthRequired).siteId)
            assertEquals("/t/123?p=1", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun writes_signinRedirectInRequireActionStateThrowsWithoutCachingLoginOnce() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(signinHtml(once = "login-once")))
            val error = runCatching { site.topic.likeTopic("555") }.exceptionOrNull()
            assertTrue("expected AuthRequired, got $error", error is ForumError.AuthRequired)
            assertEquals("/t/555?p=1", server.takeRequest().path)

            server.enqueue(htmlResponse(defaultTopicHtml(topicId = "555", once = "topic-once")))
            server.enqueue(jsonResponse("""{"success": true}"""))
            server.enqueue(jsonResponse("""{"balance": "2"}"""))
            assertTrue(site.topic.likeTopic("555").success)
            assertEquals("/t/555?p=1", server.takeRequest().path)
            assertEquals("/thank/topic/555?once=topic-once", server.takeRequest().path)
            assertEquals("/ajax/money", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun reply_withReplyToFloorPrependsAuthorAndFloor_unlessContentStartsWithAt() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(defaultTopicHtml(once = "once-abc")))
            site.topic.getTopicDetail("123")
            server.takeRequest()

            server.enqueue(
                htmlResponse(
                    topicHtml(
                        once = "once-abc",
                        replies = listOf(
                            ReplyFixture("456", 2, "bob", "<p>old</p>"),
                            ReplyFixture("458", 4, "carol", "<p>quoted</p>"),
                        ),
                    ),
                ),
            )
            val posted = site.topic.reply(
                ReplyDraft(topicId = "123", content = "Hello quote", replyToFloor = 2),
            )
            val quotedBody = server.takeRequest().body.readUtf8()
            assertEquals("@bob #2 Hello quote", decodeFormContent(quotedBody))
            assertEquals("carol", posted.author.username)

            server.enqueue(
                htmlResponse(
                    topicHtml(
                        once = "once-abc",
                        replies = listOf(ReplyFixture("459", 5, "dave", "<p>unknown floor</p>")),
                    ),
                ),
            )
            site.topic.reply(
                ReplyDraft(topicId = "123", content = "Hi", replyToFloor = 99),
            )
            assertEquals("#99 Hi", decodeFormContent(server.takeRequest().body.readUtf8()))

            server.enqueue(
                htmlResponse(
                    topicHtml(
                        once = "once-abc",
                        replies = listOf(ReplyFixture("460", 6, "erin", "<p>at prefix</p>")),
                    ),
                ),
            )
            site.topic.reply(
                ReplyDraft(topicId = "123", content = "@dave hello", replyToFloor = 5),
            )
            assertEquals("@dave hello", decodeFormContent(server.takeRequest().body.readUtf8()))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun writes_failedThankMessageDoesNotLeakRawHtmlOrOnce() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(defaultTopicHtml(once = "topic-once")))
            site.topic.getTopicDetail("123")
            server.takeRequest()

            server.enqueue(
                htmlResponse("<html><body>error <input name=once value=topic-once></body></html>"),
            )
            server.enqueue(jsonResponse("""{}"""))
            val feedback = site.topic.likeTopic("123")
            assertFalse(feedback.success)
            assertEquals("操作失败", feedback.message)
            assertFalse(feedback.message.contains("once"))
        } finally {
            server.shutdown()
        }
    }

    // ---------------------------------------------------------------------
    // Boards
    // ---------------------------------------------------------------------

    @Test
    fun boards_parseNodeGroupsAndNodeTopics() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(nodeNavHtml()))
            val groups = site.boards.getBoardGroups()
            assertEquals("/planes", server.takeRequest().path)
            val group = groups.single()
            assertEquals("技术", group.title)
            assertEquals(listOf("tech", "python"), group.boards.map { it.id })
            assertEquals(listOf("技术", "Python"), group.boards.map { it.name })

            server.enqueue(htmlResponse(nodeTopicsHtml("tech", hasNextPage = true)))
            val result = site.boards.getBoardTopics("tech", PageCursor.Initial)
            assertEquals("/go/tech?p=1", server.takeRequest().path)
            val card = result.items.single()
            assertEquals("200", card.id)
            assertEquals("Node Topic", card.title)
            assertEquals("tech", card.board?.id)
            assertEquals(3, card.replyCount)
            assertEquals(PageCursor.PageNumber(2), result.nextCursor)
            assertEquals(42, result.totalCount)
        } finally {
            server.shutdown()
        }
    }

    // ---------------------------------------------------------------------
    // Search
    // ---------------------------------------------------------------------

    @Test
    fun search_mapsQuerySortAndPageCursor() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "total": 25,
                      "hits": [
                        {
                          "_source": {
                            "id": "100",
                            "title": "Kotlin on V2EX",
                            "content": "snippet",
                            "node": "tech",
                            "replies": 7,
                            "created": "2025-01-02T03:04:05Z",
                            "member": "alice"
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            val result = site.search.search(
                SearchQuery(keyword = "kotlin", sort = SearchSort.LATEST),
                PageCursor.PageNumber(2),
            )
            assertEquals("/api/search?q=kotlin&from=10&sort=created", server.takeRequest().path)
            val card = result.items.single()
            assertEquals("100", card.id)
            assertEquals("Kotlin on V2EX", card.title)
            assertEquals("alice", card.author.username)
            assertEquals("tech", card.board?.id)
            assertEquals(7, card.replyCount)
            assertEquals("snippet", card.excerpt)
            assertEquals(PageCursor.PageNumber(3), result.nextCursor)
            assertEquals(25, result.totalCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun search_decodesNumericJsonIdAndNode_andIsolatesThirdPartyErrors() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val gate = me.ghui.v2er.v4.core.network.SiteTrafficGate()
            val site = newSite(server, trafficGate = gate)
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "total": 1,
                      "hits": [
                        {
                          "_source": {
                            "id": 987654,
                            "title": "Numeric SoV2ex",
                            "content": "body",
                            "node": 300,
                            "replies": 2,
                            "created": "2025-01-02T03:04:05Z",
                            "member": "bob"
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            val result = site.search.search(SearchQuery(keyword = "num"), PageCursor.Initial)
            val card = result.items.single()
            assertEquals("987654", card.id)
            assertNull(card.board)

            // 第三方 SoV2ex 返回 429 时不得把整个 V2EX 站点锁进冷却。
            server.enqueue(MockResponse().setResponseCode(429).setBody("too many requests"))
            val failure = runCatching {
                site.search.search(SearchQuery(keyword = "rate"), PageCursor.Initial)
            }.exceptionOrNull()
            assertTrue(failure is ForumError.NetworkFailure)
            assertEquals(0L, gate.remainingCooldownSeconds(SiteId.V2EX))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun topic_containingSigninSnippetInBodyIsNotRejectedAsLogin_andRejectsTraversalId() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                htmlResponse(
                    topicHtml(
                        topicId = "555",
                        replies = listOf(
                            ReplyFixture(
                                id = "901",
                                floor = 1,
                                author = "bob",
                                contentHtml = "<pre>&lt;form action=\"/signin\"&gt;&lt;/form&gt;</pre><p>action=\"/signin\"</p>",
                            ),
                        ),
                    ),
                ),
            )
            val page = site.topic.getTopicDetail("555")
            assertEquals("555", page.detail.id)

            val traversalError = runCatching {
                site.topic.getTopicDetail("../unfavorite/topic/1")
            }.exceptionOrNull()
            assertTrue(traversalError is ForumError.NetworkFailure)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    // ---------------------------------------------------------------------
    // Member & notifications
    // ---------------------------------------------------------------------

    @Test
    fun member_mapsUserProfileAndRecentTopics() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(userProfileHtml()))
            val profile = site.members.getMemberProfile("alice")
            assertEquals("/member/alice", server.takeRequest().path)
            assertEquals(SiteId.V2EX, profile.siteId)
            assertEquals("alice", profile.author.username)
            assertEquals("Hello bio", profile.bio)
            assertEquals(1, profile.recentTopics.size)
            assertEquals("300", profile.recentTopics.single().id)
            assertEquals("Alice Topic", profile.recentTopics.single().title)
            assertTrue(profile.webUrl.endsWith("/member/alice"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun notifications_mapItemsAndResetUnreadCountWithoutImmediateHomeFetch() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(notificationsHtml()))
            val page = site.notifications.getNotifications(PageCursor.Initial)
            assertEquals("/notifications?p=1", server.takeRequest().path)
            val item = page.items.single()
            assertEquals("99", item.id)
            assertEquals("回复了你的主题", item.title)
            assertEquals("Nice post", item.excerpt)
            assertEquals("bob", item.actorName)
            assertEquals("100", item.targetTopicId)
            assertEquals(7, item.targetFloor)
            assertNull(page.nextCursor)

            // 打开通知页后未读计数已置 0 且刷新冷却时间戳，不再立即抓取首页。
            assertEquals(0, site.notifications.getUnreadCount())
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun unreadCount_piggybacksOnFeedAndReusesCacheWithinCooldown() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(feedHtml("100", "Topic One", hasNextPage = false)))
            site.feed.getFeed("all", PageCursor.Initial)
            assertEquals(1, server.requestCount)
            assertEquals("/?tab=all", server.takeRequest().path)

            assertEquals(3, site.notifications.getUnreadCount())
            assertEquals(1, server.requestCount)

            assertEquals(3, site.notifications.getUnreadCount())
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun rateLimit429_recordsCooldownAndBlocksSubsequentReads() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val gate = SiteTrafficGate()
            val site = newSite(server, trafficGate = gate)
            server.enqueue(MockResponse().setResponseCode(429).setBody("slow down"))

            val first = runCatching {
                site.feed.getFeed("all", PageCursor.Initial)
            }.exceptionOrNull()
            assertTrue("expected RateLimited, got $first", first is ForumError.RateLimited)
            assertTrue((first as ForumError.RateLimited).retryAfterSeconds!! > 0L)
            assertEquals(SiteId.V2EX, first.siteId)
            assertTrue(gate.remainingCooldownSeconds(SiteId.V2EX) > 0L)
            assertEquals("/?tab=all", server.takeRequest().path)

            val second = runCatching {
                site.feed.getFeed("all", PageCursor.Initial)
            }.exceptionOrNull()
            assertTrue("expected cooldown RateLimited, got $second", second is ForumError.RateLimited)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun rateLimit503_recordsCooldownWithRetryAfterHeader() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val gate = SiteTrafficGate()
            val site = newSite(server, trafficGate = gate)
            server.enqueue(
                MockResponse()
                    .setResponseCode(503)
                    .setHeader("Retry-After", "17")
                    .setBody("service unavailable"),
            )

            val error = runCatching {
                site.feed.getFeed("all", PageCursor.Initial)
            }.exceptionOrNull()
            assertTrue("expected RateLimited, got $error", error is ForumError.RateLimited)
            assertEquals(17L, (error as ForumError.RateLimited).retryAfterSeconds)
            assertTrue(gate.remainingCooldownSeconds(SiteId.V2EX) > 0L)
            assertEquals("/?tab=all", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun resolveUrl_andMemberApiRejectPathTraversalSegments() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            assertNull(site.resolveUrl("https://www.v2ex.com/go/%2E%2E"))
            assertNull(site.resolveUrl("https://www.v2ex.com/member/a%5Cb"))
            assertNull(site.resolveUrl("https://www.v2ex.com/member/a%2Fb"))

            val error = runCatching { site.members.getMemberProfile("../etc") }.exceptionOrNull()
            assertNotNull(error)
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun search_soV2exUsesPublicClientAndNeverCarriesOrStoresV2exCookies() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val fakeBridge = FakeWebViewCookieBridge(initialHeader = "A2=session-cookie")
            val store = SiteCookieStore(
                persistence = InMemorySiteCookiePersistence(),
                webViewBridge = fakeBridge,
            )
            store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
            store.syncFromWebView(SiteId.V2EX, "https://www.v2ex.com/")
            val cookieBefore = store.getCookieHeader(SiteId.V2EX, "https://www.v2ex.com/")
            assertNotNull(cookieBefore)

            val factory = SiteHttpClientFactory(store, SiteUserAgentProvider())
            val site = V2exForumSite(
                httpClientFactory = factory,
                cookieStore = store,
                baseUrl = "https://www.v2ex.com",
                soV2exEndpointUrl = server.url("/api/search").toString(),
            )

            val soService = V2exForumSite::class.java
                .getDeclaredField("soV2exService")
                .apply { isAccessible = true }
                .get(site)
            val soClient = soService.javaClass
                .getDeclaredField("client")
                .apply { isAccessible = true }
                .get(soService) as OkHttpClient
            val siteClient = V2exForumSite::class.java
                .getDeclaredField("client")
                .apply { isAccessible = true }
                .get(site) as OkHttpClient
            assertSame(factory.publicClient, soClient)
            assertNotSame(siteClient, soClient)
            assertSame(CookieJar.NO_COOKIES, soClient.cookieJar)

            server.enqueue(
                jsonResponse(
                    """
                    {
                      "total": 1,
                      "hits": [
                        {
                          "_source": {
                            "id": "100",
                            "title": "Kotlin on V2EX",
                            "content": "snippet",
                            "node": "tech",
                            "replies": 7,
                            "created": "2025-01-02T03:04:05Z",
                            "member": "alice"
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ).addHeader("Set-Cookie", "A2=leaked; Path=/; Max-Age=3600"),
            )
            val result = site.search.search(SearchQuery(keyword = "kotlin"), PageCursor.Initial)
            assertEquals(1, result.items.size)
            val request = server.takeRequest()
            assertTrue(request.path!!.startsWith("/api/search?"))
            assertNull(request.getHeader("Cookie"))
            assertEquals(cookieBefore, store.getCookieHeader(SiteId.V2EX, "https://www.v2ex.com/"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun writes_coalesceConcurrentDuplicateLikeByActionKey() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val gate = SiteTrafficGate()
            val site = newSite(server, trafficGate = gate)
            server.enqueue(
                htmlResponse(
                    defaultTopicHtml(
                        once = "once-abc",
                        favoriteHref = "/unfavorite/topic/123?t=abc",
                    ),
                ),
            )
            server.enqueue(jsonResponse("""{"success":true}"""))
            server.enqueue(jsonResponse("""{"balance":"100"}"""))

            val results = coroutineScope {
                listOf(
                    async { site.topic.likeTopic("123") },
                    async { site.topic.likeTopic("123") },
                ).awaitAll()
            }
            assertTrue(results.all { it.success })
            assertEquals(3, server.requestCount)
            assertEquals("/t/123?p=1", server.takeRequest().path)
            assertEquals("/thank/topic/123?once=once-abc", server.takeRequest().path)
            assertEquals("/ajax/money", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    // ---------------------------------------------------------------------
    // Auth & logout cache clearing
    // ---------------------------------------------------------------------

    @Test
    fun auth_fetchCurrentAccountAndLogoutClearsCachedOnce() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            val expectedLoginUrl = server.url("/").toString().trimEnd('/') + "/signin"
            assertEquals(expectedLoginUrl, site.auth.loginWebUrl)

            server.enqueue(htmlResponse(dailyHtml()))
            val account = site.auth.fetchCurrentAccount()
            assertEquals("/mission/daily", server.takeRequest().path)
            assertNotNull(account)
            assertEquals(SiteId.V2EX, account!!.siteId)
            assertEquals("alice", account.username)

            server.enqueue(htmlResponse("<html><body><div id=\"Wrapper\"><h1>Sign In</h1></div></body></html>"))
            assertNull(site.auth.fetchCurrentAccount())
            server.takeRequest()

            server.enqueue(htmlResponse(defaultTopicHtml(once = "once-old")))
            site.topic.getTopicDetail("123")
            server.takeRequest()
            site.auth.logout()

            server.enqueue(htmlResponse(defaultTopicHtml(once = "once-new")))
            server.enqueue(jsonResponse("""{"success": true}"""))
            server.enqueue(jsonResponse("""{"balance": "1"}"""))
            site.topic.likeTopic("123")
            assertEquals("/t/123?p=1", server.takeRequest().path)
            assertEquals("/thank/topic/123?once=once-new", server.takeRequest().path)
            assertEquals("/ajax/money", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun logout_clearsSiteCookies() = runTest {
        val fakeBridge = FakeWebViewCookieBridge(initialHeader = "A2=session-cookie")
        val store = SiteCookieStore(
            persistence = InMemorySiteCookiePersistence(),
            webViewBridge = fakeBridge,
        )
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        store.syncFromWebView(SiteId.V2EX, "https://www.v2ex.com/")
        val topicUrl = "https://www.v2ex.com/t/123"
        assertNotNull(store.getCookieHeader(SiteId.V2EX, topicUrl))

        // 明文 HTTP 地址既不接收也不发送 Cookie，保持 HTTPS 安全边界。
        val httpUrl = "http://www.v2ex.com/t/123".toHttpUrl()
        store.cookieJarFor(SiteId.V2EX).saveFromResponse(
            httpUrl,
            listOf(
                Cookie.Builder()
                    .name("A2")
                    .value("insecure-cookie")
                    .domain(httpUrl.host)
                    .path("/")
                    .build(),
            ),
        )
        assertNull(store.getCookieHeader(SiteId.V2EX, httpUrl.toString()))
        assertNotNull(store.getCookieHeader(SiteId.V2EX, topicUrl))

        val site = V2exForumSite(
            httpClientFactory = SiteHttpClientFactory(store, SiteUserAgentProvider()),
            cookieStore = store,
            baseUrl = "https://www.v2ex.com",
        )
        site.auth.logout()
        assertNull(store.getCookieHeader(SiteId.V2EX, topicUrl))
    }

    @Test
    fun module_registersV2exSiteAndBothHosts() {
        val store = SiteCookieStore()
        val factory = SiteHttpClientFactory(store, SiteUserAgentProvider())
        val site = V2exSiteModule.provideV2exSite(factory, store)
        assertEquals(SiteId.V2EX, site.descriptor.id)
        assertEquals("V2EX", site.descriptor.displayName)
        assertEquals(SiteId.V2EX, store.findSiteIdForHost("www.v2ex.com"))
        assertEquals(SiteId.V2EX, store.findSiteIdForHost("v2ex.com"))
    }

    // ---------------------------------------------------------------------
    // Link resolution
    // ---------------------------------------------------------------------

    @Test
    fun resolveUrl_recognizesTopicNodeAndMemberLinks() {
        val store = SiteCookieStore()
        val site = V2exForumSite(
            httpClientFactory = SiteHttpClientFactory(store, SiteUserAgentProvider()),
            cookieStore = store,
        )
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.V2EX, "123"),
            site.resolveUrl("https://www.v2ex.com/t/123"),
        )
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.V2EX, "456", floor = 7),
            site.resolveUrl("https://www.v2ex.com/t/456#reply7"),
        )
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.V2EX, "789"),
            site.resolveUrl("https://v2ex.com/t/789"),
        )
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.V2EX, "321"),
            site.resolveUrl("https://global.v2ex.co/t/321"),
        )
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.V2EX, "322"),
            site.resolveUrl("https://cn.v2ex.com/t/322"),
        )
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.V2EX, "323"),
            site.resolveUrl("https://fast.v2ex.com/t/323"),
        )
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.V2EX, "324"),
            site.resolveUrl("https://m.v2ex.com/t/324"),
        )
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.V2EX, "325"),
            site.resolveUrl("https://v2ex.co/t/325"),
        )
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.V2EX, "326"),
            site.resolveUrl("https://global.v2ex.co/t/326"),
        )
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.V2EX, "327"),
            site.resolveUrl("https://www.v2ex.com/t/327/0"),
        )
        assertEquals(
            ResolvedSiteLink.Board(SiteId.V2EX, "tech"),
            site.resolveUrl("https://www.v2ex.com/go/tech"),
        )
        assertEquals(
            ResolvedSiteLink.Member(SiteId.V2EX, "alice"),
            site.resolveUrl("https://www.v2ex.com/member/alice"),
        )
        assertNull(site.resolveUrl("https://www.v2ex.com/t/not-a-number"))
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.V2EX, "123"),
            site.resolveUrl("https://www.v2ex.com/t/123/0"),
        )
        assertNull(site.resolveUrl("https://v2ex.com.evil.example/t/123"))
        assertNull(site.resolveUrl("https://example.com/t/123"))
        assertNull(site.resolveUrl("not a url"))
        assertEquals("https://www.v2ex.com/signin", site.auth.loginWebUrl)
    }

    @Test
    fun cloudflareChallenge_maps403And200MitigatedToChallengeRequired() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                MockResponse().setResponseCode(403)
                    .setHeader("Content-Type", "text/html")
                    .setBody("<html><body>Just a moment...</body></html>"),
            )
            val forbidden = runCatching { site.feed.getFeed("all", PageCursor.Initial) }.exceptionOrNull()
            assertTrue("expected ChallengeRequired, got $forbidden", forbidden is ForumError.ChallengeRequired)
            val challenge = forbidden as ForumError.ChallengeRequired
            assertEquals(SiteId.V2EX, challenge.siteId)
            assertTrue(challenge.challengeUrl.endsWith("/?tab=all"))
            assertEquals("/?tab=all", server.takeRequest().path)

            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "text/html")
                    .setHeader("cf-mitigated", "challenge")
                    .setBody("<html><body>Just a moment...</body></html>"),
            )
            val mitigated = runCatching { site.feed.getFeed("all", PageCursor.Initial) }.exceptionOrNull()
            assertTrue("expected ChallengeRequired, got $mitigated", mitigated is ForumError.ChallengeRequired)
            assertEquals("/?tab=all", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun getMorePosts_signinRedirectThrowsAuthRequired() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(htmlResponse(signinHtml(once = "login-once")))
            val error = runCatching {
                site.topic.getMorePosts("123", PageCursor.PageNumber(2))
            }.exceptionOrNull()
            assertTrue("expected AuthRequired, got $error", error is ForumError.AuthRequired)
            assertEquals(SiteId.V2EX, (error as ForumError.AuthRequired).siteId)
            assertEquals("/t/123?p=2", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun notifications_signinRedirectThrowsAuthRequired() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                MockResponse().setResponseCode(302)
                    .setHeader("Location", server.url("/signin").toString()),
            )
            server.enqueue(htmlResponse(signinHtml(once = "login-once")))
            val error = runCatching {
                site.notifications.getNotifications(PageCursor.Initial)
            }.exceptionOrNull()
            assertTrue("expected AuthRequired, got $error", error is ForumError.AuthRequired)
            assertEquals("/notifications?p=1", server.takeRequest().path)
            assertEquals("/signin", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun auth_signinRedirectReturnsNull() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                MockResponse().setResponseCode(302)
                    .setHeader("Location", server.url("/signin").toString()),
            )
            server.enqueue(htmlResponse(signinHtml(once = "login-once")))
            assertNull(site.auth.fetchCurrentAccount())
            assertEquals("/mission/daily", server.takeRequest().path)
            assertEquals("/signin", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun search_passesNodeAndDropsCursorOnEmptyHits() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "total": 5,
                      "hits": [
                        {
                          "_source": {
                            "id": "200",
                            "title": "Kotlin",
                            "content": "snippet",
                            "node": "tech",
                            "replies": 1,
                            "created": "now",
                            "member": "alice"
                          }
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
            )
            val result = site.search.search(
                SearchQuery(keyword = "kotlin", boardId = "tech"),
                PageCursor.Initial,
            )
            val path = server.takeRequest().path!!
            assertTrue(path.startsWith("/api/search?"))
            assertTrue(path.contains("q=kotlin"))
            assertTrue(path.contains("node=tech"))
            assertEquals(1, result.items.size)
            assertNull(result.nextCursor)

            server.enqueue(jsonResponse("""{"total":100,"hits":[]}"""))
            val empty = site.search.search(SearchQuery(keyword = "kotlin"), PageCursor.Initial)
            assertTrue(empty.items.isEmpty())
            assertNull(empty.nextCursor)
        } finally {
            server.shutdown()
        }
    }

    // ---------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------

    private fun followingHtml(topicId: String, total: Int, hasNextPage: Boolean): String = """
        <html><body>
        <div id="Wrapper">
          <div class="fr f12"><strong class="gray">$total</strong></div>
          <div class="cell item">
            <span class="item_title"><a href="/t/$topicId">Following Topic</a></span>
            <strong><a href="/member/alice">alice</a></strong>
            <a class="node" href="/go/tech">技术</a>
            <a class="count_livid" href="/t/$topicId">2</a>
            <span class="small fade">1 小时前</span>
          </div>
          ${if (hasNextPage) """<a class="page_normal" href="/my/following?p=2">2</a>""" else ""}
        </div>
        </body></html>
    """.trimIndent()

    private fun newSite(
        server: MockWebServer,
        trafficGate: SiteTrafficGate? = null,
    ): V2exForumSite {
        val store = SiteCookieStore()
        val factory = SiteHttpClientFactory(store, SiteUserAgentProvider())
        return V2exForumSite(
            httpClientFactory = factory,
            cookieStore = store,
            baseUrl = server.url("/").toString(),
            soV2exEndpointUrl = server.url("/api/search").toString(),
            trafficGate = trafficGate,
        )
    }

    private class FakeWebViewCookieBridge(
        initialHeader: String? = null,
    ) : SiteWebViewBridge {
        private var header: String? = initialHeader
        override fun getCookie(url: String): String? = header

        override fun setCookie(url: String, cookieHeader: String) {
            val lower = cookieHeader.lowercase()
            if (lower.contains("max-age=0") || lower.contains("expires=thu, 01 jan 1970")) {
                header = null
            }
        }

        override fun flush() = Unit
    }

    private fun htmlResponse(body: String): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "text/html; charset=utf-8")
            .setBody(body)

    private fun jsonResponse(body: String): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(body)

    private fun decodeFormContent(body: String): String {
        val encoded = body.substringAfter("content=").substringBefore("&")
        return java.net.URLDecoder.decode(encoded, "UTF-8")
    }

    private fun defaultTopicHtml(
        topicId: String = "123",
        once: String = "once-abc",
        favoriteHref: String = "/favorite/topic/$topicId?t=abc",
    ): String = topicHtml(
        topicId = topicId,
        once = once,
        favoriteHref = favoriteHref,
        replies = listOf(
            ReplyFixture("456", 2, "bob", "<p>Reply <code>text</code></p>", thanks = 3),
            ReplyFixture("457", 3, "alice", "<p>Thanks for sharing</p>"),
        ),
    )

    private fun topicHtml(
        topicId: String = "123",
        once: String = "once-abc",
        favoriteHref: String = "/favorite/topic/$topicId?t=abc",
        replies: List<ReplyFixture> = emptyList(),
        currentPage: Int = 1,
        totalPages: Int = 2,
        lastNormalPage: Int = totalPages,
    ): String = """
        <html><body>
        <div id="Wrapper">
          <div class="box">
            <div class="header">
              <h1>Test Topic</h1>
              <small class="gray">By <a href="/member/alice">alice</a> at 2025-01-02 03:04:05 · 123 次点击</small>
              <img class="avatar" src="/avatar/alice.png">
              <a href="/go/tech">技术</a>
            </div>
            <div class="cell">
              <div class="topic_content"><p>Hello <strong>world</strong></p><pre><code class="language-kotlin">val x = 1</code></pre></div>
              <div class="subtle">
                <span class="fade">2025-01-03 10:00:00</span>
                <div class="topic_content"><p>Appendix body</p></div>
              </div>
            </div>
            <a href="$favoriteHref">收藏</a>
            <div id="topic_thank">感谢</div>
            <input type="hidden" name="once" value="$once">
            <div class="cell"><span class="gray">${replies.size} 回复</span></div>
          </div>
          <div class="box">
            ${replies.joinToString("\n") { it.render() }}
            <span class="page_current">$currentPage</span>
            ${if (lastNormalPage > 1) """<a class="page_normal" href="/t/$topicId?p=$lastNormalPage">$lastNormalPage</a>""" else ""}
          </div>
        </div>
        </body></html>
    """.trimIndent()

    private fun signinHtml(once: String = "login-once"): String = """
        <html><body>
        <div id="Wrapper">
          <div class="box">
            <h1>Sign In</h1>
            <form action="/signin" method="post">
              <input type="text" name="u">
              <input type="password" name="p">
              <input type="hidden" name="once" value="$once">
              <input type="submit" value="Sign In">
            </form>
          </div>
        </div>
        </body></html>
    """.trimIndent()

    private fun feedHtml(topicId: String, title: String, hasNextPage: Boolean): String = """
        <html><body>
        <div id="Wrapper">
          <input class="super special button" value="3 条未读提醒">
          <div class="cell item">
            <table><tr>
              <td><a href="/member/alice"><img class="avatar" src="/avatar/alice.png"></a></td>
              <td>
                <span class="item_title"><a href="/t/$topicId">$title</a></span>
                <span class="topic_info">
                  <a class="node" href="/go/tech">技术</a>
                  <span class="small fade"><strong><a href="/member/alice">alice</a></strong>2 小时前</span>
                </span>
                <a class="count_livid" href="/t/$topicId">5</a>
              </td>
            </tr></table>
          </div>
          ${if (hasNextPage) """<a class="page_normal" href="?p=2">2</a>""" else ""}
        </div>
        </body></html>
    """.trimIndent()

    private fun nodeNavHtml(): String = """
        <html><body>
        <div id="Wrapper">
          <div class="box">
            <div class="header">技术</div>
            <a class="item_node" href="/go/tech">技术</a>
            <a class="item_node" href="/go/python">Python</a>
          </div>
        </div>
        </body></html>
    """.trimIndent()

    private fun nodeTopicsHtml(node: String, hasNextPage: Boolean): String = """
        <html><body>
        <div id="Wrapper">
          <span class="topic-count"><strong>42</strong></span>
          <div class="box">
            <div class="cell">
              <table><tr>
                <td><a href="/member/alice"><img class="avatar" src="/avatar/alice.png"></a></td>
                <td>
                  <span class="item_title"><a href="/t/200">Node Topic</a></span>
                  <span class="small fade"><strong><a href="/member/alice">alice</a></strong>1 小时前</span>
                  <a class="count_livid" href="/t/200">3</a>
                </td>
              </tr></table>
            </div>
            ${if (hasNextPage) """<a class="page_normal" href="/go/$node?p=2">2</a>""" else ""}
          </div>
        </div>
        </body></html>
    """.trimIndent()

    private fun userProfileHtml(): String = """
        <html><body>
        <div id="Wrapper">
          <h1>alice</h1>
          <img class="avatar" src="/avatar/alice.png">
          <table><tr><td valign="top"><span class="gray">Hello bio</span></td></tr></table>
          <div class="box">
            <div class="cell_tabs"></div>
            <div class="cell item">
              <span class="item_title"><a href="/t/300">Alice Topic</a></span>
              <strong><a href="/member/alice">alice</a></strong>
              <a class="node" href="/go/tech">技术</a>
              <a class="count_livid" href="/t/300">1</a>
              <span class="small fade">刚刚</span>
            </div>
          </div>
        </div>
        </body></html>
    """.trimIndent()

    private fun notificationsHtml(): String = """
        <html><body>
        <div id="Main">
          <div class="box">
            <div class="fr f12"><strong>5</strong></div>
            <div class="cell" id="n_99">
              <a href="/member/bob"><strong>bob</strong><img src="/avatar/bob.png"></a>
              <span class="fade">回复了你的主题</span>
              <a href="/t/100#reply7">Topic One</a>
              <div class="payload"><p>Nice post</p></div>
              <span class="snow">3 分钟前</span>
            </div>
          </div>
        </div>
        </body></html>
    """.trimIndent()

    private fun dailyHtml(): String = """
        <html><body>
          <div id="Top"><a href="/member/alice">alice</a><img src="/avatar/alice.png"></div>
          <h1>每日登录奖励</h1>
          <div class="cell">已连续 3 天</div>
        </body></html>
    """.trimIndent()

    private data class ReplyFixture(
        val id: String,
        val floor: Int,
        val author: String,
        val contentHtml: String,
        val thanks: Int = 0,
    ) {
        fun render(): String = """
            <div class="cell" id="r_$id">
              <img class="avatar" src="/avatar/$author.png">
              <span class="no">$floor</span>
              <strong><a class="dark" href="/member/$author">$author</a></strong>
              <span class="ago fade small">2025-01-02 04:00:00</span>
              <span class="small fade">♥ $thanks</span>
              <div class="reply_content">$contentHtml</div>
            </div>
        """.trimIndent()
    }
}
