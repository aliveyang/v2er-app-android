package me.ghui.v2er.v4.core.forum

/**
 * 信息流数据源契约。
 */
interface FeedSource {
    suspend fun getTabs(): List<FeedTab>

    suspend fun getFeed(
        tabId: String,
        cursor: PageCursor = PageCursor.Initial,
        forceRefresh: Boolean = false,
    ): PagedResult<TopicCard>
}

/**
 * 话题详情、楼层流与轻量互动契约。
 */
interface TopicSource {
    suspend fun getTopicDetail(
        topicId: String,
        initialFloor: Int? = null,
    ): TopicDetailPage

    suspend fun getMorePosts(
        topicId: String,
        cursor: PageCursor,
    ): PagedResult<PostItem>

    suspend fun reply(draft: ReplyDraft): PostItem

    suspend fun setBookmarked(
        topicId: String,
        bookmarked: Boolean,
    ): ActionFeedback

    suspend fun likeTopic(topicId: String): ActionFeedback

    suspend fun likePost(
        topicId: String,
        postId: String,
    ): ActionFeedback
}

/**
 * 版块 / 节点 / 分类数据源契约。
 */
interface BoardSource {
    suspend fun getBoardGroups(forceRefresh: Boolean = false): List<BoardGroup>

    suspend fun getBoardTopics(
        boardId: String,
        cursor: PageCursor = PageCursor.Initial,
        forceRefresh: Boolean = false,
    ): PagedResult<TopicCard>
}

/**
 * 可选：搜索数据源契约。
 */
interface SearchSource {
    suspend fun search(
        query: SearchQuery,
        cursor: PageCursor = PageCursor.Initial,
    ): PagedResult<TopicCard>
}

/**
 * 可选：用户主页数据源契约。
 */
interface MemberSource {
    suspend fun getMemberProfile(usernameOrId: String): MemberProfile
}

/**
 * 可选：基础通知数据源契约。
 */
interface NotificationSource {
    suspend fun getNotifications(
        cursor: PageCursor = PageCursor.Initial,
    ): PagedResult<NotificationItem>

    suspend fun getUnreadCount(): Int
}

/**
 * 可选：收藏 / 书签话题列表数据源契约。
 */
interface BookmarkSource {
    suspend fun getBookmarkedTopics(
        cursor: PageCursor = PageCursor.Initial,
        forceRefresh: Boolean = false,
    ): PagedResult<TopicCard>
}

/**
 * 站点认证契约（支持 WebView 登录回调同步与当前会话查询）。
 */
interface AuthSource {
    val loginWebUrl: String

    suspend fun fetchCurrentAccount(): UserAccount?

    suspend fun logout()
}

/**
 * 跨站深链匹配结果。
 */
sealed interface ResolvedSiteLink {
    val siteId: SiteId

    data class Topic(
        override val siteId: SiteId,
        val topicId: String,
        val floor: Int? = null,
    ) : ResolvedSiteLink

    data class Board(
        override val siteId: SiteId,
        val boardId: String,
    ) : ResolvedSiteLink

    data class Member(
        override val siteId: SiteId,
        val usernameOrId: String,
    ) : ResolvedSiteLink
}

/**
 * 单个论坛站点的顶层多态契约。
 * 任何新站点只需实现此接口并注册进 [SiteRegistry]，即可无缝接入整个极简 UI 壳。
 */
interface ForumSite {
    val descriptor: SiteDescriptor
    val feed: FeedSource
    val topic: TopicSource
    val boards: BoardSource
    val auth: AuthSource

    val search: SearchSource? get() = null
    val members: MemberSource? get() = null
    val notifications: NotificationSource? get() = null
    val bookmarks: BookmarkSource? get() = null

    fun resolveUrl(url: String): ResolvedSiteLink? = null
}

/**
 * 站点注册表：负责按 [SiteId] 路由站点实例与跨站深链解析。
 */
interface SiteRegistry {
    val sites: List<ForumSite>

    fun get(siteId: SiteId): ForumSite

    fun find(siteId: SiteId): ForumSite?

    fun resolveUrl(url: String): ResolvedSiteLink?
}

class InMemorySiteRegistry(
    registeredSites: List<ForumSite>,
) : SiteRegistry {
    private val siteMap: Map<SiteId, ForumSite>

    init {
        val map = LinkedHashMap<SiteId, ForumSite>(registeredSites.size)
        for (site in registeredSites) {
            val id = site.descriptor.id
            require(id !in map) { "Duplicate ForumSite registration for id=$id" }
            map[id] = site
        }
        siteMap = map
    }

    override val sites: List<ForumSite>
        get() = siteMap.values.toList()

    override fun get(siteId: SiteId): ForumSite =
        siteMap[siteId] ?: throw IllegalArgumentException("Unknown siteId: $siteId")

    override fun find(siteId: SiteId): ForumSite? = siteMap[siteId]

    override fun resolveUrl(url: String): ResolvedSiteLink? {
        for (site in siteMap.values) {
            site.resolveUrl(url)?.let { return it }
        }
        return null
    }
}
