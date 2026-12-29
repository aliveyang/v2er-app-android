package me.ghui.v2er.v3.core.model

import kotlinx.serialization.Serializable

@Serializable
data class ImgurUploadItem(
    val id: String,
    val link: String,
    val thumbnailLink: String = "",
    val deleteHash: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val size: Long = 0L,
    val mimeType: String = "",
    val uploadedAtEpochSeconds: Long = 0L,
)

@Serializable
data class VshareItem(
    val id: String,
    val name: String,
    val description: String = "",
    val url: String = "",
    val icon: String = "",
    val iconClass: String = "",
)

@Serializable
data class VshareVersionInfo(
    val version: Int = 0,
    val lastUpdated: String = "",
    val items: List<VshareItem> = emptyList(),
)
