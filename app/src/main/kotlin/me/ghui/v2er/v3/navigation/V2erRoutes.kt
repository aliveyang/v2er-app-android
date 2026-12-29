package me.ghui.v2er.v3.navigation

import kotlinx.serialization.Serializable

sealed interface V2erRoute {
    @Serializable
    data object Home : V2erRoute

    @Serializable
    data object DailyHot : V2erRoute

    @Serializable
    data object SpecialCare : V2erRoute

    @Serializable
    data class Star(val initialTab: Int = 0) : V2erRoute

    @Serializable
    data object Search : V2erRoute

    @Serializable
    data class Topic(val topicId: String) : V2erRoute

    @Serializable
    data class Node(val nodeName: String, val initialPage: Int = 1) : V2erRoute

    @Serializable
    data class Member(val username: String) : V2erRoute

    @Serializable
    data object Login : V2erRoute

    @Serializable
    data class TwoFactor(val once: String) : V2erRoute

    @Serializable
    data class GoogleSignIn(val once: String) : V2erRoute

    @Serializable
    data class CreateTopic(val initialNodeName: String? = null) : V2erRoute

    @Serializable
    data class AppendTopic(val topicId: String) : V2erRoute

    @Serializable
    data class Gallery(val imageUrls: List<String>, val initialIndex: Int = 0) : V2erRoute

    @Serializable
    data object MyUploads : V2erRoute

    @Serializable
    data object Settings : V2erRoute

    @Serializable
    data object DarkModeSettings : V2erRoute

    @Serializable
    data object NetworkSettings : V2erRoute

    @Serializable
    data class WapBrowser(val url: String, val title: String? = null) : V2erRoute

    @Serializable
    data object Faq : V2erRoute

    @Serializable
    data object Vshare : V2erRoute
}
