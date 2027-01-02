package me.ghui.v2er.v4.site.v2ex

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.ThankResult
import me.ghui.v2er.v3.core.model.TopicActionState
import me.ghui.v2er.v3.core.model.TopicPage
import me.ghui.v2er.v3.core.model.TopicReply
import me.ghui.v2er.v3.core.model.TopicSummary
import me.ghui.v2er.v3.core.network.client.HttpStatusException
import me.ghui.v2er.v3.core.network.thirdparty.SoV2exService
import me.ghui.v2er.v3.core.network.v2ex.ThankOutcome
import me.ghui.v2er.v3.core.network.v2ex.V2exAuthRequiredException
import me.ghui.v2er.v3.core.network.v2ex.V2exHtmlService
import me.ghui.v2er.v4.core.content.HtmlContentParser
import me.ghui.v2er.v4.core.forum.ActionFeedback
import me.ghui.v2er.v4.core.forum.AuthSource
import me.ghui.v2er.v4.core.forum.AuthorSummary
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.BoardRef
import me.ghui.v2er.v4.core.forum.BoardSource
import me.ghui.v2er.v4.core.forum.BookmarkSource
import me.ghui.v2er.v4.core.forum.BoundedMapCache
import org.jsoup.nodes.Element
import me.ghui.v2er.v4.core.forum.ContentBlock
import me.ghui.v2er.v4.core.forum.FeedSource
import me.ghui.v2er.v4.core.forum.FeedTab
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.InlineSpan
import me.ghui.v2er.v4.core.forum.MemberProfile
import me.ghui.v2er.v4.core.forum.MemberSource
import me.ghui.v2er.v4.core.forum.NotificationItem
import me.ghui.v2er.v4.core.forum.NotificationSource
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.PagedResult
import me.ghui.v2er.v4.core.forum.PostItem
import me.ghui.v2er.v4.core.forum.ProfileStat
import me.ghui.v2er.v4.core.forum.ReactionSummary
import me.ghui.v2er.v4.core.forum.ReplyDraft
import me.ghui.v2er.v4.core.forum.ResolvedSiteLink
import me.ghui.v2er.v4.core.forum.SearchQuery
import me.ghui.v2er.v4.core.forum.SearchSort
import me.ghui.v2er.v4.core.forum.SearchSource
import me.ghui.v2er.v4.core.forum.SiteDescriptor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.TopicAppendixBlock
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.TopicDetail
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import me.ghui.v2er.v4.core.forum.TopicInteractionState
import me.ghui.v2er.v4.core.forum.TopicSource
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.ChallengeDetector
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteTrafficGate
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * V2EX 站点适配器：复用既有 HTML 解析服务（[V2exHtmlService]）与搜索服务（[SoV2exService]），
 * 将 V2EX 协议细节（页码、`once`、`tParam`、`starUrl` 等）封装在内部，向上仅暴露
 * `:core:forum-api` 的统一契约模型。
 */
class V2exForumSite(
    httpClientFactory: SiteHttpClientFactory,
    private val cookieStore: SiteCookieStore,
    baseUrl: String = V2exSiteConfig.BASE_URL,
    soV2exEndpointUrl: String = SoV2exService.DEFAULT_ENDPOINT,
    private val challengeDetector: ChallengeDetector = ChallengeDetector(),
    private val trafficGate: SiteTrafficGate? = null,
) : ForumSite {

    private val siteId: SiteId = SiteId.V2EX
    private val baseUrl: String = baseUrl.trimEnd('/')
    private val client: OkHttpClient = httpClientFactory.clientFor(
        siteId = siteId,
        baseUrl = this.baseUrl,
        supportsMirrorRewrite = true,
    )
    private val htmlService: V2exHtmlService = V2exHtmlService(client, this.baseUrl)
    private val soV2exService: SoV2exService = SoV2exService(
        // 第三方搜索服务绝不携带 V2EX 站点 CookieJar 或站点拦截器。
        client = httpClientFactory.publicClient,
        json = Json {
            ignoreUnknownKeys = true
            isLenient = true
        },
        endpointUrl = soV2exEndpointUrl,
    )

    /** 站点私有写操作状态缓存（`once`、`tParam`、收藏状态等），不暴露到契约层。 */
    private val actionStates = BoundedMapCache<TopicActionState>()
    private val actionStateOnceGens = BoundedMapCache<Long>()
    private val opAuthors = BoundedMapCache<String>()
    private val replyIndexes = BoundedMapCache<ReplyIndex>()
    private val writeMutex = kotlinx.coroutines.sync.Mutex()
    private val onceLock = Any()
    private var onceGeneration: Long = 0L
    private var writeProducedOnceValue: String? = null
    @Volatile
    private var latestSessionOnce: String = ""
    private val lastKnownUnreadCount = AtomicInteger(0)
    private val lastUnreadUpdatedAtMs = AtomicLong(0L)

    override val descriptor: SiteDescriptor = V2exSiteConfig.descriptor
    override val feed: FeedSource = V2exFeedSource()
    override val topic: TopicSource = V2exTopicSource()
    override val boards: BoardSource = V2exBoardSource()
    override val search: SearchSource = V2exSearchSource()
    override val members: MemberSource = V2exMemberSource()
    override val notifications: NotificationSource = V2exNotificationSource()
    override val bookmarks: BookmarkSource = V2exBookmarkSource()
    override val auth: AuthSource = V2exAuthSource()

    // ---------------------------------------------------------------------
    // FeedSource
    // ---------------------------------------------------------------------

    private inner class V2exFeedSource : FeedSource {
        override suspend fun getTabs(): List<FeedTab> = V2exSiteConfig.tabs

        override suspend fun getFeed(
            tabId: String,
            cursor: PageCursor,
            forceRefresh: Boolean,
        ): PagedResult<TopicCard> {
            val page = pageFromCursor(cursor, "feed cursor")
            val isRecent = tabId.equals("recent", ignoreCase = true)
            val isFollowing = tabId.equals("members", ignoreCase = true)
            val newsPage = perform {
                when {
                    isRecent -> htmlService.fetchRecentNews(page)
                    isFollowing -> htmlService.fetchFollowingTopics(page)
                    else -> htmlService.fetchHomeNews(HomeTab.fromKey(tabId))
                }
            }
            if (!isFollowing && newsPage.unreadCount > 0) {
                // 首页/最新页解析结果顺带带有未读提醒数，搭便车刷新缓存，避免 getUnreadCount 单独抓首页；
                // 无未读控件（默认 0）时不覆盖缓存，避免匿名浏览首页污染登录后的未读角标。
                rememberUnreadCount(newsPage.unreadCount)
            }
            val supportsPagination = isRecent || isFollowing
            return PagedResult(
                items = newsPage.items.map { it.toTopicCard() },
                nextCursor = if (supportsPagination && newsPage.hasMore && newsPage.items.isNotEmpty()) {
                    PageCursor.PageNumber(page + 1)
                } else {
                    null
                },
                totalCount = newsPage.totalCount.takeIf { it > 0 },
            )
        }
    }

    // ---------------------------------------------------------------------
    // BookmarkSource
    // ---------------------------------------------------------------------

    private inner class V2exBookmarkSource : BookmarkSource {
        override suspend fun getBookmarkedTopics(
            cursor: PageCursor,
            forceRefresh: Boolean,
        ): PagedResult<TopicCard> {
            val page = pageFromCursor(cursor, "bookmark cursor")
            val newsPage = perform { htmlService.fetchStarredTopics(page) }
            return PagedResult(
                items = newsPage.items.map { it.toTopicCard() },
                nextCursor = if (newsPage.hasMore && newsPage.items.isNotEmpty()) {
                    PageCursor.PageNumber(page + 1)
                } else {
                    null
                },
                totalCount = newsPage.totalCount.takeIf { it > 0 },
            )
        }
    }

    // ---------------------------------------------------------------------
    // TopicSource
    // ---------------------------------------------------------------------

    private inner class V2exTopicSource : TopicSource {

        override suspend fun getTopicDetail(topicId: String, initialFloor: Int?): TopicDetailPage {
            val targetPage = initialFloor?.takeIf { it > 0 }?.let { ((it - 1) / REPLIES_PER_PAGE) + 1 } ?: 1
            val dom = perform { htmlService.fetchTopicDom(topicId, targetPage) }
            val page = dom.page
            if (page.isLoginRedirect()) {
                throw ForumError.AuthRequired(siteId)
            }
            val raw = page.detail
            rememberActionState(topicId, page.actionState)
            if (raw.authorName.isNotBlank()) {
                opAuthors[topicId] = raw.authorName
            }
            rememberReplyIndex(topicId, page)

            return withContext(Dispatchers.Default) {
                val appendices = raw.appendices.mapIndexed { idx, appendix ->
                    val appendixEl = dom.appendixElements.getOrNull(idx)
                    TopicAppendixBlock(
                        index = appendix.index.takeIf { it > 0 } ?: (idx + 1),
                        metaLabel = appendix.meta,
                        blocks = parseElementOrHtml(appendixEl, appendix.contentHtml),
                    )
                }
                val noticeMessage = raw.problemTitle.takeIf { it.isNotBlank() }
                    ?: raw.problemTips.joinToString("；").takeIf { it.isNotBlank() }
                val detail = TopicDetail(
                    siteId = siteId,
                    id = raw.id.ifBlank { topicId },
                    title = raw.title,
                    author = authorFromName(raw.authorName, raw.authorAvatar),
                    board = boardRef(raw.nodeName, raw.nodeTitle),
                    createdLabel = raw.createdTime,
                    viewCount = raw.viewCount.takeIf { it > 0 },
                    replyCount = raw.replyCount,
                    likeCount = 0,
                    blocks = parseElementOrHtml(dom.contentElement, raw.contentHtml),
                    appendices = appendices,
                    interaction = TopicInteractionState(
                        isBookmarked = page.actionState.isStarred,
                        isLiked = page.actionState.isThanked,
                        canReply = true,
                        canLike = page.actionState.canSendThanks || page.actionState.once.isNotBlank(),
                        canBookmark = true,
                        canOpenInBrowser = true,
                    ),
                    webUrl = raw.topicUrl.ifBlank {
                        "$baseUrl/t/${raw.id.ifBlank { topicId }}"
                    },
                    noticeMessage = noticeMessage,
                )
                val posts = mapRepliesParallel(page.replies, dom.replyElements, raw.authorName)
                val loadedPage = page.currentPage.coerceAtLeast(targetPage)
                val nextCursor = if (loadedPage < page.totalPages) {
                    PageCursor.PageNumber(loadedPage + 1)
                } else {
                    null
                }
                val totalFloors = raw.replyCount.takeIf { it > 0 } ?: page.replies.size
                TopicDetailPage(
                    detail = detail,
                    posts = PagedResult(
                        items = posts,
                        nextCursor = nextCursor,
                        totalCount = totalFloors,
                    ),
                    totalFloors = totalFloors,
                )
            }
        }

        override suspend fun getMorePosts(topicId: String, cursor: PageCursor): PagedResult<PostItem> {
            val pageNumber = (cursor as? PageCursor.PageNumber)?.page
                ?: throw ForumError.UnsupportedCapability(siteId, "getMorePosts cursor")
            val dom = perform { htmlService.fetchTopicDom(topicId, pageNumber) }
            val page = dom.page
            if (page.isLoginRedirect()) {
                throw ForumError.AuthRequired(siteId)
            }
            mergeActionState(topicId, page, actionStates[topicId])
            val opAuthor = page.detail.authorName.ifBlank { opAuthors[topicId].orEmpty() }
            if (opAuthor.isNotBlank()) {
                opAuthors[topicId] = opAuthor
            }
            rememberReplyIndex(topicId, page)
            val nextCursor = if (pageNumber < page.totalPages) {
                PageCursor.PageNumber(pageNumber + 1)
            } else {
                null
            }
            val items = withContext(Dispatchers.Default) {
                mapRepliesParallel(page.replies, dom.replyElements, opAuthor)
            }
            return PagedResult(
                items = items,
                nextCursor = nextCursor,
                totalCount = page.detail.replyCount.takeIf { it > 0 },
            )
        }

        override suspend fun reply(draft: ReplyDraft): PostItem {
            val content = buildReplyContent(draft)
            val contentHash = sha256Short(content)
            return writeAction("reply:${draft.topicId}:$contentHash") {
                performWithOnceRetry(draft.topicId) { state ->
                    val page = htmlService.replyTopic(draft.topicId, content, state.once)
                    if (page.isLoginRedirect()) {
                        throw ForumError.AuthRequired(siteId)
                    }
                    val problem = page.detail.problemTitle.trim()
                    if (problem.isNotEmpty() || page.detail.problemTips.isNotEmpty()) {
                        val message = problem.ifEmpty { page.detail.problemTips.joinToString("；") }
                        if (isOnceInvalidMessage(message)) throw OnceInvalidMessageException(message)
                        throw ForumError.NetworkFailure(siteId, message)
                    }
                    mergeActionState(draft.topicId, page, state, fromWrite = true)
                    val opAuthor = page.detail.authorName.ifBlank { opAuthors[draft.topicId].orEmpty() }
                    if (opAuthor.isNotBlank()) {
                        opAuthors[draft.topicId] = opAuthor
                    }
                    rememberReplyIndex(draft.topicId, page)
                    page.replies.lastOrNull()?.let { return@performWithOnceRetry it.toPostItem(opAuthor) }
                    val nextFloor = (page.replies.maxOfOrNull { it.floor } ?: 0) + 1
                    PostItem(
                        id = "posted_${draft.topicId}_${System.nanoTime()}",
                        floor = nextFloor,
                        author = authorFromName(UNKNOWN_USERNAME),
                        blocks = listOf(
                            ContentBlock.Paragraph(listOf(InlineSpan.Text(content))),
                        ),
                    )
                }
            }
        }

        override suspend fun setBookmarked(topicId: String, bookmarked: Boolean): ActionFeedback =
            writeAction("bookmark:$topicId:$bookmarked") {
                performWithOnceRetry(topicId) { state ->
                    val page = if (bookmarked) {
                        htmlService.starTopic(topicId, state.once)
                    } else {
                        htmlService.unstarTopic(topicId, state.once)
                    }
                    if (page.isLoginRedirect()) {
                        throw ForumError.AuthRequired(siteId)
                    }
                    val problem = page.detail.problemTitle.trim()
                    if (problem.isNotEmpty() || page.detail.problemTips.isNotEmpty()) {
                        val message = problem.ifEmpty { page.detail.problemTips.joinToString("；") }
                        if (isOnceInvalidMessage(message)) throw OnceInvalidMessageException(message)
                        return@performWithOnceRetry ActionFeedback(
                            success = false,
                            message = message,
                        )
                    }
                    mergeActionState(topicId, page, state, fromWrite = true)
                    // 核验服务端回包里的收藏状态，避免 once 静默失效跳转原帖被误判为收藏成功。
                    val hasStarControls = !page.actionState.starUrl.isNullOrBlank() ||
                        !page.actionState.unstarUrl.isNullOrBlank()
                    if (hasStarControls && page.actionState.isStarred != bookmarked) {
                        throw OnceInvalidMessageException(
                            if (bookmarked) "收藏未生效" else "取消收藏未生效",
                        )
                    }
                    ActionFeedback(
                        success = true,
                        message = if (bookmarked) "已收藏" else "已取消收藏",
                    )
                }
            }

        override suspend fun likeTopic(topicId: String): ActionFeedback =
            thankTarget(
                actionKey = "thank:topic:$topicId",
                topicId = topicId,
                markThanked = true,
            ) { once -> htmlService.thankTopicOutcome(topicId, once) }

        override suspend fun likePost(topicId: String, postId: String): ActionFeedback =
            thankTarget(
                actionKey = "thank:post:$topicId:$postId",
                topicId = topicId,
                markThanked = false,
            ) { once -> htmlService.thankReplyOutcome(postId, once) }

        private suspend fun thankTarget(
            actionKey: String,
            topicId: String,
            markThanked: Boolean,
            request: suspend (once: String) -> ThankOutcome,
        ): ActionFeedback = writeAction(actionKey) {
            performWithOnceRetry(topicId) { state ->
                val outcome = request(state.once)
                if (outcome.result.success) {
                    applyThankOutcome(topicId, outcome, markThanked = markThanked)
                    return@performWithOnceRetry ActionFeedback(success = true, message = "已感谢")
                }
                if (isOnceInvalidMessage(outcome.result.message)) {
                    throw OnceInvalidMessageException(outcome.result.message)
                }
                toFailureFeedback(outcome.result)
            }
        }
    }

    // ---------------------------------------------------------------------
    // BoardSource
    // ---------------------------------------------------------------------

    private inner class V2exBoardSource : BoardSource {
        override suspend fun getBoardGroups(forceRefresh: Boolean): List<BoardGroup> {
            val groups = perform { htmlService.fetchNodeNav() }
            return groups.map { group ->
                BoardGroup(
                    title = group.category,
                    boards = group.nodes.map { node ->
                        BoardRef(id = node.name, name = node.title)
                    },
                )
            }
        }

        override suspend fun getBoardTopics(
            boardId: String,
            cursor: PageCursor,
            forceRefresh: Boolean,
        ): PagedResult<TopicCard> {
            val pageNumber = pageFromCursor(cursor, "board cursor")
            val nodePage = perform { htmlService.fetchNodeTopics(boardId, pageNumber) }
            val items = nodePage.items.map { it.toTopicCard(fallbackBoardId = boardId) }
            return PagedResult(
                items = items,
                nextCursor = if (nodePage.hasMore && items.isNotEmpty()) PageCursor.PageNumber(pageNumber + 1) else null,
                totalCount = nodePage.totalTopics.takeIf { it > 0 },
            )
        }
    }

    // ---------------------------------------------------------------------
    // SearchSource
    // ---------------------------------------------------------------------

    private inner class V2exSearchSource : SearchSource {
        override suspend fun search(query: SearchQuery, cursor: PageCursor): PagedResult<TopicCard> {
            val pageNumber = pageFromCursor(cursor, "search cursor")
            val keyword = query.keyword.trim()
            if (keyword.isEmpty()) {
                return PagedResult(items = emptyList(), nextCursor = null, totalCount = 0)
            }
            val from = (pageNumber - 1) * SEARCH_PAGE_SIZE
            val sort = if (query.sort == SearchSort.LATEST) "created" else "sumup"
            // 第三方 SoV2ex 请求独立隔离，不经过 V2EX perform{}，避免第三方 429/401/CF 盾污染 V2EX 整站冷却或登录态。
            val result = try {
                soV2exService.search(
                    keyword = keyword,
                    from = from,
                    sort = sort,
                    node = query.boardId,
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: HttpStatusException) {
                val msg = if (e.code == 429 || e.code == 503) {
                    "搜索服务暂时繁忙，请稍后重试"
                } else {
                    "搜索请求失败: HTTP ${e.code}"
                }
                throw ForumError.NetworkFailure(siteId, msg, e)
            } catch (e: Exception) {
                throw ForumError.NetworkFailure(siteId, "搜索服务暂时不可用，请稍后重试", e)
            }
            val items = result.hits.map { hit ->
                // SoV2ex 返回的 node 可能是纯数字节点 ID，无法直接拼入 V2EX `/go/{name}` 路径。
                val validBoardSlug = hit.nodeId.takeIf { it.isNotBlank() && !it.all(Char::isDigit) }
                TopicCard(
                    siteId = siteId,
                    id = hit.id,
                    title = hit.title,
                    author = authorFromName(hit.member),
                    board = validBoardSlug?.let { BoardRef(id = it, name = it) },
                    replyCount = hit.replies.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                    lastActivityLabel = hit.created,
                    excerpt = hit.content.takeIf { it.isNotBlank() },
                    webUrl = "$baseUrl/t/${hit.id}",
                )
            }
            val nextCursor = if (result.total > pageNumber * SEARCH_PAGE_SIZE && items.isNotEmpty()) {
                PageCursor.PageNumber(pageNumber + 1)
            } else {
                null
            }
            return PagedResult(
                items = items,
                nextCursor = nextCursor,
                totalCount = result.total.takeIf { it > 0 },
            )
        }
    }

    // ---------------------------------------------------------------------
    // MemberSource
    // ---------------------------------------------------------------------

    private inner class V2exMemberSource : MemberSource {
        override suspend fun getMemberProfile(usernameOrId: String): MemberProfile {
            val profile = perform { htmlService.fetchUserProfile(usernameOrId) }
            val username = profile.username.ifBlank { usernameOrId }
            val author = AuthorSummary(
                id = profile.userId.ifBlank { username },
                username = username,
                displayName = username,
                avatarUrl = profile.avatar,
            )
            val bio = profile.bio.ifBlank { profile.tagline }.ifBlank { profile.description }
            val stats = buildList {
                if (profile.isOnline) {
                    add(ProfileStat(label = "状态", value = "在线"))
                }
                profile.location.takeIf { it.isNotBlank() }?.let {
                    add(ProfileStat(label = "城市", value = it))
                }
                profile.website.takeIf { it.isNotBlank() }?.let {
                    add(ProfileStat(label = "网站", value = it))
                }
                add(ProfileStat(label = "主题", value = profile.topics.size.toString()))
                add(ProfileStat(label = "回复", value = profile.replies.size.toString()))
            }
            val recentTopics = profile.topics.map { item ->
                TopicCard(
                    siteId = siteId,
                    id = item.id,
                    title = item.title,
                    author = authorFromName(
                        item.authorName.ifBlank { username },
                        profile.avatar,
                    ),
                    board = boardRef(item.nodeName, item.nodeTitle),
                    replyCount = item.replyCount,
                    lastActivityLabel = item.time,
                    webUrl = normalizeSiteUrl(item.link, "$baseUrl/t/${item.id}"),
                )
            }
            return MemberProfile(
                siteId = siteId,
                author = author,
                bio = bio,
                joinedLabel = formatJoined(profile.createdEpochSeconds),
                stats = stats,
                recentTopics = recentTopics,
                webUrl = "$baseUrl/member/$username",
            )
        }
    }

    // ---------------------------------------------------------------------
    // NotificationSource
    // ---------------------------------------------------------------------

    private inner class V2exNotificationSource : NotificationSource {
        override suspend fun getNotifications(cursor: PageCursor): PagedResult<NotificationItem> {
            val pageNumber = pageFromCursor(cursor, "notifications cursor")
            val page = perform { htmlService.fetchNotifications(pageNumber) }
            val items = page.items.map { item ->
                val targetFloor = parseReplyFloor(item.topicLink.substringAfter('#', ""))
                    ?.takeIf { it > 0 }
                NotificationItem(
                    id = item.id,
                    title = item.title.ifBlank { "通知" },
                    excerpt = stripHtml(item.contentHtml),
                    actorName = item.senderName,
                    actorAvatarUrl = item.senderAvatar,
                    createdLabel = item.time,
                    isRead = false,
                    targetTopicId = item.topicId.takeIf { it.isNotBlank() },
                    targetFloor = targetFloor,
                    webUrl = item.topicLink,
                )
            }
            if (cursor == PageCursor.Initial) {
                // 打开通知页即视为已查看，将未读数置 0 并刷新时间戳，
                // 避免随后的 getUnreadCount() 立即抓取整页首页。
                rememberUnreadCount(0)
            }
            return PagedResult(
                items = items,
                nextCursor = if (page.hasMore && items.isNotEmpty()) PageCursor.PageNumber(pageNumber + 1) else null,
                totalCount = page.totalCount.takeIf { it > 0 },
            )
        }

        override suspend fun getUnreadCount(): Int {
            val now = System.currentTimeMillis()
            val lastUpdated = lastUnreadUpdatedAtMs.get()
            if (lastUpdated > 0L && now >= lastUpdated && now - lastUpdated < UNREAD_CACHE_COOLDOWN_MS) {
                return lastKnownUnreadCount.get()
            }
            val page = perform { htmlService.fetchHomeNews(HomeTab.ALL) }
            rememberUnreadCount(page.unreadCount)
            return page.unreadCount
        }
    }

    // ---------------------------------------------------------------------
    // AuthSource
    // ---------------------------------------------------------------------

    private inner class V2exAuthSource : AuthSource {
        override val loginWebUrl: String = "$baseUrl/signin"

        override suspend fun fetchCurrentAccount(): UserAccount? {
            val info = try {
                perform { htmlService.fetchDailyCheckInInfo() }
            } catch (_: ForumError.AuthRequired) {
                return null
            } catch (_: ForumError.NotFound) {
                return null
            }
            val username = info.username.trim()
            if (username.isEmpty()) return null
            return UserAccount(
                siteId = siteId,
                userId = username,
                username = username,
                displayName = username,
                avatarUrl = info.avatar,
                unreadNotifications = 0,
            )
        }

        override suspend fun logout() {
            synchronized(onceLock) {
                onceGeneration++
                actionStates.clear()
                actionStateOnceGens.clear()
                latestSessionOnce = ""
                writeProducedOnceValue = null
            }
            opAuthors.clear()
            replyIndexes.clear()
            lastKnownUnreadCount.set(0)
            lastUnreadUpdatedAtMs.set(0L)
            cookieStore.clearSite(siteId)
        }
    }

    // ---------------------------------------------------------------------
    // Link resolution
    // ---------------------------------------------------------------------

    override fun resolveUrl(url: String): ResolvedSiteLink? {
        val parsed = url.trim().toHttpUrlOrNull() ?: return null
        val host = parsed.host.lowercase(Locale.ROOT)
        if (!isSupportedLinkHost(host)) return null
        val segments = parsed.pathSegments.filter { it.isNotBlank() }
        if (segments.isEmpty()) return null
        return when (segments[0].lowercase(Locale.ROOT)) {
            "t" -> {
                val topicId = segments.getOrNull(1)
                    ?.takeIf { it.isNotBlank() && it.all { ch -> ch.isDigit() } && it.toLongOrNull() != null }
                    ?: return null
                val floor = (parseReplyFloor(parsed.fragment) ?: segments.getOrNull(2)?.toIntOrNull())
                    ?.takeIf { it > 0 }
                ResolvedSiteLink.Topic(siteId = siteId, topicId = topicId, floor = floor)
            }
            "go" -> {
                val node = segments.getOrNull(1)
                    ?.takeIf { isValidPathSegment(it) }
                    ?: return null
                ResolvedSiteLink.Board(siteId = siteId, boardId = node)
            }
            "member" -> {
                val username = segments.getOrNull(1)
                    ?.takeIf { isValidPathSegment(it) }
                    ?: return null
                ResolvedSiteLink.Member(siteId = siteId, usernameOrId = username)
            }
            else -> null
        }
    }

    // ---------------------------------------------------------------------
    // Internal state helpers
    // ---------------------------------------------------------------------

    private fun sha256Short(raw: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { b -> "%02x".format(b) }
    }

    private fun rememberActionState(
        topicId: String,
        state: TopicActionState,
        fromWrite: Boolean = false,
    ) {
        synchronized(onceLock) {
            actionStates[topicId] = state
            if (state.once.isNotBlank()) {
                latestSessionOnce = state.once
                actionStateOnceGens[topicId] = onceGeneration
                if (fromWrite) {
                    writeProducedOnceValue = state.once
                }
            }
        }
    }

    private suspend fun requireActionState(topicId: String): TopicActionState {
        synchronized(onceLock) {
            val cached = actionStates[topicId]
            val sessionOnce = latestSessionOnce
            val cachedOnceValid = actionStateOnceGens[topicId] == onceGeneration
            if (cached != null) {
                val effectiveOnce = sessionOnce.ifBlank { if (cachedOnceValid) cached.once else "" }
                if (effectiveOnce.isNotBlank()) {
                    return if (effectiveOnce == cached.once) cached else cached.copy(once = effectiveOnce)
                }
            }
        }
        val page = perform { htmlService.fetchTopic(topicId, 1) }
        if (page.isLoginRedirect()) {
            throw ForumError.AuthRequired(siteId)
        }
        rememberActionState(topicId, page.actionState)
        if (page.detail.authorName.isNotBlank()) {
            opAuthors[topicId] = page.detail.authorName
        }
        rememberReplyIndex(topicId, page)
        val state = page.actionState
        if (state.once.isBlank()) {
            throw ForumError.AuthRequired(siteId)
        }
        return state
    }

    private fun rememberReplyIndex(topicId: String, page: TopicPage) {
        val index = replyIndexes.computeIfAbsent(topicId) { ReplyIndex() }
        for (reply in page.replies) {
            if (reply.authorName.isNotBlank()) {
                index.authors[reply.floor] = reply.authorName
            }
            if (reply.id.isNotBlank()) {
                index.floorsByPostId[reply.id] = reply.floor
            }
        }
    }

    private fun buildReplyContent(draft: ReplyDraft): String {
        if (draft.content.trimStart().startsWith("@")) return draft.content
        val index = replyIndexes[draft.topicId]
        val floor = draft.replyToFloor
            ?: draft.replyToPostId?.let { postId -> index?.floorsByPostId?.get(postId) }
            ?: return draft.content
        val author = index?.authors?.get(floor)?.takeIf { it.isNotBlank() }
        val prefix = if (author != null) "@$author #$floor " else "#$floor "
        return prefix + draft.content
    }

    private fun mergeActionState(
        topicId: String,
        page: TopicPage,
        previous: TopicActionState?,
        fromWrite: Boolean = false,
    ) {
        val incoming = page.actionState
        val merged = if (previous == null) {
            incoming
        } else {
            incoming.copy(tParam = incoming.tParam.ifBlank { previous.tParam })
        }
        rememberActionState(topicId, merged, fromWrite = fromWrite)
    }

    /**
     * 登录页（如会话过期后跟随 302 到 `/signin`）也可能带有 `input[name=once]` 与 `h1`，
     * 因此不能用 `once` 是否为空判断；这里以「既无作者/创建时间、也无回复与收藏操作链接，
     * 且页面呈现登录表单特征」作为登录跳转特征，避免把登录表单的 `once` 写入话题缓存，
     * 也避免把稀疏话题页误判为未登录。
     */
    private fun TopicPage.isLoginRedirect(): Boolean {
        if (detail.problemTitle.isNotBlank() || detail.problemTips.isNotEmpty()) return false
        if (detail.authorName.isNotBlank() || detail.createdTime.isNotBlank()) return false
        if (replies.isNotEmpty()) return false
        if (!actionState.starUrl.isNullOrBlank() || !actionState.unstarUrl.isNullOrBlank()) return false
        val title = detail.title.lowercase(Locale.ROOT)
        val content = detail.contentHtml.lowercase(Locale.ROOT)
        return title.contains("sign in") ||
            title.contains("log in") ||
            title.contains("登录") ||
            content.contains("/signin") ||
            content.contains("/2fa")
    }

    private fun toFailureFeedback(result: ThankResult): ActionFeedback {
        val code = HTTP_CODE_REGEX.find(result.message)?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (code == 401 || code == 403) {
            throw ForumError.AuthRequired(siteId)
        }
        return ActionFeedback(success = false, message = sanitizeServerMessage(result.message))
    }

    /**
     * 只透出受控的服务端错误信息，禁止把原始 HTML / 响应体（可能含 `once` 等私有令牌）
     * 带入公开的 [ActionFeedback] 模型。
     */
    private fun sanitizeServerMessage(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ACTION_FAILED_MESSAGE
        if (trimmed.startsWith("{")) {
            val extracted = JSON_MESSAGE_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.trim()
            return extracted?.takeIf { it.isNotEmpty() }?.take(MAX_SERVER_MESSAGE_LENGTH)
                ?: ACTION_FAILED_MESSAGE
        }
        if (trimmed.any { it == '<' || it == '>' }) return ACTION_FAILED_MESSAGE
        if (trimmed.contains("once=", ignoreCase = true)) return ACTION_FAILED_MESSAGE
        return trimmed.take(MAX_SERVER_MESSAGE_LENGTH)
    }

    // ---------------------------------------------------------------------
    // Mapping helpers
    // ---------------------------------------------------------------------

    private fun parseElementOrHtml(element: Element?, html: String): List<ContentBlock> =
        if (element != null) {
            HtmlContentParser.parseElement(element, baseUrl)
        } else {
            HtmlContentParser.parse(html, baseUrl)
        }

    private suspend fun mapRepliesParallel(
        replies: List<TopicReply>,
        elements: List<Element?>,
        opAuthor: String,
    ): List<PostItem> {
        if (replies.size <= PARALLEL_PARSE_THRESHOLD) {
            return replies.mapIndexed { idx, reply ->
                reply.toPostItem(opAuthor, elements.getOrNull(idx))
            }
        }
        val chunkSize = (replies.size + 3) / 4
        return coroutineScope {
            replies.indices.chunked(chunkSize).map { range ->
                async(Dispatchers.Default) {
                    range.map { idx -> replies[idx].toPostItem(opAuthor, elements.getOrNull(idx)) }
                }
            }.awaitAll().flatten()
        }
    }

    private fun TopicReply.toPostItem(opAuthor: String, contentElement: Element? = null): PostItem {
        val name = authorName.ifBlank { UNKNOWN_USERNAME }
        return PostItem(
            id = id,
            floor = floor,
            author = AuthorSummary(
                id = name,
                username = name,
                displayName = name,
                avatarUrl = authorAvatar,
            ),
            createdLabel = time,
            blocks = parseElementOrHtml(contentElement, contentHtml),
            isOp = authorName.isNotBlank() &&
                opAuthor.isNotBlank() &&
                authorName.equals(opAuthor, ignoreCase = true),
            likeCount = thanksCount,
            isLiked = isThanked,
            reactions = if (thanksCount > 0 || isThanked) {
                listOf(
                    ReactionSummary(
                        key = "thanks",
                        label = "感谢",
                        count = thanksCount,
                        reactedByMe = isThanked,
                    ),
                )
            } else {
                emptyList()
            },
        )
    }

    private fun TopicSummary.toTopicCard(fallbackBoardId: String? = null): TopicCard {
        val board = boardRef(nodeName, nodeTitle)
            ?: fallbackBoardId?.takeIf { it.isNotBlank() }?.let { BoardRef(id = it, name = it) }
        return TopicCard(
            siteId = siteId,
            id = id,
            title = title,
            author = authorFromName(authorName, authorAvatar),
            board = board,
            replyCount = replyCount,
            lastActivityLabel = lastReplyTime,
            lastReplyAuthor = lastReplyAuthor.takeIf { it.isNotBlank() },
            webUrl = topicUrl.ifBlank { "$baseUrl/t/$id" },
        )
    }

    private fun authorFromName(username: String, avatarUrl: String = ""): AuthorSummary {
        val name = username.ifBlank { UNKNOWN_USERNAME }
        return AuthorSummary(
            id = name,
            username = name,
            displayName = name,
            avatarUrl = avatarUrl,
        )
    }

    private fun boardRef(nodeName: String, nodeTitle: String): BoardRef? {
        if (nodeName.isBlank() && nodeTitle.isBlank()) return null
        val id = nodeName.ifBlank { nodeTitle }
        return BoardRef(id = id, name = nodeTitle.ifBlank { nodeName })
    }

    private fun pageFromCursor(cursor: PageCursor, capability: String): Int = when (cursor) {
        PageCursor.Initial -> 1
        is PageCursor.PageNumber -> cursor.page
        else -> throw ForumError.UnsupportedCapability(siteId, capability)
    }

    private fun parseReplyFloor(fragment: String?): Int? {
        if (fragment.isNullOrBlank()) return null
        val match = REPLY_FRAGMENT_REGEX.matchEntire(fragment.trim()) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    private fun normalizeSiteUrl(raw: String, fallback: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.isEmpty() -> fallback
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("/") -> "$baseUrl$trimmed"
            else -> "$baseUrl/$trimmed"
        }
    }

    private fun formatJoined(epochSeconds: Long): String {
        if (epochSeconds <= 0L) return ""
        return runCatching {
            java.time.Instant.ofEpochSecond(epochSeconds)
                .atZone(java.time.ZoneId.systemDefault())
                .toLocalDate()
                .toString()
        }.getOrDefault("")
    }

    private fun stripHtml(raw: String): String {
        if (raw.isBlank()) return ""
        return raw.replace(HTML_TAG_REGEX, " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    private suspend fun <T> performWithOnceRetry(
        topicId: String,
        block: suspend (TopicActionState) -> T,
    ): T {
        writeMutex.withLock {
            var attempt = 0
            while (true) {
                val state = if (attempt == 0) {
                    requireActionState(topicId)
                } else {
                    synchronized(onceLock) {
                        onceGeneration++
                        latestSessionOnce = ""
                        actionStates.remove(topicId)
                        actionStateOnceGens.remove(topicId)
                    }
                    requireActionState(topicId)
                }
                val genBeforeBlock = synchronized(onceLock) {
                    latestSessionOnce = ""
                    writeProducedOnceValue = null
                    onceGeneration
                }
                try {
                    val result = block(state)
                    // 写操作成功消耗了本次 once：推进代际使其他话题缓存的旧 once 失效；
                    // 若期间发生过并发登出（onceGeneration 已变化），放弃回写以避免旧会话 once 复活。
                    synchronized(onceLock) {
                        val produced = writeProducedOnceValue
                        writeProducedOnceValue = null
                        if (onceGeneration != genBeforeBlock) {
                            latestSessionOnce = ""
                            actionStateOnceGens.remove(topicId)
                        } else {
                            val nextGen = ++onceGeneration
                            if (!produced.isNullOrBlank()) {
                                latestSessionOnce = produced
                                actionStateOnceGens[topicId] = nextGen
                            } else {
                                actionStateOnceGens.remove(topicId)
                                latestSessionOnce = ""
                            }
                        }
                    }
                    return result
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ForumError) {
                    throw e
                } catch (e: OnceInvalidMessageException) {
                    if (attempt == 0) {
                        attempt++
                        continue
                    }
                    throw ForumError.NetworkFailure(siteId, e.message ?: ACTION_FAILED_MESSAGE, e)
                } catch (e: IOException) {
                    if (attempt == 0 && isOnceRetryableIoFailure(e)) {
                        attempt++
                        continue
                    }
                    throw mapIoFailure(e)
                } catch (e: Exception) {
                    throw ForumError.NetworkFailure(
                        siteId,
                        e.message ?: "请求失败",
                        e,
                    )
                }
            }
        }
    }

    private fun applyThankOutcome(
        topicId: String,
        outcome: ThankOutcome,
        markThanked: Boolean,
    ) {
        val nextOnce = outcome.nextOnce?.takeIf { it.isNotBlank() }.orEmpty()
        synchronized(onceLock) {
            latestSessionOnce = nextOnce
            if (nextOnce.isNotBlank()) {
                actionStateOnceGens[topicId] = onceGeneration
                writeProducedOnceValue = nextOnce
            } else {
                actionStateOnceGens.remove(topicId)
            }
            actionStates.computeIfPresent(topicId) { _, cached ->
                cached.copy(
                    once = nextOnce,
                    isThanked = cached.isThanked || markThanked,
                )
            }
        }
    }

    private fun isOnceRetryableIoFailure(e: IOException): Boolean {
        if (e is V2exAuthRequiredException) return false
        if (e !is HttpStatusException) return false
        if (challengeDetector.isCloudflareChallenge(e.code, e.headers, e.body)) return false
        return e.code == 403 || isOnceInvalidMessage(e.body)
    }

    private fun isOnceInvalidMessage(message: String): Boolean {
        val trimmed = message.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.any { it == '<' || it == '>' }) return false
        val lower = trimmed.lowercase(Locale.ROOT)
        if (lower.contains("http 403")) return true
        if (trimmed.startsWith("{")) {
            val extracted = JSON_MESSAGE_REGEX.find(trimmed)
                ?.groupValues
                ?.getOrNull(1)
                ?.lowercase(Locale.ROOT)
                ?: lower
            if (extracted.contains("once") || ONCE_INVALID_MARKERS.any { extracted.contains(it) }) {
                return true
            }
        }
        return lower.contains("once") || ONCE_INVALID_MARKERS.any { lower.contains(it) }
    }

    private fun isSupportedLinkHost(host: String): Boolean =
        SUPPORTED_LINK_HOSTS.any { domain -> host == domain || host.endsWith(".$domain") }

    private fun isValidPathSegment(segment: String): Boolean =
        segment.isNotBlank() &&
            !segment.contains('/') &&
            !segment.contains('\\') &&
            !segment.contains('?') &&
            !segment.contains('#') &&
            !segment.contains("..")

    private fun rememberUnreadCount(count: Int) {
        lastKnownUnreadCount.set(count.coerceAtLeast(0))
        lastUnreadUpdatedAtMs.set(System.currentTimeMillis())
    }

    private suspend fun <T> perform(block: suspend () -> T): T {
        val gate = trafficGate ?: return performRaw(block)
        gate.checkNotCoolingDown(siteId)
        return gate.withReadPermit(siteId) {
            val result = performRaw(block)
            gate.recordSuccess(siteId)
            result
        }
    }

    private suspend fun <T> performRaw(block: suspend () -> T): T {
        try {
            return block()
        } catch (e: ForumError) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw mapIoFailure(e)
        } catch (e: Exception) {
            throw ForumError.NetworkFailure(
                siteId,
                e.message ?: "请求失败",
                e,
            )
        }
    }

    private suspend fun <T> writeAction(actionKey: String, block: suspend () -> T): T {
        val gate = trafficGate ?: return block()
        gate.checkNotCoolingDown(siteId)
        return gate.withWriteAction(siteId, actionKey) {
            val result = block()
            gate.recordSuccess(siteId)
            result
        }
    }

    private fun mapIoFailure(e: IOException): ForumError {
        if (e is V2exAuthRequiredException) {
            return ForumError.AuthRequired(siteId)
        }
        if (e is HttpStatusException) {
            if (challengeDetector.isCloudflareChallenge(e.code, e.headers, e.body)) {
                return ForumError.ChallengeRequired(
                    siteId = siteId,
                    challengeUrl = e.url,
                    reason = "需要 Cloudflare 安全验证",
                )
            }
            return when (e.code) {
                401, 403 -> ForumError.AuthRequired(siteId)
                404 -> ForumError.NotFound(siteId, e.url)
                429, 503 -> {
                    val retryAfter = parseRetryAfterSeconds(e.headers)
                    val cooldown = trafficGate?.recordRateLimit(siteId, retryAfter) ?: retryAfter
                    ForumError.RateLimited(siteId, cooldown)
                }
                else -> ForumError.NetworkFailure(
                    siteId,
                    "网络请求失败: HTTP ${e.code}",
                    e,
                )
            }
        }
        val message = e.message.orEmpty()
        val code = HTTP_CODE_REGEX.find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()
        return when (code) {
            401, 403 -> ForumError.AuthRequired(siteId)
            404 -> ForumError.NotFound(siteId, message)
            429, 503 -> {
                val retryAfter = parseRetryAfterSecondsFromMessage(message)
                val cooldown = trafficGate?.recordRateLimit(siteId, retryAfter) ?: retryAfter
                ForumError.RateLimited(siteId, cooldown)
            }
            else -> ForumError.NetworkFailure(
                siteId,
                "网络请求失败，请检查网络连接",
                e,
            )
        }
    }

    private fun parseRetryAfterSeconds(headers: Map<String, String>): Long? =
        SiteTrafficGate.parseRetryAfterSeconds(headers)

    private fun parseRetryAfterSecondsFromMessage(message: String): Long? {
        RETRY_AFTER_MESSAGE_REGEX.find(message)?.groupValues?.getOrNull(1)?.toLongOrNull()
            ?.takeIf { it >= 0L }
            ?.let { return it }
        return null
    }

    private class OnceInvalidMessageException(message: String) : Exception(message)

    private companion object {
        const val UNKNOWN_USERNAME = "unknown"
        const val REPLIES_PER_PAGE = 100
        const val SEARCH_PAGE_SIZE = 10
        const val ACTION_FAILED_MESSAGE = "操作失败"
        const val MAX_SERVER_MESSAGE_LENGTH = 120
        const val UNREAD_CACHE_COOLDOWN_MS = 300_000L
        const val PARALLEL_PARSE_THRESHOLD = 24

        val SUPPORTED_LINK_HOSTS = setOf(
            "v2ex.com",
            "v2ex.co",
        )
        val HTTP_CODE_REGEX = Regex("HTTP\\s+(\\d{3})")
        val RETRY_AFTER_MESSAGE_REGEX = Regex("retry[-_\\s]?after[:=\\s]+(\\d+)", RegexOption.IGNORE_CASE)
        val REPLY_FRAGMENT_REGEX = Regex("reply(\\d+)")
        val HTML_TAG_REGEX = Regex("<[^>]+>")
        val WHITESPACE_REGEX = Regex("\\s+")
        val JSON_MESSAGE_REGEX = Regex("\"message\"\\s*:\\s*\"([^\"]+)\"")
        val ONCE_INVALID_MARKERS = listOf(
            "invalid request",
            "invalid once",
            "bad once",
            "once invalid",
            "无效的请求",
            "页面已过期",
            "请刷新",
        )
    }
}

private class ReplyIndex {
    val authors = ConcurrentHashMap<Int, String>()
    val floorsByPostId = ConcurrentHashMap<String, Int>()
}
