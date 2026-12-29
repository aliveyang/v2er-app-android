package me.ghui.v2er.v3.core.model

import kotlinx.serialization.Serializable

@Serializable
data class SoV2exHit(
    val id: String,
    val title: String,
    val content: String = "",
    val nodeId: String = "",
    val replies: Long = 0L,
    val created: String = "",
    val member: String = "",
)

@Serializable
data class SoV2exSearchResult(
    val total: Int = 0,
    val hits: List<SoV2exHit> = emptyList(),
)
