package me.ghui.v2er.v3.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class HomeTab(
    val tabKey: String,
    val displayName: String,
) {
    ALL("all", "全部"),
    TECH("tech", "技术"),
    CREATIVE("creative", "创意"),
    PLAY("play", "好玩"),
    APPLE("apple", "Apple"),
    JOBS("jobs", "酷工作"),
    DEALS("deals", "交易"),
    CITY("city", "城市"),
    QNA("qna", "问与答"),
    HOT("hot", "最热"),
    R2("r2", "R2"),
    MEMBERS("members", "关注");

    companion object {
        fun fromKey(key: String?): HomeTab {
            if (key.isNullOrBlank()) return ALL
            return entries.firstOrNull { it.tabKey.equals(key, ignoreCase = true) } ?: ALL
        }
    }
}

@Serializable
data class TopicSummary(
    val id: String,
    val title: String,
    val authorName: String,
    val authorAvatar: String = "",
    val nodeName: String = "",
    val nodeTitle: String = "",
    val replyCount: Int = 0,
    val lastReplyTime: String = "",
    val lastReplyAuthor: String = "",
    val topicUrl: String = "",
)

@Serializable
data class NewsPage(
    val items: List<TopicSummary> = emptyList(),
    val unreadCount: Int = 0,
    val page: Int = 1,
    val totalCount: Int = 0,
    val hasMore: Boolean = false,
    val isTwoStepRequired: Boolean = false,
)

@Serializable
data class XnaItem(
    val title: String,
    val link: String,
    val avatar: String = "",
    val source: String = "",
    val author: String = "",
    val time: String = "",
)

@Serializable
data class XnaPage(
    val items: List<XnaItem> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = false,
)

@Serializable
data class NodeNavItem(
    val name: String,
    val title: String,
    val link: String = "",
)

@Serializable
data class NodeNavGroup(
    val category: String,
    val nodes: List<NodeNavItem> = emptyList(),
)

@Serializable
data class DailyHotItem(
    val id: String,
    val title: String,
    val url: String = "",
    val content: String = "",
    val replyCount: Int = 0,
    val createdEpochSeconds: Long = 0L,
    val authorId: String = "",
    val authorName: String = "",
    val authorAvatar: String = "",
    val nodeId: String = "",
    val nodeName: String = "",
    val nodeTitle: String = "",
    val nodeAvatar: String = "",
)

@Serializable
data class StarredNodeItem(
    val name: String,
    val title: String,
    val avatar: String = "",
    val topicCount: Int = 0,
    val link: String = "",
)
