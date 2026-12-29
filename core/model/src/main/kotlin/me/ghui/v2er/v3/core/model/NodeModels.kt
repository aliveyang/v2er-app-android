package me.ghui.v2er.v3.core.model

import kotlinx.serialization.Serializable

@Serializable
data class NodeDetail(
    val id: Int = 0,
    val name: String,
    val title: String = "",
    val url: String = "",
    val topicsCount: Int = 0,
    val starsCount: Int = 0,
    val header: String = "",
    val createdEpochSeconds: Long = 0L,
    val avatar: String = "",
)

@Serializable
data class NodeTopicPage(
    val nodeName: String,
    val totalTopics: Int = 0,
    val isStarred: Boolean = false,
    val favoriteUrl: String? = null,
    val once: String? = null,
    val items: List<TopicSummary> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = false,
)

@Serializable
data class NodeOption(
    val id: String,
    val text: String,
    val topicsCount: Int = 0,
    val isHot: Boolean = false,
)
