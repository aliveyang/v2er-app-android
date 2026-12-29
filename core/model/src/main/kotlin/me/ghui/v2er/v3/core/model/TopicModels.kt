package me.ghui.v2er.v3.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ReplySortOrder {
    BY_TIME,
    BY_POPULAR,
}

@Serializable
data class TopicAppendix(
    val index: Int,
    val meta: String = "",
    val contentHtml: String = "",
)

@Serializable
data class TopicDetail(
    val id: String,
    val title: String,
    val contentHtml: String = "",
    val appendices: List<TopicAppendix> = emptyList(),
    val authorName: String = "",
    val authorAvatar: String = "",
    val nodeName: String = "",
    val nodeTitle: String = "",
    val createdTime: String = "",
    val viewCount: Int = 0,
    val replyCount: Int = 0,
    val topicUrl: String = "",
    val problemTitle: String = "",
    val problemTips: List<String> = emptyList(),
) {
    val hasProblem: Boolean
        get() = problemTitle.isNotBlank() || problemTips.isNotEmpty()
}

@Serializable
data class TopicReply(
    val id: String,
    val floor: Int,
    val authorName: String,
    val authorAvatar: String = "",
    val contentHtml: String = "",
    val time: String = "",
    val thanksCount: Int = 0,
    val isThanked: Boolean = false,
    val isOp: Boolean = false,
)

@Serializable
data class TopicActionState(
    val once: String = "",
    val tParam: String = "",
    val isStarred: Boolean = false,
    val isThanked: Boolean = false,
    val canSendThanks: Boolean = false,
    val isIgnored: Boolean = false,
    val isReported: Boolean = false,
    val canReport: Boolean = false,
    val canAppend: Boolean = false,
    val stickyUrl: String? = null,
    val fadeUrl: String? = null,
    val reportUrl: String? = null,
    val unstarUrl: String? = null,
    val starUrl: String? = null,
    val ignoreUrl: String? = null,
    val thankUrl: String? = null,
) {
    val canSticky: Boolean get() = !stickyUrl.isNullOrBlank()
    val canFade: Boolean get() = !fadeUrl.isNullOrBlank()
}

@Serializable
data class TopicPage(
    val detail: TopicDetail,
    val replies: List<TopicReply> = emptyList(),
    val actionState: TopicActionState = TopicActionState(),
    val currentPage: Int = 1,
    val totalPages: Int = 1,
)

@Serializable
data class CreateTopicPage(
    val once: String = "",
    val hotNodeIds: List<String> = emptyList(),
    val isBanned: Boolean = false,
    val bannedMessage: String = "",
    val problemTitle: String = "",
    val problemTips: List<String> = emptyList(),
) {
    val isValid: Boolean get() = once.isNotBlank() && !isBanned
}

@Serializable
data class AppendTopicPage(
    val once: String = "",
    val tips: List<String> = emptyList(),
    val problemTitle: String = "",
    val problemTips: List<String> = emptyList(),
) {
    val isValid: Boolean get() = once.isNotBlank()
}

@Serializable
data class ThankResult(
    val success: Boolean,
    val balanceHtml: String = "",
    val message: String = "",
)
