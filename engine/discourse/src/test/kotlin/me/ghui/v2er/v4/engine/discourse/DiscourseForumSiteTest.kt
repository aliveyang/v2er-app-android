package me.ghui.v2er.v4.engine.discourse

import kotlinx.coroutines.test.runTest
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.BoardRef
import me.ghui.v2er.v4.core.forum.ContentBlock
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.ReplyDraft
import me.ghui.v2er.v4.core.forum.ResolvedSiteLink
import me.ghui.v2er.v4.core.forum.SearchQuery
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.ChallengeDetector
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteTrafficGate
import me.ghui.v2er.v4.core.network.SiteUserAgentProvider
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class DiscourseForumSiteTest {

    private val testSiteId = SiteId("discourse-test")

    @Test
    fun feed_loadsFirstPage_mapsUsersCategoriesAndFollowsMoreTopicsUrlCursor() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            val baseUrl = site.config.normalizedBaseUrl

            server.enqueue(
                jsonResponse(
                    """
                    {
                      "category_list": {
                        "categories": [
                          {
                            "id": 1,
                            "name": "开发",
                            "color": "1F8EED",
                            "slug": "dev",
                            "topic_count": 42,
                            "description_text": "开发讨论",
                            "parent_category_id": null,
                            "subcategory_list": [
                              {
                                "id": 11,
                                "name": "Android",
                                "color": "00FF00",
                                "slug": "android",
                                "topic_count": 10,
                                "description_text": "Android 开发",
                                "parent_category_id": 1
                              }
                            ]
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            val groups = site.boards.getBoardGroups()
            assertEquals(1, groups.size)
            assertEquals("开发", groups[0].title)
            assertEquals(2, groups[0].boards.size)
            assertEquals("1", groups[0].boards[0].id)
            assertEquals("开发 (全部)", groups[0].boards[0].name)
            val androidBoard = groups[0].boards[1]
            assertEquals("11", androidBoard.id)
            assertEquals("Android", androidBoard.name)
            assertEquals("1", androidBoard.parentId)
            assertEquals(0xFF00FF00L, androidBoard.colorHex)
            assertEquals("/categories.json", server.takeRequest().path)

            server.enqueue(
                jsonResponse(
                    """
                    {
                      "users": [
                        {
                          "id": 5,
                          "username": "alice",
                          "name": "Alice",
                          "avatar_template": "/user_avatar/linux.do/alice/{size}/1.png"
                        },
                        {
                          "id": 6,
                          "username": "bob",
                          "name": "Bob",
                          "avatar_template": "/user_avatar/linux.do/bob/{size}/2.png"
                        }
                      ],
                      "topic_list": {
                        "topics": [
                          {
                            "id": 100,
                            "title": "Hello Discourse",
                            "fancy_title": "Hello Discourse",
                            "slug": "hello-discourse",
                            "posts_count": 4,
                            "reply_count": 3,
                            "views": 88,
                            "like_count": 9,
                            "category_id": 11,
                            "tags": ["android", "v4"],
                            "pinned": false,
                            "closed": false,
                            "created_at": "2025-01-02T03:04:05.000Z",
                            "last_posted_at": "2025-01-02T05:06:07.000Z",
                            "excerpt": "A short excerpt",
                            "posters": [
                              {"user_id": 5, "description": "Original Poster"},
                              {"user_id": 6, "description": "Most Recent Poster"}
                            ]
                          }
                        ],
                        "more_topics_url": "/latest?no_definitions=true&page=1"
                      }
                    }
                    """.trimIndent(),
                ),
            )

            val firstPage = site.feed.getFeed("latest", PageCursor.Initial)
            assertEquals(1, firstPage.items.size)
            val card = firstPage.items[0]
            assertEquals(testSiteId, card.siteId)
            assertEquals("100", card.id)
            assertEquals("Hello Discourse", card.title)
            assertEquals("alice", card.author.username)
            assertEquals("Alice", card.author.displayName)
            assertEquals("$baseUrl/user_avatar/linux.do/alice/120/1.png", card.author.avatarUrl)
            assertNotNull(card.board)
            assertEquals("11", card.board!!.id)
            assertEquals("Android", card.board!!.name)
            assertEquals(listOf("android", "v4"), card.tags)
            assertEquals(3, card.replyCount)
            assertEquals(88, card.viewCount)
            assertEquals(9, card.likeCount)
            val expectedLocalTime = java.time.format.DateTimeFormatter
                .ofPattern("yyyy-MM-dd HH:mm", java.util.Locale.ROOT)
                .format(java.time.Instant.parse("2025-01-02T05:06:07.000Z").atZone(java.time.ZoneId.systemDefault()))
            assertEquals(expectedLocalTime, card.lastActivityLabel)
            assertEquals("bob", card.lastReplyAuthor)
            assertEquals("A short excerpt", card.excerpt)
            assertEquals("$baseUrl/t/hello-discourse/100", card.webUrl)
            assertEquals(
                PageCursor.Token("/latest?no_definitions=true&page=1"),
                firstPage.nextCursor,
            )
            assertTrue(firstPage.hasMore)

            val feedRequest = server.takeRequest()
            assertEquals("/latest.json", feedRequest.path)
            assertEquals("application/json", feedRequest.getHeader("Accept"))
            assertEquals("XMLHttpRequest", feedRequest.getHeader("X-Requested-With"))
            assertEquals("true", feedRequest.getHeader("Discourse-Present"))

            server.enqueue(
                jsonResponse(
                    """
                    {
                      "users": [],
                      "topic_list": {"topics": [], "more_topics_url": null}
                    }
                    """.trimIndent(),
                ),
            )
            val secondPage = site.feed.getFeed("latest", firstPage.nextCursor!!)
            assertTrue(secondPage.items.isEmpty())
            assertNull(secondPage.nextCursor)
            assertEquals(
                "/latest.json?no_definitions=true&page=1",
                server.takeRequest().path,
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun topicDetail_parsesOpBlocks_andSlicesPostStreamChunks() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server, postsPerChunk = 2)
            val baseUrl = site.config.normalizedBaseUrl

            server.enqueue(
                jsonResponse(
                    """
                    {
                      "id": 42,
                      "title": "Topic 42",
                      "slug": "topic-42",
                      "posts_count": 6,
                      "views": 120,
                      "like_count": 3,
                      "category_id": 11,
                      "tags": ["kotlin"],
                      "created_at": "2025-02-03T04:05:06.000Z",
                      "bookmarked": true,
                      "details": {
                        "created_by": {
                          "id": 5,
                          "username": "alice",
                          "name": "Alice",
                          "avatar_template": "/user_avatar/linux.do/alice/{size}/1.png"
                        }
                      },
                      "post_stream": {
                        "posts": [
                          {
                            "id": 1001,
                            "topic_id": 42,
                            "username": "alice",
                            "name": "Alice",
                            "avatar_template": "/user_avatar/linux.do/alice/{size}/1.png",
                            "user_id": 5,
                            "post_number": 1,
                            "cooked": "<p>Opening <strong>post</strong></p>",
                            "created_at": "2025-02-03T04:05:06.000Z",
                            "actions_summary": [{"id": 2, "count": 3, "acted": true}],
                            "reactions": [{"id": "+1", "count": 2, "acted": true}]
                          },
                          {
                            "id": 1002,
                            "topic_id": 42,
                            "username": "bob",
                            "name": "Bob",
                            "avatar_template": "/user_avatar/linux.do/bob/{size}/2.png",
                            "user_id": 6,
                            "post_number": 2,
                            "reply_to_post_number": 1,
                            "cooked": "<p>Second post</p>",
                            "created_at": "2025-02-03T04:06:06.000Z",
                            "actions_summary": [{"id": 2, "count": 1, "acted": false}],
                            "reactions": [{"id": "+1", "count": 1}]
                          }
                        ],
                        "stream": [1001, 1002, 1003, 1004, 1005, 1006]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "category_list": {
                        "categories": [
                          {"id": 11, "name": "Android", "slug": "android"}
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )

            val page = site.topic.getTopicDetail("42")
            assertEquals("/t/42.json", server.takeRequest().path)
            assertEquals("/categories.json", server.takeRequest().path)

            val detail = page.detail
            assertEquals("42", detail.id)
            assertEquals("Topic 42", detail.title)
            assertEquals("alice", detail.author.username)
            assertNotNull(detail.board)
            assertEquals("11", detail.board!!.id)
            assertEquals("Android", detail.board!!.name)
            assertEquals(5, detail.replyCount)
            assertEquals(120, detail.viewCount)
            assertEquals(3, detail.likeCount)
            assertEquals(listOf("kotlin"), detail.tags)
            assertEquals("$baseUrl/t/topic-42/42", detail.webUrl)
            assertTrue(detail.interaction.isBookmarked)
            assertTrue(detail.interaction.isLiked)
            assertTrue(detail.blocks.isNotEmpty())
            assertTrue(detail.blocks.any { it is ContentBlock.Paragraph })
            assertEquals(6, page.totalFloors)

            assertEquals(1, page.posts.items.size)
            val post = page.posts.items[0]
            assertEquals("1002", post.id)
            assertEquals(2, post.floor)
            assertEquals("bob", post.author.username)
            assertEquals(1, post.replyToFloor)
            assertEquals("alice", post.replyToAuthor)
            assertEquals(false, post.isOp)
            assertEquals(1, post.likeCount)
            assertEquals(false, post.isLiked)
            assertEquals(1, post.reactions.size)
            assertEquals("+1", post.reactions[0].key)
            assertEquals(1, post.reactions[0].count)
            assertTrue(post.blocks.isNotEmpty())
            assertEquals(PageCursor.PostIds(listOf("1003", "1004")), page.posts.nextCursor)

            server.enqueue(
                jsonResponse(
                    """
                    {
                      "post_stream": {
                        "posts": [
                          {
                            "id": 1003,
                            "topic_id": 42,
                            "username": "carol",
                            "post_number": 3,
                            "reply_to_post_number": 2,
                            "cooked": "<p>Third</p>",
                            "created_at": "2025-02-03T04:07:06.000Z"
                          },
                          {
                            "id": 1004,
                            "topic_id": 42,
                            "username": "dave",
                            "post_number": 4,
                            "cooked": "<p>Fourth</p>",
                            "created_at": "2025-02-03T04:08:06.000Z"
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )

            val more = site.topic.getMorePosts("42", page.posts.nextCursor!!)
            val postsRequest = server.takeRequest()
            assertTrue(postsRequest.path!!.startsWith("/t/42/posts.json?"))
            assertTrue(postsRequest.path!!.contains("post_ids"))
            assertTrue(postsRequest.path!!.contains("1003"))
            assertTrue(postsRequest.path!!.contains("1004"))

            assertEquals(listOf("1003", "1004"), more.items.map { it.id })
            assertEquals("bob", more.items[0].replyToAuthor)
            assertEquals(PageCursor.PostIds(listOf("1005", "1006")), more.nextCursor)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun topicDetail_withInitialFloor_paginatesOnlyAfterLastLoadedFloor() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server, postsPerChunk = 2)

            server.enqueue(
                jsonResponse(
                    """
                    {
                      "id": 42,
                      "title": "Topic 42",
                      "slug": "topic-42",
                      "posts_count": 15,
                      "post_stream": {
                        "posts": [
                          {
                            "id": 1010,
                            "topic_id": 42,
                            "username": "carol",
                            "post_number": 10,
                            "cooked": "<p>Ten</p>",
                            "created_at": "2025-02-03T04:10:06.000Z"
                          },
                          {
                            "id": 1011,
                            "topic_id": 42,
                            "username": "dave",
                            "post_number": 11,
                            "cooked": "<p>Eleven</p>",
                            "created_at": "2025-02-03T04:11:06.000Z"
                          }
                        ],
                        "stream": [1001, 1002, 1003, 1004, 1005, 1006, 1007, 1008, 1009, 1010, 1011, 1012, 1013, 1014, 1015]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "id": 42,
                      "title": "Topic 42",
                      "slug": "topic-42",
                      "posts_count": 15,
                      "details": {
                        "created_by": {
                          "id": 5,
                          "username": "alice",
                          "name": "Alice"
                        }
                      },
                      "post_stream": {
                        "posts": [
                          {
                            "id": 1001,
                            "topic_id": 42,
                            "username": "alice",
                            "name": "Alice",
                            "user_id": 5,
                            "post_number": 1,
                            "cooked": "<p>Opening post</p>",
                            "created_at": "2025-02-03T04:05:06.000Z"
                          }
                        ],
                        "stream": [1001, 1002, 1003, 1004, 1005, 1006, 1007, 1008, 1009, 1010, 1011, 1012, 1013, 1014, 1015]
                      }
                    }
                    """.trimIndent(),
                ),
            )

            val page = site.topic.getTopicDetail("42", initialFloor = 10)
            assertEquals("/t/42/10.json", server.takeRequest().path)
            assertEquals("/t/42.json", server.takeRequest().path)

            assertEquals(listOf(10, 11), page.posts.items.map { it.floor })
            assertEquals(PageCursor.PostIds(listOf("1012", "1013")), page.posts.nextCursor)

            server.enqueue(
                jsonResponse(
                    """
                    {
                      "post_stream": {
                        "posts": [
                          {
                            "id": 1012,
                            "topic_id": 42,
                            "username": "erin",
                            "post_number": 12,
                            "cooked": "<p>Twelve</p>",
                            "created_at": "2025-02-03T04:12:06.000Z"
                          },
                          {
                            "id": 1013,
                            "topic_id": 42,
                            "username": "frank",
                            "post_number": 13,
                            "cooked": "<p>Thirteen</p>",
                            "created_at": "2025-02-03T04:13:06.000Z"
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            val more = site.topic.getMorePosts("42", page.posts.nextCursor!!)
            val postsRequest = server.takeRequest()
            assertTrue(postsRequest.path!!.contains("1012"))
            assertTrue(postsRequest.path!!.contains("1013"))
            assertTrue(!postsRequest.path!!.contains("1002"))
            assertEquals(listOf("1012", "1013"), more.items.map { it.id })
            assertEquals(PageCursor.PostIds(listOf("1014", "1015")), more.nextCursor)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun writes_fetchAndReuseCsrfToken_forReplyLikeAndBookmark() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)

            server.enqueue(jsonResponse("""{"csrf":"token-1"}"""))
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "id": 2001,
                      "topic_id": 42,
                      "username": "alice",
                      "post_number": 7,
                      "reply_to_post_number": 2,
                      "cooked": "<p>My reply</p>",
                      "created_at": "2025-03-01T10:00:00.000Z"
                    }
                    """.trimIndent(),
                ),
            )

            val created = site.topic.reply(
                ReplyDraft(topicId = "42", content = "My reply", replyToFloor = 2),
            )
            assertEquals("2001", created.id)
            assertEquals(7, created.floor)
            assertEquals(2, created.replyToFloor)
            assertTrue(created.blocks.isNotEmpty())

            val csrfRequest = server.takeRequest()
            assertEquals("/session/csrf.json", csrfRequest.path)
            assertEquals("GET", csrfRequest.method)

            val replyRequest = server.takeRequest()
            assertEquals("/posts.json", replyRequest.path)
            assertEquals("POST", replyRequest.method)
            assertEquals("token-1", replyRequest.getHeader("X-CSRF-Token"))
            assertEquals("XMLHttpRequest", replyRequest.getHeader("X-Requested-With"))
            val replyBody = replyRequest.body.readUtf8()
            assertTrue(replyBody.contains("\"raw\":\"My reply\""))
            assertTrue(replyBody.contains("\"topic_id\":42"))
            assertTrue(replyBody.contains("\"reply_to_post_number\":2"))

            // likePost reuses the cached CSRF token without another /session/csrf.json request.
            server.enqueue(jsonResponse("""{"actions_summary":[{"id":2,"count":1,"acted":true}]}"""))
            val likeFeedback = site.topic.likePost("42", "2001")
            assertTrue(likeFeedback.success)
            val likeRequest = server.takeRequest()
            assertEquals("/post_actions.json", likeRequest.path)
            assertEquals("POST", likeRequest.method)
            assertEquals("token-1", likeRequest.getHeader("X-CSRF-Token"))
            val likeBody = likeRequest.body.readUtf8()
            assertTrue(likeBody.contains("\"id\":2001"))
            assertTrue(likeBody.contains("\"post_action_type_id\":2"))
            assertEquals(3, server.requestCount)

            // setBookmarked(true) posts a Topic bookmark and caches the returned bookmark id.
            server.enqueue(jsonResponse("""{"id":555}"""))
            val bookmarkFeedback = site.topic.setBookmarked("42", true)
            assertTrue(bookmarkFeedback.success)
            val bookmarkRequest = server.takeRequest()
            assertEquals("/bookmarks.json", bookmarkRequest.path)
            assertEquals("POST", bookmarkRequest.method)
            assertEquals("token-1", bookmarkRequest.getHeader("X-CSRF-Token"))
            val bookmarkBody = bookmarkRequest.body.readUtf8()
            assertTrue(bookmarkBody.contains("\"bookmarkable_id\":42"))
            assertTrue(bookmarkBody.contains("\"bookmarkable_type\":\"Topic\""))

            // setBookmarked(false) deletes using the cached bookmark id.
            server.enqueue(jsonResponse("{}"))
            val unbookmarkFeedback = site.topic.setBookmarked("42", false)
            assertTrue(unbookmarkFeedback.success)
            val deleteRequest = server.takeRequest()
            assertEquals("/bookmarks/555.json", deleteRequest.path)
            assertEquals("DELETE", deleteRequest.method)
            assertEquals("token-1", deleteRequest.getHeader("X-CSRF-Token"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun unbookmark_keepsCachedBookmarkIdWhenDeleteFails() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)

            server.enqueue(jsonResponse("""{"csrf":"token-1"}"""))
            server.enqueue(jsonResponse("""{"id":555}"""))
            assertTrue(site.topic.setBookmarked("42", true).success)
            assertEquals("/session/csrf.json", server.takeRequest().path)
            assertEquals("/bookmarks.json", server.takeRequest().path)

            server.enqueue(MockResponse().setResponseCode(500).setBody("oops"))
            val failure = runCatching { site.topic.setBookmarked("42", false) }.exceptionOrNull()
            assertTrue(failure is ForumError.NetworkFailure)
            val failedDelete = server.takeRequest()
            assertEquals("DELETE", failedDelete.method)
            assertEquals("/bookmarks/555.json", failedDelete.path)

            server.enqueue(jsonResponse("{}"))
            assertTrue(site.topic.setBookmarked("42", false).success)
            val retriedDelete = server.takeRequest()
            assertEquals("DELETE", retriedDelete.method)
            assertEquals("/bookmarks/555.json", retriedDelete.path)
            assertEquals(4, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun write_refreshesCsrfTokenOnceAfterNonChallenge403() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)

            server.enqueue(jsonResponse("""{"csrf":"stale-token"}"""))
            server.enqueue(
                MockResponse().setResponseCode(403).setBody("""{"errors":["bad csrf"]}"""),
            )
            server.enqueue(jsonResponse("""{"csrf":"fresh-token"}"""))
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "id": 3001,
                      "topic_id": 42,
                      "username": "alice",
                      "post_number": 8,
                      "cooked": "<p>Retried</p>"
                    }
                    """.trimIndent(),
                ),
            )

            val post = site.topic.reply(ReplyDraft(topicId = "42", content = "Retried"))
            assertEquals("3001", post.id)

            assertEquals("/session/csrf.json", server.takeRequest().path)
            val firstWrite = server.takeRequest()
            assertEquals("/posts.json", firstWrite.path)
            assertEquals("stale-token", firstWrite.getHeader("X-CSRF-Token"))
            assertEquals("/session/csrf.json", server.takeRequest().path)
            val retriedWrite = server.takeRequest()
            assertEquals("/posts.json", retriedWrite.path)
            assertEquals("fresh-token", retriedWrite.getHeader("X-CSRF-Token"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun cloudflareChallenge403_mapsToChallengeRequired() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            val baseUrl = site.config.normalizedBaseUrl

            server.enqueue(
                MockResponse()
                    .setResponseCode(403)
                    .setHeader("cf-mitigated", "challenge")
                    .setBody("<html><body>Just a moment...</body></html>"),
            )

            val error = runCatching { site.feed.getFeed("latest") }.exceptionOrNull()
            assertTrue("expected ChallengeRequired, got $error", error is ForumError.ChallengeRequired)
            val challenge = error as ForumError.ChallengeRequired
            assertEquals(testSiteId, challenge.siteId)
            assertEquals("$baseUrl/latest.json", challenge.challengeUrl)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun httpErrors_mapToUnifiedForumErrors() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)

            server.enqueue(MockResponse().setResponseCode(403).setBody("""{"errors":["forbidden"]}"""))
            val forbiddenError = runCatching { site.feed.getFeed("latest") }.exceptionOrNull()
            assertTrue("expected NetworkFailure, got $forbiddenError", forbiddenError is ForumError.NetworkFailure)
            assertTrue(forbiddenError!!.message!!.contains("forbidden"))

            server.enqueue(
                MockResponse().setResponseCode(403)
                    .setBody("""{"errors":["请先登录"],"error_type":"not_logged_in"}"""),
            )
            val authError = runCatching { site.feed.getFeed("latest") }.exceptionOrNull()
            assertTrue(authError is ForumError.AuthRequired)

            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"errors":["unauthorized"]}"""))
            val unauthorizedError = runCatching { site.feed.getFeed("latest") }.exceptionOrNull()
            assertTrue(unauthorizedError is ForumError.AuthRequired)

            server.enqueue(
                MockResponse().setResponseCode(422)
                    .setBody("""{"errors":["Title is too short","Body is empty"]}"""),
            )
            val validationError = runCatching { site.feed.getFeed("latest") }.exceptionOrNull()
            assertTrue("expected NetworkFailure, got $validationError", validationError is ForumError.NetworkFailure)
            assertTrue(validationError!!.message!!.contains("Title is too short; Body is empty"))

            server.enqueue(
                MockResponse().setResponseCode(429).setHeader("Retry-After", "7").setBody("{}"),
            )
            val rateError = runCatching { site.feed.getFeed("latest") }.exceptionOrNull()
            assertTrue(rateError is ForumError.RateLimited)
            assertEquals(7L, (rateError as ForumError.RateLimited).retryAfterSeconds)

            server.enqueue(MockResponse().setResponseCode(404).setBody("{}"))
            val notFoundError = runCatching { site.feed.getFeed("missing") }.exceptionOrNull()
            assertTrue(notFoundError is ForumError.NotFound)
            assertEquals("/missing.json", (notFoundError as ForumError.NotFound).resource)

            server.enqueue(MockResponse().setResponseCode(500).setBody("oops"))
            val networkError = runCatching { site.feed.getFeed("latest") }.exceptionOrNull()
            assertTrue(networkError is ForumError.NetworkFailure)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun resolveUrl_recognizesTopicFloorBoardAndMemberLinks() {
        val store = SiteCookieStore()
        val site = DiscourseForumSite(
            config = DiscourseSiteConfig(
                siteId = SiteId.LINUX_DO,
                displayName = "LINUX DO",
                baseUrl = "https://linux.do/",
                accentColorHex = 0xFF1F2937L,
            ),
            httpClientFactory = SiteHttpClientFactory(store, SiteUserAgentProvider()),
            challengeDetector = ChallengeDetector(),
            cookieStore = store,
        )

        assertEquals(
            ResolvedSiteLink.Topic(SiteId.LINUX_DO, "123"),
            site.resolveUrl("https://linux.do/t/hello-world/123"),
        )
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.LINUX_DO, "123", floor = 45),
            site.resolveUrl("https://linux.do/t/hello-world/123/45?u=alice"),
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
        assertEquals(
            ResolvedSiteLink.Member(SiteId.LINUX_DO, "bob"),
            site.resolveUrl("https://linux.do/users/bob/summary"),
        )
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.LINUX_DO, "123"),
            site.resolveUrl("https://linux.do/t/hello-world/123/0"),
        )
        assertEquals(
            ResolvedSiteLink.Topic(SiteId.LINUX_DO, "678", floor = 9),
            site.resolveUrl("https://linux.do/t/12345/678/9"),
        )
        assertNull(site.resolveUrl("https://example.com/t/hello-world/123"))
        assertNull(site.resolveUrl("not a url"))
        assertEquals("https://linux.do/login", site.auth.loginWebUrl)
    }

    @Test
    fun feedAndTopic_parseObjectTagsAndStringTagsCompatibly() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "users": [
                        {"id": 1, "username": "alice", "name": "Alice", "avatar_template": "/a/{size}.png"}
                      ],
                      "topic_list": {
                        "topics": [
                          {
                            "id": 200,
                            "title": "Object tags topic",
                            "slug": "object-tags-topic",
                            "posts_count": 3,
                            "tags": [
                              {"id": 31, "name": "AI", "slug": "ai"},
                              {"id": 32, "name": "Linux", "slug": "linux"}
                            ],
                            "posters": [{"user_id": 1}]
                          },
                          {
                            "id": 201,
                            "title": "String tags topic",
                            "slug": "string-tags-topic",
                            "posts_count": 1,
                            "tags": ["kotlin", "compose"],
                            "posters": [{"user_id": 1}]
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )

            val feed = site.feed.getFeed("latest")
            assertEquals(2, feed.items.size)
            assertEquals(listOf("AI", "Linux"), feed.items[0].tags)
            assertEquals(listOf("kotlin", "compose"), feed.items[1].tags)

            server.enqueue(
                jsonResponse(
                    """
                    {
                      "id": 200,
                      "title": "Object tags topic",
                      "slug": "object-tags-topic",
                      "posts_count": 1,
                      "tags": [{"id": 31, "name": "AI", "slug": "ai"}],
                      "post_stream": {
                        "posts": [
                          {
                            "id": 5001,
                            "topic_id": 200,
                            "username": "alice",
                            "post_number": 1,
                            "cooked": "<p>Hello</p>"
                          }
                        ],
                        "stream": [5001]
                      }
                    }
                    """.trimIndent(),
                ),
            )

            val detail = site.topic.getTopicDetail("200")
            assertEquals(listOf("AI"), detail.detail.tags)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun write_business403DoesNotRefreshCsrfAndSurfacesServerErrors() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(jsonResponse("""{"csrf":"token-1"}"""))
            server.enqueue(
                MockResponse().setResponseCode(403)
                    .setBody("""{"errors":["topic is locked","cannot reply"],"error_type":"locked"}"""),
            )

            val error = runCatching {
                site.topic.reply(ReplyDraft(topicId = "42", content = "blocked"))
            }.exceptionOrNull()
            assertTrue("expected NetworkFailure, got $error", error is ForumError.NetworkFailure)
            assertTrue(error!!.message!!.contains("topic is locked; cannot reply"))
            assertEquals("/session/csrf.json", server.takeRequest().path)
            val postRequest = server.takeRequest()
            assertEquals("/posts.json", postRequest.path)
            assertEquals("token-1", postRequest.getHeader("X-CSRF-Token"))
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun write_403EmptyBodyRefreshesCsrfOnceAndRetries() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(jsonResponse("""{"csrf":"stale-token"}"""))
            server.enqueue(MockResponse().setResponseCode(403))
            server.enqueue(jsonResponse("""{"csrf":"fresh-token"}"""))
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "id": 3101,
                      "topic_id": 42,
                      "username": "alice",
                      "post_number": 9,
                      "cooked": "<p>ok</p>"
                    }
                    """.trimIndent(),
                ),
            )

            val post = site.topic.reply(ReplyDraft(topicId = "42", content = "ok"))
            assertEquals("3101", post.id)
            assertEquals("/session/csrf.json", server.takeRequest().path)
            assertEquals("stale-token", server.takeRequest().getHeader("X-CSRF-Token"))
            assertEquals("/session/csrf.json", server.takeRequest().path)
            assertEquals("fresh-token", server.takeRequest().getHeader("X-CSRF-Token"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun successResponse_withCfMitigatedHeader_mapsToChallengeRequired() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            val baseUrl = site.config.normalizedBaseUrl
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "text/html")
                    .setHeader("cf-mitigated", "challenge")
                    .setBody("<html><body>Just a moment...</body></html>"),
            )

            val error = runCatching { site.feed.getFeed("latest") }.exceptionOrNull()
            assertTrue("expected ChallengeRequired, got $error", error is ForumError.ChallengeRequired)
            assertEquals(
                "$baseUrl/latest.json",
                (error as ForumError.ChallengeRequired).challengeUrl,
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun successResponse_loginHtmlOrLoginRedirect_mapsToAuthRequired() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "text/html")
                    .setBody("<html><body><form action=\"/session\" method=\"post\">Log In</form></body></html>"),
            )
            val htmlError = runCatching { site.feed.getFeed("latest") }.exceptionOrNull()
            assertTrue("expected AuthRequired, got $htmlError", htmlError is ForumError.AuthRequired)
            server.takeRequest()

            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/login"))
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setHeader("Content-Type", "text/html")
                    .setBody("<html><body>Sign In</body></html>"),
            )
            val redirectError = runCatching { site.feed.getFeed("latest") }.exceptionOrNull()
            assertTrue("expected AuthRequired, got $redirectError", redirectError is ForumError.AuthRequired)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun getMorePosts_isIdempotentAndRestoresStreamFromTopicFallback() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server, postsPerChunk = 2)
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "id": 42,
                      "title": "Topic 42",
                      "slug": "topic-42",
                      "posts_count": 6,
                      "post_stream": {
                        "posts": [
                          {"id": 1001, "username": "alice", "post_number": 1, "cooked": "<p>op</p>"},
                          {"id": 1002, "username": "bob", "post_number": 2, "cooked": "<p>two</p>"}
                        ],
                        "stream": [1001, 1002, 1003, 1004, 1005, 1006]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            val page = site.topic.getTopicDetail("42")
            server.takeRequest()
            val cursor = page.posts.nextCursor!!
            assertEquals(PageCursor.PostIds(listOf("1003", "1004")), cursor)

            repeat(2) {
                server.enqueue(
                    jsonResponse(
                        """
                        {
                          "post_stream": {
                            "posts": [
                              {"id": 1003, "username": "carol", "post_number": 3, "cooked": "<p>three</p>"},
                              {"id": 1004, "username": "dave", "post_number": 4, "cooked": "<p>four</p>"}
                            ]
                          }
                        }
                        """.trimIndent(),
                    ),
                )
                val more = site.topic.getMorePosts("42", cursor)
                assertEquals(listOf("1003", "1004"), more.items.map { it.id })
                assertEquals(PageCursor.PostIds(listOf("1005", "1006")), more.nextCursor)
                val request = server.takeRequest()
                assertTrue(request.path!!.startsWith("/t/42/posts.json?"))
                assertTrue(request.path!!.contains("1003"))
            }

            server.enqueue(jsonResponse("""{"post_stream":{"posts":[]}}"""))
            val emptyPage = site.topic.getMorePosts("42", cursor)
            assertTrue(emptyPage.items.isEmpty())
            assertNull(emptyPage.nextCursor)
            server.takeRequest()

            val fallbackSite = newSite(server, postsPerChunk = 2)
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "id": 42,
                      "post_stream": {
                        "posts": [],
                        "stream": [1001, 1002, 1003, 1004, 1005]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "post_stream": {
                        "posts": [
                          {"id": 1003, "username": "carol", "post_number": 3, "cooked": "<p>three</p>"},
                          {"id": 1004, "username": "dave", "post_number": 4, "cooked": "<p>four</p>"}
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            val recovered = fallbackSite.topic.getMorePosts(
                "42",
                PageCursor.PostIds(listOf("1003", "1004")),
            )
            assertEquals("/t/42.json", server.takeRequest().path)
            assertTrue(server.takeRequest().path!!.startsWith("/t/42/posts.json?"))
            assertEquals(PageCursor.PostIds(listOf("1005")), recovered.nextCursor)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun bookmark_fallsBackToOpPostBookmarkAndClearsCacheWhenUnbookmarked() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "id": 42,
                      "title": "T",
                      "slug": "t",
                      "posts_count": 2,
                      "bookmarked": true,
                      "bookmarks": [
                        {"id": 777, "bookmarkable_id": 1001, "bookmarkable_type": "Post"}
                      ],
                      "post_stream": {
                        "posts": [
                          {"id": 1001, "username": "alice", "post_number": 1, "cooked": "<p>op</p>"}
                        ],
                        "stream": [1001, 1002]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            val page = site.topic.getTopicDetail("42")
            assertTrue(page.detail.interaction.isBookmarked)
            assertEquals("/t/42.json", server.takeRequest().path)

            server.enqueue(jsonResponse("""{"csrf":"token-1"}"""))
            server.enqueue(jsonResponse("{}"))
            val feedback = site.topic.setBookmarked("42", false)
            assertTrue(feedback.success)
            assertEquals("/session/csrf.json", server.takeRequest().path)
            val deleteRequest = server.takeRequest()
            assertEquals("DELETE", deleteRequest.method)
            assertEquals("/bookmarks/777.json", deleteRequest.path)

            server.enqueue(jsonResponse("""{"id":555}"""))
            assertTrue(site.topic.setBookmarked("43", true).success)
            assertEquals("/bookmarks.json", server.takeRequest().path)

            server.enqueue(
                jsonResponse(
                    """
                    {
                      "id": 43,
                      "title": "T2",
                      "slug": "t2",
                      "posts_count": 1,
                      "bookmarked": false,
                      "bookmarks": [],
                      "post_stream": {"posts": [], "stream": [2001]}
                    }
                    """.trimIndent(),
                ),
            )
            site.topic.getTopicDetail("43")
            assertEquals("/t/43.json", server.takeRequest().path)

            server.enqueue(
                jsonResponse(
                    """
                    {
                      "id": 43,
                      "title": "T2",
                      "slug": "t2",
                      "posts_count": 1,
                      "bookmarked": false,
                      "bookmarks": [],
                      "post_stream": {"posts": [], "stream": [2001]}
                    }
                    """.trimIndent(),
                ),
            )
            val unbookmark = site.topic.setBookmarked("43", false)
            assertFalse(unbookmark.success)
            assertEquals("/t/43.json", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun emptyLists_dropMoreTopicsAndNotificationCursors() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                jsonResponse(
                    """{"users":[],"topic_list":{"topics":[],"more_topics_url":"/latest?page=2"}}""",
                ),
            )
            val feed = site.feed.getFeed("latest")
            assertTrue(feed.items.isEmpty())
            assertNull(feed.nextCursor)
            assertEquals("/latest.json", server.takeRequest().path)

            server.enqueue(
                jsonResponse(
                    """{"notifications":[],"load_more_notifications":"/notifications.json?page=2"}""",
                ),
            )
            val notifications = site.notifications.getNotifications(PageCursor.Initial)
            assertTrue(notifications.items.isEmpty())
            assertNull(notifications.nextCursor)
            assertEquals("/notifications.json", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun feed_lazyLoadsCategoriesAndFallsBackToPlaceholderOnFailure() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "users": [{"id": 1, "username": "alice", "name": "Alice"}],
                      "topic_list": {
                        "topics": [
                          {
                            "id": 300,
                            "title": "Cat Topic",
                            "slug": "cat-topic",
                            "posts_count": 1,
                            "category_id": 11,
                            "posters": [{"user_id": 1}]
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            server.enqueue(
                jsonResponse(
                    """{"category_list":{"categories":[{"id":11,"name":"Android","slug":"android"}]}}""",
                ),
            )
            val result = site.feed.getFeed("latest")
            assertEquals("Android", result.items.single().board?.name)
            assertEquals("/latest.json", server.takeRequest().path)
            assertEquals("/categories.json", server.takeRequest().path)

            val fallbackSite = newSite(server)
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "users": [{"id": 1, "username": "alice", "name": "Alice"}],
                      "topic_list": {
                        "topics": [
                          {
                            "id": 301,
                            "title": "Unknown Cat",
                            "slug": "unknown-cat",
                            "posts_count": 1,
                            "category_id": 99,
                            "posters": [{"user_id": 1}]
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            server.enqueue(MockResponse().setResponseCode(500).setBody("oops"))
            val fallback = fallbackSite.feed.getFeed("latest")
            assertEquals("99", fallback.items.single().board?.id)
            assertEquals("99", fallback.items.single().board?.name)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun reply_usesReplyToPostIdFloorAndHandlesModerationQueue() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "id": 42,
                      "title": "T",
                      "slug": "t",
                      "posts_count": 3,
                      "post_stream": {
                        "posts": [
                          {"id": 1001, "username": "alice", "post_number": 1, "cooked": "<p>op</p>"},
                          {"id": 1002, "username": "bob", "post_number": 2, "cooked": "<p>two</p>"}
                        ],
                        "stream": [1001, 1002]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            site.topic.getTopicDetail("42")
            server.takeRequest()

            server.enqueue(jsonResponse("""{"csrf":"token-1"}"""))
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "action": "enqueued",
                      "pending_post": {
                        "id": 9001,
                        "topic_id": 42,
                        "username": "alice",
                        "post_number": 5,
                        "cooked": "<p>queued</p>"
                      }
                    }
                    """.trimIndent(),
                ),
            )
            val queued = site.topic.reply(
                ReplyDraft(topicId = "42", content = "queued", replyToPostId = "1002"),
            )
            assertEquals("9001", queued.id)
            assertEquals(5, queued.floor)
            assertEquals(2, queued.replyToFloor)
            server.takeRequest()
            val replyRequest = server.takeRequest()
            assertTrue(replyRequest.body.readUtf8().contains("\"reply_to_post_number\":2"))

            server.enqueue(jsonResponse("""{"action":"enqueued","pending_count":1}"""))
            val pending = site.topic.reply(ReplyDraft(topicId = "42", content = "pending"))
            assertTrue(pending.id.startsWith("pending_42_"))
            assertTrue(pending.floor > 0)
            assertTrue(pending.id.isNotBlank())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun search_emptyKeywordSkipsRequest_andTokenCursorPreservesPage() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            val empty = site.search.search(SearchQuery(keyword = "   "), PageCursor.Initial)
            assertTrue(empty.items.isEmpty())
            assertNull(empty.nextCursor)
            assertEquals(0, server.requestCount)

            server.enqueue(
                jsonResponse(
                    """
                    {
                      "posts": [],
                      "users": [],
                      "topics": [
                        {"id": 500, "title": "Kotlin", "slug": "kotlin", "posts_count": 2, "posters": []}
                      ],
                      "grouped_search_result": {"more_full_page_results": true}
                    }
                    """.trimIndent(),
                ),
            )
            val result = site.search.search(
                SearchQuery(keyword = "kotlin"),
                PageCursor.Token("/search.json?q=kotlin&page=3"),
            )
            assertEquals("/search.json?q=kotlin&page=3", server.takeRequest().path)
            assertEquals(1, result.items.size)
            assertEquals(PageCursor.PageNumber(4), result.nextCursor)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun resolveUrl_rejectsThirdPartyAndHttpsDowngrade() {
        val client = DiscourseHttpClient(
            siteId = SiteId.LINUX_DO,
            baseUrl = "https://linux.do",
            okHttpClient = OkHttpClient(),
            challengeDetector = ChallengeDetector(),
        )
        assertEquals("https://linux.do/latest.json", client.resolveUrl("/latest.json"))
        assertEquals("https://linux.do/latest.json", client.resolveUrl("latest.json"))
        assertEquals(
            "https://linux.do/latest.json",
            client.resolveUrl("https://linux.do/latest.json"),
        )
        assertEquals(
            "https://www.linux.do/latest.json",
            client.resolveUrl("https://www.linux.do/latest.json"),
        )

        val thirdParty = runCatching {
            client.resolveUrl("https://evil.example/latest.json")
        }.exceptionOrNull()
        assertTrue("expected NetworkFailure, got $thirdParty", thirdParty is ForumError.NetworkFailure)
        assertTrue(thirdParty!!.message!!.contains("拒绝访问非当前站点地址"))

        val downgrade = runCatching {
            client.resolveUrl("http://linux.do/latest.json")
        }.exceptionOrNull()
        assertTrue("expected NetworkFailure, got $downgrade", downgrade is ForumError.NetworkFailure)

        val lookalike = runCatching {
            client.resolveUrl("https://linux.do.evil.example/latest.json")
        }.exceptionOrNull()
        assertTrue("expected NetworkFailure, got $lookalike", lookalike is ForumError.NetworkFailure)

        val portMismatch = runCatching {
            client.resolveUrl("https://linux.do:8443/latest.json")
        }.exceptionOrNull()
        assertTrue("expected NetworkFailure, got $portMismatch", portMismatch is ForumError.NetworkFailure)

        val localClient = DiscourseHttpClient(
            siteId = testSiteId,
            baseUrl = "http://localhost:8080",
            okHttpClient = OkHttpClient(),
            challengeDetector = ChallengeDetector(),
        )
        assertEquals("http://localhost:8080/latest.json", localClient.resolveUrl("/latest.json"))
        assertEquals(
            "http://localhost:8080/latest.json",
            localClient.resolveUrl("http://localhost:8080/latest.json"),
        )
        val otherPort = runCatching {
            localClient.resolveUrl("http://localhost:9090/latest.json")
        }.exceptionOrNull()
        assertTrue("expected NetworkFailure, got $otherPort", otherPort is ForumError.NetworkFailure)
        val otherHost = runCatching {
            localClient.resolveUrl("http://127.0.0.1:8080/latest.json")
        }.exceptionOrNull()
        assertTrue("expected NetworkFailure, got $otherHost", otherHost is ForumError.NetworkFailure)
    }

    @Test
    fun bookmarks_reuseCachedUsernameWithoutSessionRequest() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server, cachedUsernameProvider = { "alice" })
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "user_bookmark_list": {
                        "bookmarks": [
                          {
                            "id": 1,
                            "topic_id": 100,
                            "title": "Saved Topic",
                            "highest_post_number": 3,
                            "user": {"id": 5, "username": "alice"}
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            val page = site.bookmarks.getBookmarkedTopics(PageCursor.Initial)
            assertEquals("100", page.items.single().id)
            assertEquals(1, server.requestCount)
            assertEquals("/u/alice/bookmarks.json", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun bookmarks_clearCachedUsernameWhenBookmarkEndpointRequiresAuth() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                jsonResponse(
                    """{"current_user":{"id":1,"username":"alice","unread_notifications":2},"csrf":"t"}""",
                ),
            )
            server.enqueue(
                MockResponse().setResponseCode(403)
                    .setBody("""{"errors":["请先登录"],"error_type":"not_logged_in"}"""),
            )
            val error = runCatching {
                site.bookmarks.getBookmarkedTopics(PageCursor.Initial)
            }.exceptionOrNull()
            assertTrue("expected AuthRequired, got $error", error is ForumError.AuthRequired)
            assertEquals("/session/current.json", server.takeRequest().path)
            assertEquals("/u/alice/bookmarks.json", server.takeRequest().path)

            server.enqueue(
                jsonResponse(
                    """{"current_user":{"id":1,"username":"alice","unread_notifications":2},"csrf":"t"}""",
                ),
            )
            server.enqueue(jsonResponse("""{"user_bookmark_list":{"bookmarks":[]}}"""))
            site.bookmarks.getBookmarkedTopics(PageCursor.Initial)
            assertEquals("/session/current.json", server.takeRequest().path)
            assertEquals("/u/alice/bookmarks.json", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun unreadCount_usesSessionCacheWithinCooldownWithoutNotificationsRequest() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                jsonResponse(
                    """
                    {
                      "current_user": {
                        "id": 1,
                        "username": "alice",
                        "unread_notifications": 2,
                        "unread_high_priority_notifications": 1
                      },
                      "csrf": "token"
                    }
                    """.trimIndent(),
                ),
            )
            assertEquals(3, site.notifications.getUnreadCount())
            assertEquals("/session/current.json", server.takeRequest().path)
            assertEquals(1, server.requestCount)

            assertEquals(3, site.notifications.getUnreadCount())
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun unreadCount_returnsZeroWithoutNotificationsRequestWhenSessionMissing() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(MockResponse().setResponseCode(404).setBody("{}"))
            assertEquals(0, site.notifications.getUnreadCount())
            assertEquals("/session/current.json", server.takeRequest().path)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun rateLimit503_mapsToRateLimitedUsingRateLimitResetHeader() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val gate = SiteTrafficGate()
            val site = newSite(server, trafficGate = gate)
            server.enqueue(
                MockResponse()
                    .setResponseCode(503)
                    .setHeader("x-ratelimit-reset", "23")
                    .setBody("{}"),
            )
            val error = runCatching { site.feed.getFeed("latest") }.exceptionOrNull()
            assertTrue("expected RateLimited, got $error", error is ForumError.RateLimited)
            assertEquals(23L, (error as ForumError.RateLimited).retryAfterSeconds)
            assertEquals(testSiteId, error.siteId)
            assertTrue(gate.remainingCooldownSeconds(testSiteId) > 0L)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun accountSwitch_clearsCachedBookmarkIds() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val site = newSite(server)
            server.enqueue(
                jsonResponse(
                    """{"current_user":{"id":1,"username":"alice"},"csrf":"t"}""",
                ),
            )
            assertEquals("alice", site.auth.fetchCurrentAccount()?.username)
            server.takeRequest()

            server.enqueue(jsonResponse("""{"id":555}"""))
            assertTrue(site.topic.setBookmarked("42", true).success)
            assertEquals("/bookmarks.json", server.takeRequest().path)

            server.enqueue(
                jsonResponse(
                    """{"current_user":{"id":2,"username":"bob"},"csrf":"t2"}""",
                ),
            )
            assertEquals("bob", site.auth.fetchCurrentAccount()?.username)
            assertEquals("/session/current.json", server.takeRequest().path)

            server.enqueue(
                jsonResponse(
                    """
                    {
                      "id": 42,
                      "title": "T",
                      "slug": "t",
                      "posts_count": 1,
                      "bookmarked": false,
                      "bookmarks": [],
                      "post_stream": {"posts": [], "stream": [1001]}
                    }
                    """.trimIndent(),
                ),
            )
            val feedback = site.topic.setBookmarked("42", false)
            assertFalse(feedback.success)
            assertEquals("/t/42.json", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun boardGroups_useDiskCacheCallbackWithoutNetworkAndSaveOnNetworkRefresh() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val diskGroups = listOf(
                BoardGroup(
                    title = "开发",
                    boards = listOf(
                        BoardRef(id = "1", name = "开发 (全部)"),
                        BoardRef(id = "11", name = "Android", parentId = "1"),
                    ),
                ),
            )
            var saved: List<BoardGroup>? = null
            val site = newSite(
                server,
                boardGroupsDiskCacheLoad = { diskGroups },
                boardGroupsDiskCacheSave = { saved = it },
            )
            val groups = site.boards.getBoardGroups()
            assertEquals(diskGroups, groups)
            assertEquals(0, server.requestCount)

            server.enqueue(
                jsonResponse(
                    """
                    {
                      "users": [{"id": 1, "username": "alice"}],
                      "topic_list": {
                        "topics": [
                          {
                            "id": 100,
                            "title": "Cached Cat",
                            "slug": "cached-cat",
                            "posts_count": 1,
                            "category_id": 11,
                            "posters": [{"user_id": 1}]
                          }
                        ]
                      }
                    }
                    """.trimIndent(),
                ),
            )
            val feed = site.feed.getFeed("latest")
            assertEquals("Android", feed.items.single().board?.name)
            assertEquals("/latest.json", server.takeRequest().path)
            assertEquals(1, server.requestCount)
            assertNull(saved)

            server.enqueue(
                jsonResponse(
                    """{"category_list":{"categories":[{"id":2,"name":"Tech","slug":"tech"}]}}""",
                ),
            )
            val refreshed = site.boards.getBoardGroups(forceRefresh = true)
            assertEquals("Tech", refreshed.single().title)
            assertEquals("Tech", refreshed.single().boards.single().name)
            assertEquals(refreshed, saved)
            assertEquals("/categories.json", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun rateLimit429_recordsCooldownAndBlocksSubsequentRequests() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val gate = SiteTrafficGate()
            val site = newSite(server, trafficGate = gate)
            server.enqueue(
                MockResponse().setResponseCode(429).setHeader("Retry-After", "7").setBody("{}"),
            )
            val first = runCatching { site.feed.getFeed("latest") }.exceptionOrNull()
            assertTrue("expected RateLimited, got $first", first is ForumError.RateLimited)
            assertEquals(7L, (first as ForumError.RateLimited).retryAfterSeconds)
            assertEquals(testSiteId, first.siteId)
            assertTrue(gate.remainingCooldownSeconds(testSiteId) > 0L)
            assertEquals(1, server.requestCount)

            val second = runCatching { site.feed.getFeed("latest") }.exceptionOrNull()
            assertTrue("expected cooldown RateLimited, got $second", second is ForumError.RateLimited)
            assertTrue((second as ForumError.RateLimited).retryAfterSeconds!! > 0L)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun networkFailure_doesNotLeakUnderlyingIOExceptionMessage() = runTest {
        val sensitive = "sensitive-proxy http://user:pass@10.0.0.1:7890"
        val failingClient = OkHttpClient.Builder()
            .addInterceptor { throw IOException(sensitive) }
            .build()
        val client = DiscourseHttpClient(
            siteId = testSiteId,
            baseUrl = "https://linux.do",
            okHttpClient = failingClient,
            challengeDetector = ChallengeDetector(),
        )
        val error = runCatching { client.get("/latest.json") }.exceptionOrNull()
        assertTrue("expected NetworkFailure, got $error", error is ForumError.NetworkFailure)
        val failure = error as ForumError.NetworkFailure
        assertFalse(failure.message!!.contains("sensitive-proxy"))
        assertFalse(failure.message!!.contains("7890"))
        assertTrue(failure.message!!.contains("网络请求失败"))
        assertTrue(failure.cause is IOException)
    }

    private fun newSite(
        server: MockWebServer,
        postsPerChunk: Int = 20,
        trafficGate: SiteTrafficGate? = null,
        cachedUsernameProvider: (suspend () -> String?)? = null,
        boardGroupsDiskCacheLoad: (suspend () -> List<BoardGroup>?)? = null,
        boardGroupsDiskCacheSave: (suspend (List<BoardGroup>) -> Unit)? = null,
    ): DiscourseForumSite {
        val config = DiscourseSiteConfig(
            siteId = testSiteId,
            displayName = "Discourse Test",
            baseUrl = server.url("/").toString(),
            postsPerChunk = postsPerChunk,
        )
        val store = SiteCookieStore()
        val factory = SiteHttpClientFactory(store, SiteUserAgentProvider())
        return DiscourseForumSite(
            config = config,
            httpClientFactory = factory,
            challengeDetector = ChallengeDetector(),
            cookieStore = store,
            trafficGate = trafficGate,
            cachedUsernameProvider = cachedUsernameProvider,
            boardGroupsDiskCacheLoad = boardGroupsDiskCacheLoad,
            boardGroupsDiskCacheSave = boardGroupsDiskCacheSave,
        )
    }

    private fun jsonResponse(body: String): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(body)
}
