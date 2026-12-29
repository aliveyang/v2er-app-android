package me.ghui.v2er.v3.core.model

import kotlinx.serialization.Serializable

@Serializable
data class UserSession(
    val username: String,
    val avatar: String = "",
    val userId: String = "",
    val isLoggedIn: Boolean = true,
)

@Serializable
data class UserTopicItem(
    val id: String,
    val title: String,
    val authorName: String = "",
    val nodeName: String = "",
    val nodeTitle: String = "",
    val time: String = "",
    val replyCount: Int = 0,
    val link: String = "",
)

@Serializable
data class UserReplyItem(
    val topicId: String,
    val topicTitle: String,
    val topicLink: String = "",
    val time: String = "",
    val contentHtml: String = "",
)

@Serializable
data class UserProfile(
    val username: String,
    val avatar: String = "",
    val description: String = "",
    val isOnline: Boolean = false,
    val isFollowed: Boolean = false,
    val isBlocked: Boolean = false,
    val followUrl: String? = null,
    val blockUrl: String? = null,
    val topics: List<UserTopicItem> = emptyList(),
    val replies: List<UserReplyItem> = emptyList(),
    val userId: String = "",
    val website: String = "",
    val twitter: String = "",
    val github: String = "",
    val location: String = "",
    val tagline: String = "",
    val bio: String = "",
    val createdEpochSeconds: Long = 0L,
)

@Serializable
data class NotificationItem(
    val id: String,
    val senderName: String,
    val senderAvatar: String = "",
    val title: String = "",
    val topicLink: String = "",
    val topicId: String = "",
    val contentHtml: String = "",
    val time: String = "",
)

@Serializable
data class NotificationPage(
    val items: List<NotificationItem> = emptyList(),
    val totalCount: Int = 0,
    val page: Int = 1,
    val hasMore: Boolean = false,
)

@Serializable
data class DailyCheckInInfo(
    val username: String = "",
    val avatar: String = "",
    val title: String = "",
    val consecutiveDays: Int = 0,
    val hasCheckedIn: Boolean = false,
    val once: String = "",
    val redeemUrl: String = "",
)

@Serializable
data class LoginParam(
    val usernameField: String,
    val passwordField: String,
    val once: String,
    val captchaField: String? = null,
    val problemHtml: String? = null,
) {
    val needsCaptcha: Boolean
        get() = !captchaField.isNullOrBlank()

    val isValid: Boolean
        get() = usernameField.isNotBlank() && passwordField.isNotBlank() && once.isNotBlank()
}

@Serializable
sealed interface AuthResult {
    @Serializable
    data class Success(
        val session: UserSession? = null,
        val message: String = "",
    ) : AuthResult

    @Serializable
    data class TwoFactorRequired(
        val once: String,
        val title: String = "",
    ) : AuthResult

    @Serializable
    data class Error(
        val message: String,
        val loginParam: LoginParam? = null,
    ) : AuthResult
}
