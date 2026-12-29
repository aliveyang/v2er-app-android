package me.ghui.v2er.v3.feature.topic

import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.model.ReplySortOrder
import me.ghui.v2er.v3.core.model.TopicActionState
import me.ghui.v2er.v3.core.model.TopicDetail
import me.ghui.v2er.v3.core.model.TopicReply

data class TopicUiState(
    val topicId: String = "",
    val detail: TopicDetail? = null,
    val replies: List<TopicReply> = emptyList(),
    val actionState: TopicActionState = TopicActionState(),
    val currentPage: Int = 1,
    val totalPages: Int = 1,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val loadMoreError: String? = null,
    val errorMessage: String? = null,
    val isShowingCachedTopic: Boolean = false,
    val isSyncingFresh: Boolean = false,
    val isLoggedIn: Boolean = false,
    val settings: AppSettings = AppSettings(),
    val replySortOrder: ReplySortOrder = ReplySortOrder.BY_TIME,
    val isScanInReverse: Boolean = false,
    val onlyOp: Boolean = false,
    val replyInput: String = "",
    val isReplyBarExpanded: Boolean = false,
    val isSendingReply: Boolean = false,
    val isUploadingImage: Boolean = false,
    val isPerformingAction: Boolean = false,
    val pendingThankReplyIds: Set<String> = emptySet(),
    val pendingIgnoreReplyIds: Set<String> = emptySet(),
    val mentionSuggestions: List<String> = emptyList(),
    val mentionedSheetMember: String? = null,
    val sortedReplies: List<TopicReply> = computeSortedReplies(
        replies = replies,
        opUsername = detail?.authorName,
        replySortOrder = replySortOrder,
        isScanInReverse = isScanInReverse,
        onlyOp = onlyOp,
    ),
    val participants: List<String> = computeParticipants(
        opUsername = detail?.authorName,
        replies = replies,
    ),
) {
    val hasMorePages: Boolean
        get() = currentPage < totalPages

    val mentionedSheetReplies: List<TopicReply>
        get() {
            val target = mentionedSheetMember?.trim().orEmpty()
            if (target.isEmpty()) return emptyList()
            return replies.filter { it.authorName.equals(target, ignoreCase = true) }
        }

    fun recomputeDerived(): TopicUiState = copy(
        sortedReplies = computeSortedReplies(
            replies = replies,
            opUsername = detail?.authorName,
            replySortOrder = replySortOrder,
            isScanInReverse = isScanInReverse,
            onlyOp = onlyOp,
        ),
        participants = computeParticipants(
            opUsername = detail?.authorName,
            replies = replies,
        ),
    )

    companion object {
        fun computeSortedReplies(
            replies: List<TopicReply>,
            opUsername: String?,
            replySortOrder: ReplySortOrder,
            isScanInReverse: Boolean,
            onlyOp: Boolean,
        ): List<TopicReply> {
            val base = if (onlyOp && !opUsername.isNullOrBlank()) {
                replies.filter { it.authorName.equals(opUsername, ignoreCase = true) }
            } else {
                replies
            }
            return when (replySortOrder) {
                ReplySortOrder.BY_TIME -> {
                    if (isScanInReverse) {
                        base.sortedByDescending { it.floor }
                    } else {
                        base.sortedBy { it.floor }
                    }
                }
                ReplySortOrder.BY_POPULAR -> {
                    if (isScanInReverse) {
                        base.sortedWith(
                            compareBy<TopicReply> { it.thanksCount }.thenByDescending { it.floor },
                        )
                    } else {
                        base.sortedWith(
                            compareByDescending<TopicReply> { it.thanksCount }.thenBy { it.floor },
                        )
                    }
                }
            }
        }

        fun computeParticipants(
            opUsername: String?,
            replies: List<TopicReply>,
        ): List<String> {
            val seen = LinkedHashSet<String>()
            val author = opUsername?.trim().orEmpty()
            if (author.isNotEmpty()) {
                seen.add(author)
            }
            for (reply in replies) {
                val name = reply.authorName.trim()
                if (name.isNotEmpty()) {
                    seen.add(name)
                }
            }
            return seen.toList()
        }
    }
}

sealed interface TopicUiEvent {
    data class ShowSnackbar(
        val message: String,
        val actionLabel: String? = null,
        val requireLogin: Boolean = false,
    ) : TopicUiEvent

    data object TopicIgnored : TopicUiEvent
    data object ReplySent : TopicUiEvent
}

internal object MentionAutocomplete {
    private val MENTION_TRIGGER_REGEX = Regex("(?:^|\\s)@([A-Za-z0-9_-]*)$")

    fun extractQuery(input: String): String? {
        val match = MENTION_TRIGGER_REGEX.find(input) ?: return null
        return match.groupValues[1]
    }

    fun filterSuggestions(input: String, participants: List<String>): List<String> {
        val query = extractQuery(input) ?: return emptyList()
        if (participants.isEmpty()) return emptyList()
        return if (query.isEmpty()) {
            participants.take(8)
        } else {
            participants
                .filter { it.contains(query, ignoreCase = true) }
                .sortedWith(
                    compareByDescending<String> { it.startsWith(query, ignoreCase = true) }
                        .thenBy { it.lowercase() },
                )
                .take(8)
        }
    }

    fun applyMention(input: String, username: String): String {
        val match = MENTION_TRIGGER_REGEX.find(input)
        if (match == null) {
            val prefix = if (input.isNotEmpty() && !input.last().isWhitespace()) "$input " else input
            return "$prefix@$username "
        }
        val atIndex = input.lastIndexOf('@')
        if (atIndex < 0) return "$input@$username "
        return input.substring(0, atIndex) + "@$username "
    }
}
