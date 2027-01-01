package me.ghui.v2er.v4.engine.discourse

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Tolerant JSON parser for Discourse public API payloads: unknown keys are ignored and missing
 * optional fields fall back to their defaults so older/newer Discourse versions keep working.
 */
internal val DiscourseJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

/**
 * Newer Discourse versions (including linux.do) serialize topic `tags` as objects
 * `[{"id": 31, "name": "AI", "slug": "ai"}]`, whereas older versions emit string arrays
 * `["ai", "android"]`. This serializer accepts both forms transparently.
 */
internal object DiscourseTagListSerializer : KSerializer<List<String>> {
    private val delegate = ListSerializer(String.serializer())
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun deserialize(decoder: Decoder): List<String> {
        val jsonDecoder = decoder as? JsonDecoder ?: return delegate.deserialize(decoder)
        val element = jsonDecoder.decodeJsonElement()
        val array = element as? JsonArray ?: return emptyList()
        return array.mapNotNull { item ->
            when (item) {
                is JsonPrimitive -> item.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                is JsonObject -> {
                    val name = (item["name"] as? JsonPrimitive)?.contentOrNull?.trim()
                    val text = (item["text"] as? JsonPrimitive)?.contentOrNull?.trim()
                    val slug = (item["slug"] as? JsonPrimitive)?.contentOrNull?.trim()
                    listOfNotNull(name, text, slug).firstOrNull { it.isNotEmpty() }
                }
                else -> null
            }
        }.distinct()
    }

    override fun serialize(encoder: Encoder, value: List<String>) {
        delegate.serialize(encoder, value)
    }
}

@Serializable
internal data class DiscourseUserDto(
    val id: Int? = null,
    val username: String = "",
    val name: String? = null,
    val avatar_template: String? = null,
)

@Serializable
internal data class DiscoursePosterDto(
    val user_id: Int? = null,
    val description: String? = null,
)

@Serializable
internal data class DiscourseTopicListDto(
    val topics: List<DiscourseTopicDto> = emptyList(),
    val more_topics_url: String? = null,
)

@Serializable
internal data class DiscourseTopicListPayload(
    val users: List<DiscourseUserDto> = emptyList(),
    val topic_list: DiscourseTopicListDto = DiscourseTopicListDto(),
)

@Serializable
internal data class DiscourseTopicDto(
    val id: Long? = null,
    val title: String? = null,
    val fancy_title: String? = null,
    val slug: String? = null,
    val posts_count: Int? = null,
    val reply_count: Int? = null,
    val views: Int? = null,
    val like_count: Int? = null,
    val category_id: Int? = null,
    @Serializable(with = DiscourseTagListSerializer::class)
    val tags: List<String> = emptyList(),
    val pinned: Boolean = false,
    val pinned_globally: Boolean = false,
    val closed: Boolean = false,
    val created_at: String? = null,
    val last_posted_at: String? = null,
    val bumped_at: String? = null,
    val excerpt: String? = null,
    val posters: List<DiscoursePosterDto> = emptyList(),
)

@Serializable
internal data class DiscourseActionSummaryDto(
    val id: Int? = null,
    val count: Int? = null,
    val acted: Boolean? = null,
)

@Serializable
internal data class DiscourseReactionDto(
    val id: String = "",
    val count: Int = 0,
    val acted: Boolean? = null,
)

@Serializable
internal data class DiscourseCurrentReactionDto(
    val id: String = "",
)

@Serializable
internal data class DiscoursePostDto(
    val id: Long? = null,
    val topic_id: Long? = null,
    val username: String? = null,
    val name: String? = null,
    val avatar_template: String? = null,
    val user_id: Int? = null,
    val post_number: Int? = null,
    val reply_to_post_number: Int? = null,
    val cooked: String? = null,
    val created_at: String? = null,
    val actions_summary: List<DiscourseActionSummaryDto> = emptyList(),
    val reactions: List<DiscourseReactionDto> = emptyList(),
    val current_user_reaction: DiscourseCurrentReactionDto? = null,
    val current_user_used_main_reaction: Boolean? = null,
    val reaction_users_count: Int? = null,
)

@Serializable
internal data class DiscoursePostStreamDto(
    val posts: List<DiscoursePostDto> = emptyList(),
    val stream: List<Long> = emptyList(),
)

@Serializable
internal data class DiscoursePostStreamPayload(
    val post_stream: DiscoursePostStreamDto = DiscoursePostStreamDto(),
)

@Serializable
internal data class DiscourseBookmarkDto(
    val id: Long? = null,
    val bookmarkable_id: Long? = null,
    val bookmarkable_type: String? = null,
)

@Serializable
internal data class DiscourseTopicDetailsDto(
    val created_by: DiscourseUserDto? = null,
)

@Serializable
internal data class DiscourseTopicPayload(
    val id: Long? = null,
    val title: String? = null,
    val fancy_title: String? = null,
    val slug: String? = null,
    val posts_count: Int? = null,
    val views: Int? = null,
    val like_count: Int? = null,
    val category_id: Int? = null,
    @Serializable(with = DiscourseTagListSerializer::class)
    val tags: List<String> = emptyList(),
    val created_at: String? = null,
    val bookmarked: Boolean? = null,
    val bookmark_id: Long? = null,
    val bookmarks: List<DiscourseBookmarkDto> = emptyList(),
    val closed: Boolean? = null,
    val archived: Boolean? = null,
    val details: DiscourseTopicDetailsDto? = null,
    val post_stream: DiscoursePostStreamDto = DiscoursePostStreamDto(),
)

@Serializable
internal data class DiscourseCategoryDto(
    val id: Int? = null,
    val name: String? = null,
    val color: String? = null,
    val slug: String? = null,
    val topic_count: Int? = null,
    val description_text: String? = null,
    val parent_category_id: Int? = null,
    val subcategory_list: List<DiscourseCategoryDto> = emptyList(),
)

@Serializable
internal data class DiscourseCategoryListDto(
    val categories: List<DiscourseCategoryDto> = emptyList(),
)

@Serializable
internal data class DiscourseCategoriesPayload(
    val category_list: DiscourseCategoryListDto = DiscourseCategoryListDto(),
)

@Serializable
internal data class DiscourseSearchPostDto(
    val topic_id: Long? = null,
    val blurb: String? = null,
    val username: String? = null,
    val post_number: Int? = null,
)

@Serializable
internal data class DiscourseGroupedSearchResultDto(
    val more_full_page_results: Boolean? = null,
    val more_posts: JsonElement? = null,
)

@Serializable
internal data class DiscourseSearchPayload(
    val posts: List<DiscourseSearchPostDto> = emptyList(),
    val topics: List<DiscourseTopicDto> = emptyList(),
    val users: List<DiscourseUserDto> = emptyList(),
    val grouped_search_result: DiscourseGroupedSearchResultDto? = null,
)

@Serializable
internal data class DiscourseMemberUserDto(
    val id: Int? = null,
    val username: String = "",
    val name: String? = null,
    val avatar_template: String? = null,
    val bio_raw: String? = null,
    val bio_excerpt: String? = null,
    val created_at: String? = null,
    val trust_level: Int? = null,
    val topic_count: Int? = null,
    val post_count: Int? = null,
    val likes_given: Int? = null,
    val likes_received: Int? = null,
)

@Serializable
internal data class DiscourseMemberPayload(
    val user: DiscourseMemberUserDto? = null,
)

@Serializable
internal data class DiscourseUserSummaryDto(
    val topic_count: Int? = null,
    val post_count: Int? = null,
    val likes_given: Int? = null,
    val likes_received: Int? = null,
)

@Serializable
internal data class DiscourseMemberSummaryPayload(
    val user_summary: DiscourseUserSummaryDto? = null,
)

@Serializable
internal data class DiscourseUserBookmarkDto(
    val id: Long? = null,
    val topic_id: Long? = null,
    val slug: String? = null,
    val title: String? = null,
    val fancy_title: String? = null,
    val category_id: Int? = null,
    @Serializable(with = DiscourseTagListSerializer::class)
    val tags: List<String> = emptyList(),
    val highest_post_number: Int? = null,
    val bumped_at: String? = null,
    val created_at: String? = null,
    val updated_at: String? = null,
    val excerpt: String? = null,
    val user: DiscourseUserDto? = null,
)

@Serializable
internal data class DiscourseUserBookmarkListDto(
    val more_bookmarks_url: String? = null,
    val bookmarks: List<DiscourseUserBookmarkDto> = emptyList(),
)

@Serializable
internal data class DiscourseUserBookmarksPayload(
    val user_bookmark_list: DiscourseUserBookmarkListDto = DiscourseUserBookmarkListDto(),
)

@Serializable
internal data class DiscourseNotificationDataDto(
    val topic_title: String? = null,
    val display_username: String? = null,
    val original_username: String? = null,
    val username: String? = null,
    val avatar_template: String? = null,
    val excerpt: String? = null,
    val slug: String? = null,
    val topic_id: Long? = null,
)

@Serializable
internal data class DiscourseNotificationDto(
    val id: Long? = null,
    val notification_type: Int? = null,
    val read: Boolean = false,
    val created_at: String? = null,
    val post_number: Int? = null,
    val topic_id: Long? = null,
    val slug: String? = null,
    val fancy_title: String? = null,
    val data: DiscourseNotificationDataDto = DiscourseNotificationDataDto(),
)

@Serializable
internal data class DiscourseNotificationsPayload(
    val notifications: List<DiscourseNotificationDto> = emptyList(),
    val total_rows_notifications: Int? = null,
    val load_more_notifications: String? = null,
)

@Serializable
internal data class DiscourseCurrentUserDto(
    val id: Int? = null,
    val username: String = "",
    val name: String? = null,
    val avatar_template: String? = null,
    val unread_notifications: Int? = null,
    val unread_high_priority_notifications: Int? = null,
)

@Serializable
internal data class DiscourseCurrentSessionPayload(
    val current_user: DiscourseCurrentUserDto? = null,
    val csrf: String? = null,
)

@Serializable
internal data class DiscourseCsrfPayload(
    val csrf: String = "",
)
