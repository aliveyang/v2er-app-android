package me.ghui.v2er.v4.core.forum

import kotlinx.serialization.Serializable

/**
 * 信息流动态 Tab（替代硬编码枚举），由各站点按自身结构声明。
 */
@Serializable
data class FeedTab(
    val id: String,
    val title: String,
    val requiresAuth: Boolean = false,
)

/**
 * 版块 / 节点 / 分类引用。
 */
@Serializable
data class BoardRef(
    val id: String,
    val name: String,
    val iconUrl: String? = null,
    val description: String = "",
    val topicCount: Int? = null,
    val parentId: String? = null,
    val colorHex: Long? = null,
)

@Serializable
data class BoardGroup(
    val title: String,
    val boards: List<BoardRef>,
)

@Serializable
data class AuthorSummary(
    val id: String,
    val username: String,
    val displayName: String = username,
    val avatarUrl: String = "",
    val badge: String? = null,
)

/**
 * 统一信息流卡片模型。
 */
@Serializable
data class TopicCard(
    val siteId: SiteId,
    val id: String,
    val title: String,
    val author: AuthorSummary,
    val board: BoardRef? = null,
    val tags: List<String> = emptyList(),
    val replyCount: Int = 0,
    val viewCount: Int? = null,
    val likeCount: Int? = null,
    val lastActivityLabel: String = "",
    val lastReplyAuthor: String? = null,
    val excerpt: String? = null,
    val isPinned: Boolean = false,
    val isClosed: Boolean = false,
    val webUrl: String = "",
)

/**
 * 话题附言（如 V2EX Append）等补充段落。
 */
@Serializable
data class TopicAppendixBlock(
    val index: Int,
    val metaLabel: String,
    val blocks: List<ContentBlock>,
)

@Serializable
data class ReactionSummary(
    val key: String,
    val label: String,
    val count: Int,
    val reactedByMe: Boolean = false,
)

/**
 * 话题/回复中可供 UI 展示的互动状态（不含任何协议私有 token 或 URL）。
 */
@Serializable
data class TopicInteractionState(
    val isBookmarked: Boolean = false,
    val isLiked: Boolean = false,
    val canReply: Boolean = false,
    val canLike: Boolean = false,
    val canBookmark: Boolean = false,
    val canOpenInBrowser: Boolean = true,
)

/**
 * 统一话题头与正文模型。
 */
@Serializable
data class TopicDetail(
    val siteId: SiteId,
    val id: String,
    val title: String,
    val author: AuthorSummary,
    val board: BoardRef? = null,
    val tags: List<String> = emptyList(),
    val createdLabel: String = "",
    val viewCount: Int? = null,
    val replyCount: Int = 0,
    val likeCount: Int = 0,
    val blocks: List<ContentBlock> = emptyList(),
    val appendices: List<TopicAppendixBlock> = emptyList(),
    val interaction: TopicInteractionState = TopicInteractionState(),
    val webUrl: String = "",
    val noticeMessage: String? = null,
)

/**
 * 统一楼层回复模型。
 */
@Serializable
data class PostItem(
    val id: String,
    val floor: Int,
    val author: AuthorSummary,
    val createdLabel: String = "",
    val blocks: List<ContentBlock> = emptyList(),
    val replyToFloor: Int? = null,
    val replyToAuthor: String? = null,
    val isOp: Boolean = false,
    val likeCount: Int = 0,
    val isLiked: Boolean = false,
    val reactions: List<ReactionSummary> = emptyList(),
)

/**
 * 话题详情首屏聚合响应：包含正文头 + 当前一批楼层 + 下一页游标。
 */
@Serializable
data class TopicDetailPage(
    val detail: TopicDetail,
    val posts: PagedResult<PostItem>,
    val totalFloors: Int? = null,
)

@Serializable
data class ReplyDraft(
    val topicId: String,
    val content: String,
    val replyToPostId: String? = null,
    val replyToFloor: Int? = null,
)

@Serializable
data class ActionFeedback(
    val success: Boolean,
    val message: String = "",
)

@Serializable
data class UserAccount(
    val siteId: SiteId,
    val userId: String,
    val username: String,
    val displayName: String = username,
    val avatarUrl: String = "",
    val unreadNotifications: Int = 0,
)

@Serializable
data class MemberProfile(
    val siteId: SiteId,
    val author: AuthorSummary,
    val bio: String = "",
    val joinedLabel: String = "",
    val stats: List<ProfileStat> = emptyList(),
    val recentTopics: List<TopicCard> = emptyList(),
    val webUrl: String = "",
)

@Serializable
data class ProfileStat(
    val label: String,
    val value: String,
)

@Serializable
data class NotificationItem(
    val id: String,
    val title: String,
    val excerpt: String = "",
    val actorName: String = "",
    val actorAvatarUrl: String = "",
    val createdLabel: String = "",
    val isRead: Boolean = false,
    val targetTopicId: String? = null,
    val targetFloor: Int? = null,
    val webUrl: String = "",
)

@Serializable
data class SearchQuery(
    val keyword: String,
    val boardId: String? = null,
    val sort: SearchSort = SearchSort.RELEVANCE,
)

@Serializable
enum class SearchSort {
    RELEVANCE,
    LATEST,
}
