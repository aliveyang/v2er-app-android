package me.ghui.v2er.v4.engine.discourse

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.ghui.v2er.v4.core.content.HtmlContentParser
import me.ghui.v2er.v4.core.forum.ActionFeedback
import me.ghui.v2er.v4.core.forum.AuthorSummary
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.BoardRef
import me.ghui.v2er.v4.core.forum.BoardSource
import me.ghui.v2er.v4.core.forum.BookmarkSource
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
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.TopicDetail
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import me.ghui.v2er.v4.core.forum.TopicInteractionState
import me.ghui.v2er.v4.core.forum.TopicSource
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.forum.AuthSource
import me.ghui.v2er.v4.core.network.ChallengeDetector
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteTrafficGate
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Fully generic Discourse protocol engine. Implements every [ForumSite] sub-source purely on top
 * of the public Discourse JSON API so any Discourse instance can be plugged in via
 * [DiscourseSiteConfig].
 */
class DiscourseForumSite(
    val config: DiscourseSiteConfig,
    private val http: DiscourseHttpClient,
    private val cookieStore: SiteCookieStore,
    trafficGate: SiteTrafficGate? = null,
    private val cachedUsernameProvider: (suspend () -> String?)? = null,
    private val boardGroupsDiskCacheLoad: (suspend () -> List<BoardGroup>?)? = null,
    private val boardGroupsDiskCacheSave: (suspend (List<BoardGroup>) -> Unit)? = null,
    baseOkHttpClient: OkHttpClient? = null,
) : ForumSite {

    init {
        http.attachTrafficGate(trafficGate)
    }

    constructor(
        config: DiscourseSiteConfig,
        httpClientFactory: SiteHttpClientFactory,
        challengeDetector: ChallengeDetector,
        cookieStore: SiteCookieStore,
        trafficGate: SiteTrafficGate? = null,
        cachedUsernameProvider: (suspend () -> String?)? = null,
        boardGroupsDiskCacheLoad: (suspend () -> List<BoardGroup>?)? = null,
        boardGroupsDiskCacheSave: (suspend (List<BoardGroup>) -> Unit)? = null,
    ) : this(
        config = config,
        httpClient = httpClientFactory.clientFor(config.siteId, config.normalizedBaseUrl),
        challengeDetector = challengeDetector,
        cookieStore = cookieStore,
        trafficGate = trafficGate,
        cachedUsernameProvider = cachedUsernameProvider,
        boardGroupsDiskCacheLoad = boardGroupsDiskCacheLoad,
        boardGroupsDiskCacheSave = boardGroupsDiskCacheSave,
    )

    private constructor(
        config: DiscourseSiteConfig,
        httpClient: OkHttpClient,
        challengeDetector: ChallengeDetector,
        cookieStore: SiteCookieStore,
        trafficGate: SiteTrafficGate?,
        cachedUsernameProvider: (suspend () -> String?)?,
        boardGroupsDiskCacheLoad: (suspend () -> List<BoardGroup>?)?,
        boardGroupsDiskCacheSave: (suspend (List<BoardGroup>) -> Unit)?,
    ) : this(
        config = config,
        http = DiscourseHttpClient(
            siteId = config.siteId,
            baseUrl = config.normalizedBaseUrl,
            okHttpClient = httpClient,
            challengeDetector = challengeDetector,
            trafficGate = trafficGate,
        ),
        cookieStore = cookieStore,
        trafficGate = trafficGate,
        cachedUsernameProvider = cachedUsernameProvider,
        boardGroupsDiskCacheLoad = boardGroupsDiskCacheLoad,
        boardGroupsDiskCacheSave = boardGroupsDiskCacheSave,
        baseOkHttpClient = httpClient,
    )

    private val baseUrl: String = config.normalizedBaseUrl
    private val siteId = config.siteId

    override val descriptor: SiteDescriptor = config.toSiteDescriptor()

    override val feed: FeedSource = DiscourseFeedSource()
    override val topic: TopicSource = DiscourseTopicSource()
    override val boards: BoardSource = DiscourseBoardSource()
    override val search: SearchSource = DiscourseSearchSource()
    override val members: MemberSource = DiscourseMemberSource()
    override val notifications: NotificationSource = DiscourseNotificationSource()
    override val bookmarks: BookmarkSource = DiscourseBookmarkSource()
    override val auth: AuthSource = DiscourseAuthSource()

    override fun resolveUrl(url: String): ResolvedSiteLink? =
        DiscourseLinkResolver.resolve(url, siteId, baseUrl)

    // ---------------------------------------------------------------------
    // Shared caches
    // ---------------------------------------------------------------------

    private val categoryCache = ConcurrentHashMap<Int, BoardRef>()
    private val boardGroupsCache = AtomicReference<List<BoardGroup>?>(null)
    private val categoryLoadMutex = Mutex()
    private val categoryLoadAttempted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val topicStreamIds = me.ghui.v2er.v4.core.forum.BoundedMapCache<List<String>>()
    private val topicOpPostIds = me.ghui.v2er.v4.core.forum.BoundedMapCache<String>()
    private val topicOpUsernames = me.ghui.v2er.v4.core.forum.BoundedMapCache<String>()
    private val topicPostAuthors = me.ghui.v2er.v4.core.forum.BoundedMapCache<ConcurrentHashMap<Int, String>>()
    private val topicPostFloors = me.ghui.v2er.v4.core.forum.BoundedMapCache<ConcurrentHashMap<String, Int>>()
    private val bookmarkIds = me.ghui.v2er.v4.core.forum.BoundedMapCache<String>()

    @Volatile
    private var lastKnownUsername: String? = null

    @Volatile
    private var skipExternalCachedUsername: Boolean = false

    @Volatile
    private var lastKnownUnreadCount: Int = 0

    @Volatile
    private var lastUnreadUpdatedAtMs: Long = 0L

    // ---------------------------------------------------------------------
    // FeedSource
    // ---------------------------------------------------------------------

    private inner class DiscourseFeedSource : FeedSource {
        override suspend fun getTabs(): List<FeedTab> = config.defaultTabs

        override suspend fun getFeed(
            tabId: String,
            cursor: PageCursor,
            forceRefresh: Boolean,
        ): PagedResult<TopicCard> {
            val safeTabId = requireValidPathSegment(tabId, "tabId")
            val path = when (cursor) {
                PageCursor.Initial -> "/$safeTabId.json"
                is PageCursor.PageNumber -> "/$safeTabId.json?page=${cursor.page}"
                is PageCursor.Token -> jsonPathForToken(cursor.value)
                is PageCursor.PostIds -> throw ForumError.UnsupportedCapability(
                    siteId,
                    "feed cursor PostIds",
                )
            }
            val body = http.get(path)
            return parseTopicList(body)
        }
    }

    // ---------------------------------------------------------------------
    // BookmarkSource
    // ---------------------------------------------------------------------

    private inner class DiscourseBookmarkSource : BookmarkSource {
        override suspend fun getBookmarkedTopics(
            cursor: PageCursor,
            forceRefresh: Boolean,
        ): PagedResult<TopicCard> {
            val username = try {
                resolveBookmarkUsername()
            } catch (e: ForumError.AuthRequired) {
                invalidateCachedUsername()
                throw e
            }
            val encodedUser = encodePathSegment(username)
            val path = when (cursor) {
                PageCursor.Initial -> "/u/$encodedUser/bookmarks.json"
                is PageCursor.PageNumber -> "/u/$encodedUser/bookmarks.json?page=${cursor.page}"
                is PageCursor.Token -> jsonPathForToken(cursor.value)
                is PageCursor.PostIds -> throw ForumError.UnsupportedCapability(
                    siteId,
                    "bookmark cursor PostIds",
                )
            }
            val body = try {
                http.get(path)
            } catch (e: ForumError.AuthRequired) {
                invalidateCachedUsername()
                throw e
            }
            val payload = decode<DiscourseUserBookmarksPayload>(body)
            val list = payload.user_bookmark_list
            val rawItems = list.bookmarks.filter { it.topic_id != null }
            ensureCategoriesLoadedFor(rawItems.map { it.category_id })
            val items = rawItems.map { item ->
                val topicId = item.topic_id!!.toString()
                val title = item.title?.takeIf { it.isNotBlank() }
                    ?: item.fancy_title?.takeIf { it.isNotBlank() }
                    ?: "#$topicId"
                val replies = ((item.highest_post_number ?: 1) - 1).coerceAtLeast(0)
                TopicCard(
                    siteId = siteId,
                    id = topicId,
                    title = title,
                    author = authorFromUser(item.user),
                    board = item.category_id?.let { categoryCache[it] },
                    tags = item.tags,
                    replyCount = replies,
                    lastActivityLabel = formatTimeLabel(
                        item.bumped_at ?: item.updated_at ?: item.created_at,
                    ),
                    excerpt = item.excerpt?.takeIf { it.isNotBlank() },
                    webUrl = topicWebUrl(item.slug, topicId),
                )
            }
            val next = list.more_bookmarks_url?.takeIf { it.isNotBlank() && items.isNotEmpty() }
                ?.let { PageCursor.Token(it) }
            return PagedResult(items = items, nextCursor = next)
        }
    }

    // ---------------------------------------------------------------------
    // TopicSource
    // ---------------------------------------------------------------------

    private inner class DiscourseTopicSource : TopicSource {

        override suspend fun getTopicDetail(topicId: String, initialFloor: Int?): TopicDetailPage {
            val safeTopicId = requireValidPathSegment(topicId, "topicId")
            val validInitialFloor = initialFloor?.takeIf { it > 0 }
            val path = if (validInitialFloor != null) {
                "/t/$safeTopicId/$validInitialFloor.json"
            } else {
                "/t/$safeTopicId.json"
            }
            val rawBody = http.get(path)
            val payload = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                decode<DiscourseTopicPayload>(rawBody)
            }
            val posts = payload.post_stream.posts

            // A floor-targeted request (/t/{id}/{floor}.json) usually returns only a window around
            // the requested floor. Fetch the canonical topic payload to recover the OP body.
            var opPost = posts.firstOrNull { it.post_number == 1 }
            var opPayload: DiscourseTopicPayload? = null
            if (opPost == null && validInitialFloor != null) {
                val opRaw = http.get("/t/$safeTopicId.json")
                opPayload = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    decode<DiscourseTopicPayload>(opRaw)
                }
                opPost = opPayload.post_stream.posts.firstOrNull { it.post_number == 1 }
            }
            val categoryId = payload.category_id ?: opPayload?.category_id
            ensureCategoriesLoadedFor(listOf(categoryId))

            return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val createdBy = payload.details?.created_by ?: opPayload?.details?.created_by
                val topicTitle = payload.title?.takeIf { it.isNotBlank() }
                    ?: payload.fancy_title?.takeIf { it.isNotBlank() }
                    ?: opPayload?.title?.takeIf { it.isNotBlank() }
                    ?: opPayload?.fancy_title.orEmpty()
                val streamIds = (if (payload.post_stream.stream.isNotEmpty()) {
                    payload.post_stream.stream
                } else {
                    opPayload?.post_stream?.stream.orEmpty()
                }).map { it.toString() }

                val authorsMap = indexPosts(topicId, posts + listOfNotNull(opPost))

                val opAuthor = opPost?.let { authorFromPost(it) }
                    ?: authorFromUser(createdBy)
                if (opAuthor.username != UNKNOWN_USERNAME) {
                    topicOpUsernames[topicId] = opAuthor.username
                }
                val opPostId = opPost?.id?.toString() ?: streamIds.firstOrNull()
                if (opPostId != null) {
                    topicOpPostIds[topicId] = opPostId
                }
                if (streamIds.isNotEmpty()) {
                    topicStreamIds[topicId] = streamIds
                }
                val bookmarked = payload.bookmarked == true || opPayload?.bookmarked == true
                val bookmarkId = extractBookmarkId(
                    payloads = listOfNotNull(payload, opPayload),
                    topicId = topicId,
                    opPostId = opPostId,
                )
                if (bookmarkId != null) {
                    bookmarkIds[topicId] = bookmarkId
                } else if (!bookmarked) {
                    bookmarkIds.remove(topicId)
                }
                val isBookmarked = bookmarked || bookmarkId != null
                val opUsername = opPost?.username?.takeIf { it.isNotBlank() }
                    ?: createdBy?.username?.takeIf { it.isNotBlank() }
                    ?: topicOpUsernames[topicId]

                val loadedIds = posts.mapNotNull { it.id?.toString() }.toSet() +
                    listOfNotNull(opPost?.id?.toString())

                val otherPosts = posts.filter { it.post_number != 1 }
                    .sortedBy { it.post_number ?: Int.MAX_VALUE }
                val postItems = mapPostsParallel(otherPosts, authorsMap, opUsername)

                val lastLoadedIndex = if (initialFloor != null && otherPosts.isNotEmpty()) {
                    otherPosts.lastOrNull()?.id?.toString()?.let { streamIds.indexOf(it) } ?: -1
                } else {
                    -1
                }
                val remaining = if (lastLoadedIndex >= 0) {
                    // 指定楼层打开时只向下分页，避免把前置楼层排到已加载楼层之后造成乱序。
                    streamIds.drop(lastLoadedIndex + 1)
                } else {
                    streamIds.filterNot { it in loadedIds }
                }
                val chunkSize = config.postsPerChunk
                val nextChunk = remaining.take(chunkSize)
                val nextCursor = nextChunk.takeIf { it.isNotEmpty() }?.let { PageCursor.PostIds(it) }

                val (opLikeCount, opIsLiked, _) = extractPostLikesAndReactions(
                    post = opPost,
                    fallbackLikeCount = 0,
                )
                val postsCount = payload.posts_count ?: opPayload?.posts_count ?: (postItems.size + 1)
                val tags = payload.tags.ifEmpty { opPayload?.tags.orEmpty() }
                val slug = payload.slug?.takeIf { it.isNotBlank() } ?: opPayload?.slug
                val closed = payload.closed ?: opPayload?.closed
                val archived = payload.archived ?: opPayload?.archived
                val isLocked = closed == true || archived == true

                val detail = TopicDetail(
                    siteId = siteId,
                    id = topicId,
                    title = topicTitle,
                    author = opAuthor,
                    board = boardRefForCategory(categoryId),
                    tags = tags,
                    createdLabel = formatTimeLabel(payload.created_at ?: opPayload?.created_at),
                    viewCount = payload.views ?: opPayload?.views,
                    replyCount = (postsCount - 1).coerceAtLeast(0),
                    likeCount = opLikeCount,
                    blocks = HtmlContentParser.parse(opPost?.cooked.orEmpty(), baseUrl),
                    interaction = TopicInteractionState(
                        isBookmarked = isBookmarked,
                        isLiked = opIsLiked,
                        canReply = !isLocked,
                        canLike = true,
                        canBookmark = true,
                        canOpenInBrowser = true,
                    ),
                    webUrl = topicWebUrl(slug, topicId),
                    noticeMessage = when {
                        closed == true -> "话题已关闭"
                        archived == true -> "话题已归档"
                        else -> null
                    },
                )
                TopicDetailPage(
                    detail = detail,
                    posts = PagedResult(
                        items = postItems,
                        nextCursor = nextCursor,
                        totalCount = postsCount,
                    ),
                    totalFloors = postsCount,
                )
            }
        }

        override suspend fun getMorePosts(topicId: String, cursor: PageCursor): PagedResult<PostItem> {
            val safeTopicId = requireValidPathSegment(topicId, "topicId")
            val rawIds = when (cursor) {
                is PageCursor.PostIds -> cursor.ids
                else -> throw ForumError.UnsupportedCapability(siteId, "getMorePosts cursor")
            }
            val ids = rawIds.take(config.postsPerChunk.coerceAtLeast(1))
            val lastLoadedId = ids.lastOrNull()
            val stream = resolveStreamIds(safeTopicId, lastLoadedId)
            val query = ids.joinToString("&") { id ->
                "post_ids%5B%5D=${URLEncoder.encode(id, "UTF-8")}"
            }
            val rawBody = http.get("/t/$safeTopicId/posts.json?$query")
            return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                val payload = decode<DiscoursePostStreamPayload>(rawBody)
                val posts = payload.post_stream.posts
                val authorsMap = indexPosts(safeTopicId, posts)
                val opUsername = topicOpUsernames[safeTopicId]
                val sorted = posts.sortedBy { it.post_number ?: Int.MAX_VALUE }
                val items = mapPostsParallel(sorted, authorsMap, opUsername)

                // 即使本分片内末尾帖子被删除，也尽量按本批请求 IDs 中最后一个在 stream 中的位置继续向后分页；
                // 若整批响应均为空列表则终止分页，避免异常服务端导致无限空拉循环。
                val lastLoadedIndex = ids.asReversed()
                    .asSequence()
                    .map { stream.indexOf(it) }
                    .firstOrNull { it >= 0 }
                    ?: -1
                val nextCursor = if (items.isNotEmpty() && stream.isNotEmpty() && lastLoadedIndex >= 0) {
                    stream.drop(lastLoadedIndex + 1)
                        .take(config.postsPerChunk)
                        .takeIf { it.isNotEmpty() }
                        ?.let { PageCursor.PostIds(it) }
                } else {
                    null
                }
                PagedResult(items = items, nextCursor = nextCursor, totalCount = null)
            }
        }

        override suspend fun reply(draft: ReplyDraft): PostItem {
            val replyToFloor = draft.replyToFloor?.takeIf { it > 0 }
                ?: draft.replyToPostId?.let { resolvePostFloor(draft.topicId, it) }
            val payload = buildJsonObject {
                put("topic_id", idJsonValue(draft.topicId))
                put("raw", draft.content)
                replyToFloor?.let { put("reply_to_post_number", it) }
            }
            val responseBody = http.postJson("/posts.json", payload)
            val root = runCatching {
                DiscourseJson.parseToJsonElement(responseBody).jsonObject
            }.getOrNull()
            val action = (root?.get("action") as? JsonPrimitive)?.contentOrNull?.trim()
            val isEnqueued = action.equals("enqueued", ignoreCase = true)
            val pendingPost = if (isEnqueued) {
                root?.get("pending_post")?.let { element ->
                    runCatching {
                        DiscourseJson.decodeFromJsonElement<DiscoursePostDto>(element)
                    }.getOrNull()
                }
            } else {
                null
            }
            val post = if (isEnqueued) pendingPost else decode<DiscoursePostDto>(responseBody)
            val authorsMap = topicPostAuthors.computeIfAbsent(draft.topicId) { ConcurrentHashMap() }
            val floorsMap = topicPostFloors.computeIfAbsent(draft.topicId) { ConcurrentHashMap() }
            val postId = post?.id?.toString()?.takeIf { it.isNotBlank() }
            val postFloor = post?.post_number?.takeIf { it > 0 }
            if (post != null && postId != null && postFloor != null) {
                post.username?.takeIf { it.isNotBlank() }?.let { authorsMap[postFloor] = it }
                floorsMap[postId] = postFloor
                val mapped = mapPostItem(post, authorsMap, topicOpUsernames[draft.topicId])
                val effectiveReplyFloor = mapped.replyToFloor ?: replyToFloor
                return mapped.copy(
                    replyToFloor = effectiveReplyFloor,
                    replyToAuthor = mapped.replyToAuthor
                        ?: effectiveReplyFloor?.let { authorsMap[it] },
                )
            }
            if (isEnqueued) {
                val nextFloor = maxOf(
                    1,
                    (maxOf(floorsMap.values.maxOrNull() ?: 0, replyToFloor ?: 0)) + 1,
                )
                val floor = postFloor ?: nextFloor
                val pendingCooked = post?.cooked?.takeIf { it.isNotBlank() }
                val blocks = if (pendingCooked != null) {
                    HtmlContentParser.parse(pendingCooked, baseUrl)
                } else {
                    listOf(ContentBlock.Paragraph(listOf(InlineSpan.Text(draft.content))))
                }
                val author = if (post != null && !post.username.isNullOrBlank()) {
                    authorFromPost(post)
                } else {
                    AuthorSummary(
                        id = "0",
                        username = UNKNOWN_USERNAME,
                        displayName = UNKNOWN_USERNAME,
                        avatarUrl = "",
                    )
                }
                return PostItem(
                    id = postId ?: "pending_${draft.topicId}_${System.nanoTime()}",
                    floor = floor,
                    author = author,
                    createdLabel = formatTimeLabel(post?.created_at),
                    blocks = blocks,
                    replyToFloor = replyToFloor,
                    replyToAuthor = replyToFloor?.let { authorsMap[it] },
                )
            }
            val decoded = post ?: throw ForumError.NetworkFailure(siteId, "回复响应解析失败")
            val floor = postFloor
                ?: maxOf(1, (floorsMap.values.maxOrNull() ?: 0) + 1)
            if (postId != null) {
                decoded.username?.takeIf { it.isNotBlank() }?.let { authorsMap[floor] = it }
                floorsMap[postId] = floor
            }
            return mapPostItem(decoded.copy(post_number = floor), authorsMap, topicOpUsernames[draft.topicId])
        }

        override suspend fun likeTopic(topicId: String): ActionFeedback {
            val opPostId = topicOpPostIds[topicId] ?: fetchOpPostId(topicId)
            return likePost(topicId, opPostId)
        }

        override suspend fun likePost(topicId: String, postId: String): ActionFeedback {
            val payload = buildJsonObject {
                put("id", idJsonValue(postId))
                put("post_action_type_id", ACTION_LIKE)
            }
            http.postJson("/post_actions.json", payload)
            return ActionFeedback(success = true, message = "已点赞")
        }

        override suspend fun setBookmarked(topicId: String, bookmarked: Boolean): ActionFeedback {
            if (bookmarked) {
                val payload = buildJsonObject {
                    put("bookmarkable_id", idJsonValue(topicId))
                    put("bookmarkable_type", BOOKMARKABLE_TOPIC)
                }
                val response = http.postJson("/bookmarks.json", payload)
                val bookmarkId = runCatching {
                    DiscourseJson.parseToJsonElement(response)
                        .jsonObject["id"]
                        ?.let { it as? JsonPrimitive }
                        ?.contentOrNull
                }.getOrNull()
                if (!bookmarkId.isNullOrBlank()) {
                    bookmarkIds[topicId] = bookmarkId
                }
                return ActionFeedback(success = true, message = "已收藏")
            }
            val safeTopicId = requireValidPathSegment(topicId, "topicId")
            val bookmarkId = bookmarkIds[safeTopicId] ?: run {
                val payload = decode<DiscourseTopicPayload>(http.get("/t/$safeTopicId.json"))
                val opPostId = topicOpPostIds[safeTopicId]
                    ?: payload.post_stream.posts.firstOrNull { it.post_number == 1 }?.id?.toString()
                    ?: payload.post_stream.stream.firstOrNull()?.toString()
                extractBookmarkId(listOf(payload), safeTopicId, opPostId)
            } ?: return ActionFeedback(success = false, message = "尚未收藏该话题")
            val safeBookmarkId = requireValidPathSegment(bookmarkId, "bookmarkId")
            http.delete("/bookmarks/$safeBookmarkId.json")
            bookmarkIds.remove(safeTopicId)
            return ActionFeedback(success = true, message = "已取消收藏")
        }

        private suspend fun fetchOpPostId(topicId: String): String {
            val safeTopicId = requireValidPathSegment(topicId, "topicId")
            val payload = decode<DiscourseTopicPayload>(http.get("/t/$safeTopicId.json"))
            val opId = payload.post_stream.posts.firstOrNull { it.post_number == 1 }?.id?.toString()
                ?: payload.post_stream.stream.firstOrNull()?.toString()
                ?: throw ForumError.NotFound(siteId, "/t/$safeTopicId")
            topicOpPostIds[safeTopicId] = opId
            return opId
        }
    }

    // ---------------------------------------------------------------------
    // BoardSource
    // ---------------------------------------------------------------------

    private inner class DiscourseBoardSource : BoardSource {

        override suspend fun getBoardGroups(forceRefresh: Boolean): List<BoardGroup> {
            if (!forceRefresh) {
                boardGroupsCache.get()?.let { return it }
            }
            return categoryLoadMutex.withLock {
                if (!forceRefresh) {
                    boardGroupsCache.get()?.let { return@withLock it }
                    loadBoardGroupsFromDisk()?.let { cached ->
                        rememberLoadedBoardGroups(cached)
                        return@withLock cached
                    }
                }
                loadBoardGroups()
            }
        }

        override suspend fun getBoardTopics(
            boardId: String,
            cursor: PageCursor,
            forceRefresh: Boolean,
        ): PagedResult<TopicCard> {
            val safeBoardId = requireValidPathSegment(boardId, "boardId")
            val path = when (cursor) {
                PageCursor.Initial -> "/c/$safeBoardId.json"
                is PageCursor.PageNumber -> "/c/$safeBoardId.json?page=${cursor.page}"
                is PageCursor.Token -> jsonPathForToken(cursor.value)
                is PageCursor.PostIds -> throw ForumError.UnsupportedCapability(
                    siteId,
                    "board cursor PostIds",
                )
            }
            return parseTopicList(http.get(path))
        }

    }

    // ---------------------------------------------------------------------
    // SearchSource
    // ---------------------------------------------------------------------

    private inner class DiscourseSearchSource : SearchSource {
        override suspend fun search(query: SearchQuery, cursor: PageCursor): PagedResult<TopicCard> {
            val keyword = query.keyword.trim()
            if (keyword.isEmpty()) {
                return PagedResult(items = emptyList(), nextCursor = null, totalCount = null)
            }
            val queryParts = buildList {
                add(keyword)
                query.boardId?.trim()?.takeIf { it.isNotEmpty() }?.let { add("category:$it") }
                if (query.sort == SearchSort.LATEST) {
                    add("order:latest")
                }
            }
            val rawQuery = queryParts.joinToString(" ")
            val path = when (cursor) {
                PageCursor.Initial -> "/search.json?q=${URLEncoder.encode(rawQuery, "UTF-8")}"
                is PageCursor.Token -> jsonPathForToken(cursor.value)
                is PageCursor.PageNumber ->
                    "/search.json?q=${URLEncoder.encode(rawQuery, "UTF-8")}&page=${cursor.page}"
                is PageCursor.PostIds -> throw ForumError.UnsupportedCapability(
                    siteId,
                    "search cursor PostIds",
                )
            }
            val payload = decode<DiscourseSearchPayload>(http.get(path))
            ensureCategoriesLoadedFor(payload.topics.map { it.category_id })
            val users = payload.users.associateBy { it.id }
            val excerptByTopic = LinkedHashMap<Long, String>()
            val firstPostAuthorByTopic = LinkedHashMap<Long, String>()
            for (post in payload.posts) {
                val tid = post.topic_id ?: continue
                if (!post.blurb.isNullOrBlank()) {
                    excerptByTopic.putIfAbsent(tid, post.blurb)
                }
                if (!post.username.isNullOrBlank()) {
                    firstPostAuthorByTopic.putIfAbsent(tid, post.username)
                }
            }
            val cards = payload.topics.mapNotNull { topic ->
                val id = topic.id?.toString() ?: return@mapNotNull null
                val authorName = firstPostAuthorByTopic[topic.id]
                appAuthoredTopicCard(
                    topic = topic,
                    authorNameFallback = authorName,
                    users = users,
                    excerpt = topic.excerpt ?: excerptByTopic[topic.id],
                )
            }
            val currentPage = when (cursor) {
                PageCursor.Initial -> 1
                is PageCursor.PageNumber -> cursor.page
                is PageCursor.Token -> pageFromToken(cursor.value)
                is PageCursor.PostIds -> 1
            }
            val grouped = payload.grouped_search_result
            val morePostsPrim = grouped?.more_posts as? JsonPrimitive
            val morePostsToken = morePostsPrim
                ?.takeIf { it.isString }
                ?.contentOrNull
                ?.takeIf { it.isNotBlank() && !it.equals("true", ignoreCase = true) && !it.equals("false", ignoreCase = true) }
            val hasMoreBool = grouped?.more_full_page_results == true ||
                morePostsPrim?.contentOrNull?.equals("true", ignoreCase = true) == true
            val nextCursor = when {
                cards.isEmpty() -> null
                morePostsToken != null -> PageCursor.Token(morePostsToken)
                hasMoreBool -> PageCursor.PageNumber(currentPage + 1)
                else -> null
            }
            return PagedResult(items = cards, nextCursor = nextCursor, totalCount = null)
        }
    }

    // ---------------------------------------------------------------------
    // MemberSource
    // ---------------------------------------------------------------------

    private inner class DiscourseMemberSource : MemberSource {
        override suspend fun getMemberProfile(usernameOrId: String): MemberProfile {
            val encoded = encodePathSegment(usernameOrId)
            val payload = decode<DiscourseMemberPayload>(http.get("/u/$encoded.json"))
            val user = payload.user ?: throw ForumError.NotFound(siteId, "/u/$usernameOrId")
            val author = AuthorSummary(
                id = user.id?.toString() ?: usernameOrId,
                username = user.username.ifBlank { usernameOrId },
                displayName = user.name?.takeIf { it.isNotBlank() } ?: user.username.ifBlank { usernameOrId },
                avatarUrl = avatarUrl(user.avatar_template),
            )
            val summary = if (user.topic_count == null && user.post_count == null) {
                try {
                    decode<DiscourseMemberSummaryPayload>(http.get("/u/$encoded/summary.json")).user_summary
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Throwable) {
                    null
                }
            } else {
                null
            }
            val topicCount = user.topic_count ?: summary?.topic_count
            val postCount = user.post_count ?: summary?.post_count
            val likesReceived = user.likes_received ?: summary?.likes_received
            val likesGiven = user.likes_given ?: summary?.likes_given
            val stats = buildList {
                topicCount?.let { add(ProfileStat(label = "主题", value = it.toString())) }
                postCount?.let { add(ProfileStat(label = "回复", value = it.toString())) }
                likesReceived?.let { add(ProfileStat(label = "获赞", value = it.toString())) }
                likesGiven?.let { add(ProfileStat(label = "点赞", value = it.toString())) }
                user.trust_level?.let { add(ProfileStat(label = "信任等级", value = it.toString())) }
            }
            return MemberProfile(
                siteId = siteId,
                author = author,
                bio = user.bio_raw?.takeIf { it.isNotBlank() }
                    ?: user.bio_excerpt.orEmpty(),
                joinedLabel = formatTimeLabel(user.created_at),
                stats = stats,
                recentTopics = emptyList(),
                webUrl = "$baseUrl/u/${author.username}",
            )
        }
    }

    // ---------------------------------------------------------------------
    // NotificationSource
    // ---------------------------------------------------------------------

    private inner class DiscourseNotificationSource : NotificationSource {

        override suspend fun getNotifications(cursor: PageCursor): PagedResult<NotificationItem> {
            val path = when (cursor) {
                PageCursor.Initial -> "/notifications.json"
                is PageCursor.Token -> jsonPathForToken(cursor.value)
                else -> throw ForumError.UnsupportedCapability(siteId, "notifications cursor")
            }
            val payload = decode<DiscourseNotificationsPayload>(http.get(path))
            val items = payload.notifications.map { notification ->
                val data = notification.data
                val topicId = notification.topic_id ?: data.topic_id
                val floor = notification.post_number
                val actorName = data.display_username?.takeIf { it.isNotBlank() }
                    ?: data.original_username?.takeIf { it.isNotBlank() }
                    ?: data.username.orEmpty()
                val slug = notification.slug?.takeIf { it.isNotBlank() }
                    ?: data.slug?.takeIf { it.isNotBlank() }
                    ?: "topic"
                val title = notification.fancy_title?.takeIf { it.isNotBlank() }
                    ?: data.topic_title?.takeIf { it.isNotBlank() }
                    ?: "通知"
                val webUrl = topicId?.let { id ->
                    val suffix = if (floor != null && floor > 1) "/$floor" else ""
                    "$baseUrl/t/$slug/$id$suffix"
                }.orEmpty()
                NotificationItem(
                    id = notification.id?.toString().orEmpty(),
                    title = title,
                    excerpt = data.excerpt.orEmpty(),
                    actorName = actorName,
                    actorAvatarUrl = avatarUrl(data.avatar_template),
                    createdLabel = formatTimeLabel(notification.created_at),
                    isRead = notification.read,
                    targetTopicId = topicId?.toString(),
                    targetFloor = floor,
                    webUrl = webUrl,
                )
            }
            val nextCursor = if (items.isNotEmpty()) {
                payload.load_more_notifications
                    ?.takeIf { it.isNotBlank() }
                    ?.let { PageCursor.Token(it) }
            } else {
                null
            }
            if (cursor == PageCursor.Initial) {
                rememberUnreadCount(items.count { !it.isRead })
            }
            return PagedResult(items = items, nextCursor = nextCursor, totalCount = null)
        }

        override suspend fun getUnreadCount(): Int {
            val now = System.currentTimeMillis()
            val lastUpdated = lastUnreadUpdatedAtMs
            if (lastUpdated > 0L &&
                now >= lastUpdated &&
                now - lastUpdated < UNREAD_CACHE_COOLDOWN_MS
            ) {
                return lastKnownUnreadCount
            }
            val account = auth.fetchCurrentAccount()
            if (account == null) {
                rememberUnreadCount(0)
                return 0
            }
            return lastKnownUnreadCount
        }
    }

    // ---------------------------------------------------------------------
    // AuthSource
    // ---------------------------------------------------------------------

    private inner class DiscourseAuthSource : AuthSource {
        override val loginWebUrl: String = "$baseUrl${config.loginPath}"

        override suspend fun fetchCurrentAccount(): UserAccount? {
            val body = try {
                http.get("/session/current.json")
            } catch (_: ForumError.NotFound) {
                invalidateCachedUsername()
                bookmarkIds.clear()
                resetCategoryCaches()
                return null
            } catch (_: ForumError.AuthRequired) {
                invalidateCachedUsername()
                bookmarkIds.clear()
                resetCategoryCaches()
                return null
            }
            val payload = decode<DiscourseCurrentSessionPayload>(body)
            http.seedCsrfToken(payload.csrf)
            val user = payload.current_user ?: run {
                invalidateCachedUsername()
                bookmarkIds.clear()
                resetCategoryCaches()
                return null
            }
            val previousUsername = lastKnownUsername
            val currentUsername = user.username.takeIf { it.isNotBlank() }
            if (previousUsername != currentUsername) {
                bookmarkIds.clear()
                resetCategoryCaches()
            }
            lastKnownUsername = currentUsername
            skipExternalCachedUsername = false
            val unreadCount =
                (user.unread_notifications ?: 0) + (user.unread_high_priority_notifications ?: 0)
            rememberUnreadCount(unreadCount)
            return UserAccount(
                siteId = siteId,
                userId = user.id?.toString().orEmpty(),
                username = user.username,
                displayName = user.name?.takeIf { it.isNotBlank() } ?: user.username,
                avatarUrl = avatarUrl(user.avatar_template),
                unreadNotifications = unreadCount,
            )
        }

        override suspend fun logout() {
            http.clearCsrfToken()
            http.clearChallengeCooldown()
            cookieStore.clearSite(siteId)
            invalidateCachedUsername()
            lastKnownUnreadCount = 0
            lastUnreadUpdatedAtMs = 0L
            topicStreamIds.clear()
            topicOpPostIds.clear()
            topicOpUsernames.clear()
            topicPostAuthors.clear()
            topicPostFloors.clear()
            bookmarkIds.clear()
            resetCategoryCaches()
        }
    }

    // ---------------------------------------------------------------------
    // Mapping helpers
    // ---------------------------------------------------------------------

    private suspend fun parseTopicList(body: String): PagedResult<TopicCard> {
        val payload = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            decode<DiscourseTopicListPayload>(body)
        }
        ensureCategoriesLoadedFor(payload.topic_list.topics.map { it.category_id })
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val users = payload.users.associateBy { it.id }
            val cards = payload.topic_list.topics.mapNotNull { topic ->
                val id = topic.id?.toString() ?: return@mapNotNull null
                appAuthoredTopicCard(topic = topic, authorNameFallback = null, users = users)
            }
            val nextCursor = if (cards.isNotEmpty()) {
                payload.topic_list.more_topics_url
                    ?.takeIf { it.isNotBlank() }
                    ?.let { PageCursor.Token(it) }
            } else {
                null
            }
            PagedResult(items = cards, nextCursor = nextCursor, totalCount = null)
        }
    }

    private fun indexPosts(topicId: String, posts: List<DiscoursePostDto>): ConcurrentHashMap<Int, String> {
        val authorsMap = topicPostAuthors.computeIfAbsent(topicId) { ConcurrentHashMap() }
        val floorsMap = topicPostFloors.computeIfAbsent(topicId) { ConcurrentHashMap() }
        for (post in posts) {
            val floor = post.post_number ?: continue
            post.username?.takeIf { it.isNotBlank() }?.let { authorsMap[floor] = it }
            post.id?.toString()?.let { floorsMap[it] = floor }
        }
        return authorsMap
    }

    private suspend fun mapPostsParallel(
        posts: List<DiscoursePostDto>,
        authorsByFloor: Map<Int, String>,
        opUsername: String?,
    ): List<PostItem> {
        if (posts.size <= PARALLEL_PARSE_THRESHOLD) {
            return posts.map { mapPostItem(it, authorsByFloor, opUsername) }
        }
        val chunkSize = (posts.size + 3) / 4
        return coroutineScope {
            posts.chunked(chunkSize).map { chunk ->
                async(Dispatchers.Default) {
                    chunk.map { mapPostItem(it, authorsByFloor, opUsername) }
                }
            }.awaitAll().flatten()
        }
    }

    private fun appAuthoredTopicCard(
        topic: DiscourseTopicDto,
        authorNameFallback: String?,
        users: Map<Int?, DiscourseUserDto>,
        excerpt: String? = topic.excerpt,
    ): TopicCard {
        val id = topic.id?.toString().orEmpty()
        val opPoster = topic.posters.firstOrNull {
            it.description?.contains("Original Poster", ignoreCase = true) == true
        } ?: topic.posters.firstOrNull()
        val opUser = opPoster?.user_id?.let { users[it] }
        val author = if (opUser != null) {
            authorFromUser(opUser)
        } else {
            val name = authorNameFallback?.takeIf { it.isNotBlank() } ?: UNKNOWN_USERNAME
            AuthorSummary(id = "0", username = name, displayName = name, avatarUrl = "")
        }
        val lastPoster = topic.posters.firstOrNull {
            it.description?.contains("Most Recent", ignoreCase = true) == true
        } ?: topic.posters.lastOrNull()
        val lastReplyAuthor = lastPoster?.user_id?.let { users[it] }?.username
            ?.takeIf { it.isNotBlank() }
        val replyCount = topic.reply_count
            ?: ((topic.posts_count ?: 1) - 1).coerceAtLeast(0)
        return TopicCard(
            siteId = siteId,
            id = id,
            title = topic.title?.takeIf { it.isNotBlank() }
                ?: topic.fancy_title.orEmpty(),
            author = author,
            board = boardRefForCategory(topic.category_id),
            tags = topic.tags,
            replyCount = replyCount,
            viewCount = topic.views,
            likeCount = topic.like_count,
            lastActivityLabel = formatTimeLabel(
                topic.last_posted_at ?: topic.bumped_at ?: topic.created_at,
            ),
            lastReplyAuthor = lastReplyAuthor,
            excerpt = excerpt?.takeIf { it.isNotBlank() },
            isPinned = topic.pinned || topic.pinned_globally,
            isClosed = topic.closed,
            webUrl = topicWebUrl(topic.slug, id),
        )
    }

    private fun mapPostItem(
        post: DiscoursePostDto,
        authorsByFloor: Map<Int, String>,
        opUsername: String?,
    ): PostItem {
        val floor = post.post_number ?: 0
        val replyToFloor = post.reply_to_post_number
        val (likeCount, isLiked, reactions) = extractPostLikesAndReactions(post, fallbackLikeCount = 0)
        return PostItem(
            id = post.id?.toString().orEmpty(),
            floor = floor,
            author = authorFromPost(post),
            createdLabel = formatTimeLabel(post.created_at),
            blocks = HtmlContentParser.parse(post.cooked.orEmpty(), baseUrl),
            replyToFloor = replyToFloor,
            replyToAuthor = replyToFloor?.let { authorsByFloor[it] },
            isOp = opUsername != null &&
                post.username?.equals(opUsername, ignoreCase = true) == true,
            likeCount = likeCount,
            isLiked = isLiked,
            reactions = reactions,
        )
    }

    private fun authorFromUser(user: DiscourseUserDto?): AuthorSummary {
        val username = user?.username?.takeIf { it.isNotBlank() } ?: UNKNOWN_USERNAME
        return AuthorSummary(
            id = user?.id?.toString() ?: "0",
            username = username,
            displayName = user?.name?.takeIf { it.isNotBlank() } ?: username,
            avatarUrl = avatarUrl(user?.avatar_template),
        )
    }

    private fun authorFromPost(post: DiscoursePostDto): AuthorSummary {
        val username = post.username?.takeIf { it.isNotBlank() } ?: UNKNOWN_USERNAME
        return AuthorSummary(
            id = post.user_id?.toString() ?: "0",
            username = username,
            displayName = post.name?.takeIf { it.isNotBlank() } ?: username,
            avatarUrl = avatarUrl(post.avatar_template),
        )
    }

    private fun extractPostLikesAndReactions(
        post: DiscoursePostDto?,
        fallbackLikeCount: Int,
    ): Triple<Int, Boolean, List<ReactionSummary>> {
        if (post == null) return Triple(fallbackLikeCount, false, emptyList())
        val likeAction = post.actions_summary.firstOrNull { it.id == ACTION_LIKE }
        val currentReactionId = post.current_user_reaction?.id?.takeIf { it.isNotBlank() }
        val reactions = post.reactions.map { reaction ->
            val reacted = reaction.acted == true ||
                (currentReactionId != null && reaction.id.equals(currentReactionId, ignoreCase = true))
            ReactionSummary(
                key = reaction.id,
                label = reaction.id,
                count = reaction.count,
                reactedByMe = reacted,
            )
        }
        val likeCount = likeAction?.count
            ?: post.reaction_users_count
            ?: reactions.firstOrNull { it.key.equals("heart", ignoreCase = true) || it.key == "+1" }?.count
            ?: reactions.sumOf { it.count }.takeIf { it > 0 }
            ?: fallbackLikeCount
        val isLiked = likeAction?.acted == true ||
            post.current_user_used_main_reaction == true ||
            currentReactionId != null ||
            reactions.any { it.reactedByMe }
        return Triple(likeCount, isLiked, reactions)
    }

    private fun avatarUrl(template: String?): String {
        if (template.isNullOrBlank()) return ""
        val replaced = template.replace("{size}", AVATAR_SIZE).trim()
        return when {
            replaced.startsWith("http://") || replaced.startsWith("https://") -> replaced
            replaced.startsWith("//") -> "https:$replaced"
            replaced.startsWith("/") -> "$baseUrl$replaced"
            else -> "$baseUrl/$replaced"
        }
    }

    private fun toBoardRef(category: DiscourseCategoryDto, parentId: Int?): BoardRef {
        val id = category.id?.toString().orEmpty()
        return BoardRef(
            id = id,
            name = category.name.orEmpty(),
            iconUrl = null,
            description = category.description_text.orEmpty(),
            topicCount = category.topic_count,
            parentId = parentId?.toString(),
            colorHex = parseColorHex(category.color),
        )
    }

    private fun parseColorHex(raw: String?): Long? {
        val cleaned = raw?.trim()?.removePrefix("#")?.takeIf { it.isNotEmpty() } ?: return null
        val hex = when (cleaned.length) {
            3 -> cleaned.map { "$it$it" }.joinToString("")
            6 -> cleaned
            else -> return null
        }
        val rgb = hex.toLongOrNull(16) ?: return null
        return 0xFF000000L or rgb
    }

    private fun topicWebUrl(slug: String?, topicId: String): String {
        val resolvedSlug = slug?.takeIf { it.isNotBlank() } ?: "topic"
        return "$baseUrl/t/$resolvedSlug/$topicId"
    }

    private fun extractBookmarkId(
        payloads: List<DiscourseTopicPayload>,
        topicId: String,
        opPostId: String? = null,
    ): String? {
        payloads.forEach { payload ->
            payload.bookmark_id?.let { return it.toString() }
        }
        val topicIdLong = topicId.toLongOrNull()
        val bookmarks = payloads.flatMap { it.bookmarks }
        val topicMatch = bookmarks.firstOrNull { bookmark ->
            bookmark.bookmarkable_type.equals(BOOKMARKABLE_TOPIC, ignoreCase = true) &&
                matchesBookmarkOwner(bookmark, topicIdLong)
        } ?: bookmarks.firstOrNull { bookmark ->
            bookmark.bookmarkable_type == null && matchesBookmarkOwner(bookmark, topicIdLong)
        }
        if (topicMatch?.id != null) return topicMatch.id.toString()
        val opIdLong = opPostId?.toLongOrNull() ?: return null
        val postMatch = bookmarks.firstOrNull { bookmark ->
            (bookmark.bookmarkable_type == null ||
                bookmark.bookmarkable_type.equals(BOOKMARKABLE_POST, ignoreCase = true)) &&
                bookmark.bookmarkable_id == opIdLong
        }
        return postMatch?.id?.toString()
    }

    private fun matchesBookmarkOwner(bookmark: DiscourseBookmarkDto, ownerId: Long?): Boolean =
        ownerId == null || bookmark.bookmarkable_id == null || bookmark.bookmarkable_id == ownerId

    private fun invalidateCachedUsername() {
        lastKnownUsername = null
        skipExternalCachedUsername = true
    }

    private fun resetCategoryCaches() {
        categoryCache.clear()
        boardGroupsCache.set(null)
        categoryLoadAttempted.set(false)
    }

    private suspend fun resolveBookmarkUsername(): String {
        val provider = cachedUsernameProvider
        if (provider != null && !skipExternalCachedUsername) {
            try {
                provider()?.takeIf { it.isNotBlank() }?.let { return it }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 缓存账号读取失败时退回内存缓存/当前会话。
            }
        }
        lastKnownUsername?.takeIf { it.isNotBlank() }?.let { return it }
        val account = auth.fetchCurrentAccount() ?: throw ForumError.AuthRequired(siteId)
        account.username.takeIf { it.isNotBlank() }?.let {
            lastKnownUsername = it
            skipExternalCachedUsername = false
        }
        return account.username
    }

    private fun rememberUnreadCount(count: Int) {
        lastKnownUnreadCount = count.coerceAtLeast(0)
        lastUnreadUpdatedAtMs = System.currentTimeMillis()
    }

    private suspend fun loadBoardGroupsFromDisk(): List<BoardGroup>? {
        val loader = boardGroupsDiskCacheLoad ?: return null
        return try {
            loader()?.takeIf { it.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun rememberLoadedBoardGroups(groups: List<BoardGroup>) {
        for (group in groups) {
            for (board in group.boards) {
                val id = board.id.toIntOrNull() ?: continue
                val explicitName = board.name.removeSuffix(ALL_BOARDS_SUFFIX)
                categoryCache[id] = board.copy(name = explicitName)
            }
        }
        boardGroupsCache.set(groups)
    }

    private suspend fun saveBoardGroupsToDisk(groups: List<BoardGroup>) {
        val saver = boardGroupsDiskCacheSave ?: return
        try {
            saver(groups)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 快照落盘失败不影响本次板块加载结果。
        }
    }

    private suspend fun loadBoardGroups(): List<BoardGroup> {
        val payload = decode<DiscourseCategoriesPayload>(http.get("/categories.json"))
        val flat = LinkedHashMap<Int, Pair<DiscourseCategoryDto, Int?>>()
        for (category in payload.category_list.categories) {
            flattenCategory(category, category.parent_category_id, flat)
        }
        for ((id, entry) in flat) {
            categoryCache[id] = toBoardRef(entry.first, entry.second)
        }
        val topLevel = flat.entries.filter { (id, entry) ->
            val parentId = entry.second
            parentId == null || !flat.containsKey(parentId) || parentId == id
        }.map { it.value.first }
        val childrenByParent = flat.values
            .filter { entry ->
                val parentId = entry.second
                parentId != null && flat.containsKey(parentId) && parentId != entry.first.id
            }
            .groupBy({ it.second!! }, { it.first })

        val groups = topLevel.map { parent ->
            val parentId = parent.id
            val children = parentId?.let { childrenByParent[it] }.orEmpty()
            val parentBoard = toBoardRef(parent, parent.parent_category_id)
            val boards = if (children.isNotEmpty()) {
                listOf(parentBoard.copy(name = "${parentBoard.name}$ALL_BOARDS_SUFFIX")) +
                    children.map { toBoardRef(it, parentId) }
            } else {
                listOf(parentBoard)
            }
            BoardGroup(title = parent.name.orEmpty(), boards = boards)
        }
        boardGroupsCache.set(groups)
        saveBoardGroupsToDisk(groups)
        return groups
    }

    private fun flattenCategory(
        category: DiscourseCategoryDto,
        parentId: Int?,
        out: MutableMap<Int, Pair<DiscourseCategoryDto, Int?>>,
    ) {
        val id = category.id ?: return
        if (id !in out) {
            out[id] = category to parentId
        }
        for (child in category.subcategory_list) {
            flattenCategory(child, id, out)
        }
    }

    private val lastCategoryLoadFailedAtMs = java.util.concurrent.atomic.AtomicLong(0L)

    private suspend fun ensureCategoriesLoaded() {
        if (categoryCache.isNotEmpty() || categoryLoadAttempted.get()) return
        val lastFailed = lastCategoryLoadFailedAtMs.get()
        if (lastFailed > 0L && System.currentTimeMillis() - lastFailed < CATEGORY_RETRY_COOLDOWN_MS) return
        categoryLoadMutex.withLock {
            if (categoryCache.isNotEmpty() || categoryLoadAttempted.get()) return
            val lockedLastFailed = lastCategoryLoadFailedAtMs.get()
            if (lockedLastFailed > 0L && System.currentTimeMillis() - lockedLastFailed < CATEGORY_RETRY_COOLDOWN_MS) {
                return
            }
            boardGroupsCache.get()?.let { cached ->
                rememberLoadedBoardGroups(cached)
                categoryLoadAttempted.set(true)
                lastCategoryLoadFailedAtMs.set(0L)
                return
            }
            loadBoardGroupsFromDisk()?.let { cached ->
                rememberLoadedBoardGroups(cached)
                categoryLoadAttempted.set(true)
                lastCategoryLoadFailedAtMs.set(0L)
                return
            }
            try {
                loadBoardGroups()
                categoryLoadAttempted.set(true)
                lastCategoryLoadFailedAtMs.set(0L)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 失败后仅短暂冷却而非永久锁死，允许后续请求重试加载分类名称。
                lastCategoryLoadFailedAtMs.set(System.currentTimeMillis())
            }
        }
    }

    private suspend fun ensureCategoriesLoadedFor(categoryIds: Collection<Int?>) {
        if (categoryCache.isEmpty() && categoryIds.any { it != null }) {
            ensureCategoriesLoaded()
        }
    }

    private fun boardRefForCategory(categoryId: Int?): BoardRef? {
        if (categoryId == null) return null
        return categoryCache[categoryId] ?: BoardRef(
            id = categoryId.toString(),
            name = categoryId.toString(),
        )
    }

    private suspend fun resolveStreamIds(topicId: String, lastLoadedId: String?): List<String> {
        val cached = topicStreamIds[topicId]
        if (cached != null && (lastLoadedId == null || cached.contains(lastLoadedId))) {
            return cached
        }
        val payload = decode<DiscourseTopicPayload>(http.get("/t/$topicId.json"))
        val fetched = payload.post_stream.stream.map { it.toString() }
        if (fetched.isNotEmpty()) {
            topicStreamIds[topicId] = fetched
            return fetched
        }
        return cached.orEmpty()
    }

    private suspend fun resolvePostFloor(topicId: String, postId: String): Int? {
        topicPostFloors[topicId]?.get(postId)?.let { return it }
        val payload = decode<DiscourseTopicPayload>(http.get("/t/$topicId.json"))
        val authorsMap = topicPostAuthors.computeIfAbsent(topicId) { ConcurrentHashMap() }
        val floorsMap = topicPostFloors.computeIfAbsent(topicId) { ConcurrentHashMap() }
        for (post in payload.post_stream.posts) {
            val number = post.post_number ?: continue
            post.username?.takeIf { it.isNotBlank() }?.let { authorsMap[number] = it }
            post.id?.toString()?.let { floorsMap[it] = number }
        }
        val directFloor = payload.post_stream.posts
            .firstOrNull { it.id?.toString() == postId }
            ?.post_number
            ?.takeIf { it > 0 }
        val stream = payload.post_stream.stream.map { it.toString() }
        val floor = directFloor ?: stream.indexOf(postId).takeIf { it >= 0 }?.plus(1)
        if (floor != null) {
            floorsMap[postId] = floor
        }
        if (stream.isNotEmpty() && topicStreamIds[topicId] == null) {
            topicStreamIds[topicId] = stream
        }
        return floor
    }

    private fun pageFromToken(token: String): Int {
        val trimmed = token.trim()
        val parsed = trimmed.toHttpUrlOrNull()
        val queryPage = parsed?.queryParameter("page")
            ?: PAGE_QUERY_REGEX.find(trimmed.substringAfter('?', "").substringBefore('#'))
                ?.groupValues
                ?.getOrNull(1)
        return queryPage?.toIntOrNull()?.takeIf { it >= 1 } ?: 1
    }

    private fun formatTimeLabel(raw: String?): String {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return ""
        runCatching {
            val instant = java.time.Instant.parse(value)
            val local = instant.atZone(java.time.ZoneId.systemDefault())
            return LOCAL_TIME_FORMATTER.format(local)
        }
        val normalized = value.replace('T', ' ')
        return if (normalized.length >= 16) normalized.substring(0, 16) else normalized
    }

    private fun idJsonValue(raw: String): JsonPrimitive =
        raw.trim().toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(raw)

    private fun requireValidPathSegment(raw: String, fieldName: String): String {
        val trimmed = raw.trim()
        if (!DiscourseLinkResolver.isValidPathSegment(trimmed)) {
            throw ForumError.NetworkFailure(siteId, "非法的路径参数: $fieldName")
        }
        return trimmed
    }

    private fun encodePathSegment(raw: String): String =
        URLEncoder.encode(requireValidPathSegment(raw, "segment"), Charsets.UTF_8.name())
            .replace("+", "%20")

    private fun jsonPathForToken(token: String): String {
        val trimmed = token.trim()
        val parsed = trimmed.toHttpUrlOrNull()
        val (rawPath, query) = if (parsed != null) {
            val baseHost = baseUrl.toHttpUrlOrNull()?.host?.lowercase(java.util.Locale.ROOT)
            val tokenHost = parsed.host.lowercase(java.util.Locale.ROOT)
            val hostAllowed = baseHost != null && (
                tokenHost == baseHost ||
                    tokenHost.removePrefix("www.") == baseHost.removePrefix("www.")
                )
            if (!hostAllowed) {
                throw ForumError.NetworkFailure(siteId, "拒绝跨站分页游标")
            }
            parsed.encodedPath to parsed.encodedQuery?.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
        } else {
            val full = if (trimmed.startsWith("/")) trimmed else "/$trimmed"
            val withoutFragment = full.substringBefore('#')
            withoutFragment.substringBefore('?') to withoutFragment.substringAfter('?', "")
                .let { if (it.isEmpty()) "" else "?$it" }
        }
        val lowerPath = rawPath.lowercase(java.util.Locale.ROOT)
        if (rawPath.startsWith("//") ||
            rawPath.contains('\\') ||
            lowerPath.contains("%2e%2e") ||
            lowerPath.contains("%2f") ||
            lowerPath.contains("%5c") ||
            rawPath.split('/').any { it == ".." }
        ) {
            throw ForumError.NetworkFailure(siteId, "非法分页游标路径")
        }
        val trimmedPath = rawPath.trimEnd('/')
        val jsonPath = when {
            trimmedPath.isEmpty() -> "/latest.json"
            trimmedPath.endsWith(".json") -> trimmedPath
            else -> "$trimmedPath.json"
        }
        return jsonPath + query
    }

    private inline fun <reified T> decode(body: String): T = try {
        DiscourseJson.decodeFromString<T>(body)
    } catch (e: Exception) {
        throw ForumError.NetworkFailure(siteId, "数据解析失败", e)
    }

    private companion object {
        const val UNKNOWN_USERNAME = "unknown"
        val LOCAL_TIME_FORMATTER: java.time.format.DateTimeFormatter =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", java.util.Locale.ROOT)
        const val ACTION_LIKE = 2
        const val AVATAR_SIZE = "120"
        const val BOOKMARKABLE_TOPIC = "Topic"
        const val BOOKMARKABLE_POST = "Post"
        const val UNREAD_CACHE_COOLDOWN_MS = 120_000L
        const val PARALLEL_PARSE_THRESHOLD = 16
        const val CATEGORY_RETRY_COOLDOWN_MS = 30_000L
        const val ALL_BOARDS_SUFFIX = " (全部)"
        val PAGE_QUERY_REGEX = Regex("(?:^|&)page=(\\d+)")
    }
}
