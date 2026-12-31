package me.ghui.v2er.v4.core.forum

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForumApiContractTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `registry routes heterogeneous sites and resolves cross-site urls`() = runTest {
        val v2ex = fakeSite(
            descriptor = SiteDescriptor(
                id = SiteId.V2EX,
                displayName = "V2EX",
                baseUrl = "https://www.v2ex.com",
                engineType = "v2ex-html",
                capabilities = SiteCapabilities(
                    supportsAppendix = true,
                    supportsTags = false,
                    replyPaginationMode = ReplyPaginationMode.PAGE_NUMBER,
                ),
            ),
            urlPrefix = "https://www.v2ex.com/t/",
        )
        val linuxDo = fakeSite(
            descriptor = SiteDescriptor(
                id = SiteId.LINUX_DO,
                displayName = "LINUX DO",
                baseUrl = "https://linux.do",
                engineType = "discourse",
                capabilities = SiteCapabilities(
                    supportsTags = true,
                    supportsReactions = true,
                    supportsQuoteReply = true,
                    supportsFloorJump = true,
                    requiresChallengeBridge = true,
                    replyPaginationMode = ReplyPaginationMode.POST_STREAM,
                ),
            ),
            urlPrefix = "https://linux.do/t/topic/",
        )

        val registry = InMemorySiteRegistry(listOf(v2ex, linuxDo))

        assertEquals(2, registry.sites.size)
        assertTrue(registry.get(SiteId.V2EX).descriptor.capabilities.supportsAppendix)
        assertFalse(registry.get(SiteId.V2EX).descriptor.capabilities.supportsTags)
        assertTrue(registry.get(SiteId.LINUX_DO).descriptor.capabilities.supportsTags)
        assertEquals(
            ReplyPaginationMode.POST_STREAM,
            registry.get(SiteId.LINUX_DO).descriptor.capabilities.replyPaginationMode,
        )

        val resolvedV2ex = registry.resolveUrl("https://www.v2ex.com/t/102400")
        assertEquals(ResolvedSiteLink.Topic(SiteId.V2EX, "102400"), resolvedV2ex)

        val resolvedLinuxDo = registry.resolveUrl("https://linux.do/t/topic/2998703")
        assertEquals(ResolvedSiteLink.Topic(SiteId.LINUX_DO, "2998703"), resolvedLinuxDo)

        assertNull(registry.resolveUrl("https://example.com/unknown"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `registry rejects duplicate site ids`() {
        val first = fakeSite(
            descriptor = SiteDescriptor(
                id = SiteId.V2EX,
                displayName = "V2EX",
                baseUrl = "https://www.v2ex.com",
                engineType = "v2ex-html",
            ),
            urlPrefix = "https://www.v2ex.com/t/",
        )
        InMemorySiteRegistry(listOf(first, first))
    }

    @Test
    fun `content blocks and page cursors round-trip through kotlinx serialization`() {
        val page = TopicDetailPage(
            detail = TopicDetail(
                siteId = SiteId.LINUX_DO,
                id = "2998703",
                title = "多站点原生渲染测试",
                author = AuthorSummary(id = "1", username = "neo"),
                tags = listOf("android", "compose"),
                blocks = listOf(
                    ContentBlock.Heading(2, listOf(InlineSpan.Text("概览"))),
                    ContentBlock.Paragraph(
                        listOf(
                            InlineSpan.Text("访问 "),
                            InlineSpan.Link("Linux.do", "https://linux.do"),
                            InlineSpan.Code("ContentBlock"),
                        ),
                    ),
                    ContentBlock.Quote(
                        author = "alice",
                        floor = 3,
                        blocks = listOf(ContentBlock.Paragraph(listOf(InlineSpan.Text("引用内容")))),
                    ),
                    ContentBlock.Collapsible(
                        summary = "展开详情",
                        blocks = listOf(ContentBlock.CodeBlock("val ok = true", language = "kotlin")),
                    ),
                    ContentBlock.Image(url = "https://linux.do/uploads/demo.png", alt = "demo"),
                    ContentBlock.Divider,
                ),
            ),
            posts = PagedResult(
                items = listOf(
                    PostItem(
                        id = "p-101",
                        floor = 2,
                        author = AuthorSummary(id = "2", username = "bob"),
                        blocks = listOf(ContentBlock.Paragraph(listOf(InlineSpan.Mention("neo")))),
                        replyToFloor = 1,
                        reactions = listOf(ReactionSummary("heart", "赞", 5, reactedByMe = true)),
                    ),
                ),
                nextCursor = PageCursor.PostIds(listOf("p-102", "p-103")),
            ),
            totalFloors = 120,
        )

        val encoded = json.encodeToString(page)
        val decoded = json.decodeFromString<TopicDetailPage>(encoded)

        assertEquals(page, decoded)
        assertTrue(decoded.posts.hasMore)
    }

    private fun fakeSite(
        descriptor: SiteDescriptor,
        urlPrefix: String,
    ): ForumSite = object : ForumSite {
        override val descriptor: SiteDescriptor = descriptor

        override val feed: FeedSource = object : FeedSource {
            override suspend fun getTabs(): List<FeedTab> = listOf(FeedTab("latest", "最新"))
            override suspend fun getFeed(
                tabId: String,
                cursor: PageCursor,
                forceRefresh: Boolean,
            ): PagedResult<TopicCard> = PagedResult(emptyList())
        }

        override val topic: TopicSource = object : TopicSource {
            override suspend fun getTopicDetail(topicId: String, initialFloor: Int?): TopicDetailPage =
                throw UnsupportedOperationException()

            override suspend fun getMorePosts(topicId: String, cursor: PageCursor): PagedResult<PostItem> =
                PagedResult(emptyList())

            override suspend fun reply(draft: ReplyDraft): PostItem = throw UnsupportedOperationException()

            override suspend fun setBookmarked(topicId: String, bookmarked: Boolean): ActionFeedback =
                ActionFeedback(true)

            override suspend fun likeTopic(topicId: String): ActionFeedback = ActionFeedback(true)

            override suspend fun likePost(topicId: String, postId: String): ActionFeedback = ActionFeedback(true)
        }

        override val boards: BoardSource = object : BoardSource {
            override suspend fun getBoardGroups(forceRefresh: Boolean): List<BoardGroup> = emptyList()
            override suspend fun getBoardTopics(
                boardId: String,
                cursor: PageCursor,
                forceRefresh: Boolean,
            ): PagedResult<TopicCard> = PagedResult(emptyList())
        }

        override val auth: AuthSource = object : AuthSource {
            override val loginWebUrl: String = "${descriptor.baseUrl}/login"
            override suspend fun fetchCurrentAccount(): UserAccount? = null
            override suspend fun logout() = Unit
        }

        override fun resolveUrl(url: String): ResolvedSiteLink? {
            if (!url.startsWith(urlPrefix)) return null
            val id = url.removePrefix(urlPrefix).substringBefore('/').trim()
            return id.takeIf { it.isNotEmpty() }?.let { ResolvedSiteLink.Topic(descriptor.id, it) }
        }
    }
}
