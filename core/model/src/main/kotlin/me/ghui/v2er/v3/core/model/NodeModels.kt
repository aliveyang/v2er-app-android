package me.ghui.v2er.v3.core.model

import kotlinx.serialization.Serializable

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
