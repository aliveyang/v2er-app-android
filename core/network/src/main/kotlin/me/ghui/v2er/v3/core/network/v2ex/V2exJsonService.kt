package me.ghui.v2er.v3.core.network.v2ex

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.model.DailyHotItem
import me.ghui.v2er.v3.core.model.NodeDetail
import me.ghui.v2er.v3.core.model.NodeOption
import me.ghui.v2er.v3.core.model.NotificationItem
import me.ghui.v2er.v3.core.model.NotificationPage
import me.ghui.v2er.v3.core.model.TopicDetail
import me.ghui.v2er.v3.core.model.TopicReply
import me.ghui.v2er.v3.core.model.TopicSummary
import me.ghui.v2er.v3.core.model.UserProfile
import me.ghui.v2er.v3.core.network.client.ApiClient
import me.ghui.v2er.v3.core.network.client.NetworkConfigProvider
import me.ghui.v2er.v3.core.network.client.V2exConstants
import me.ghui.v2er.v3.core.network.client.awaitBodyString
import me.ghui.v2er.v3.core.network.v2ex.parser.ParserUtils
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

/**
 * V2EX public JSON API (`/api/...`) and optional V2EX API v2 (`/api/v2/...`) with Bearer Token.
 */
class V2exJsonService(
    private val client: OkHttpClient,
    private val json: Json,
    private val configProvider: NetworkConfigProvider,
    private val baseUrl: String = V2exConstants.BASE_URL,
) {
    // --- Public V1 JSON Endpoints ---

    suspend fun fetchDailyHot(): List<DailyHotItem> {
        val (body, _) = getJson("$baseUrl/api/topics/hot.json")
        return parseJson {
            val dtos = json.decodeFromString<List<DailyHotDto>>(body)
            dtos.map { dto ->
                DailyHotItem(
                    id = dto.id.toString(),
                    title = dto.title,
                    url = dto.url,
                    content = dto.content,
                    replyCount = dto.replies,
                    createdEpochSeconds = dto.created,
                    authorId = dto.member?.id?.toString().orEmpty(),
                    authorName = dto.member?.username.orEmpty(),
                    authorAvatar = ParserUtils.normalizeAvatar(dto.member?.avatarLarge),
                    nodeId = dto.node?.id?.toString().orEmpty(),
                    nodeName = dto.node?.name.orEmpty(),
                    nodeTitle = dto.node?.title.orEmpty(),
                    nodeAvatar = ParserUtils.normalizeAvatar(dto.node?.avatarLarge),
                )
            }
        }
    }

    suspend fun fetchNodeDetail(nodeName: String): NodeDetail {
        val url = "$baseUrl/api/nodes/show.json".toHttpUrl().newBuilder()
            .addQueryParameter("name", nodeName)
            .build()
        val (body, _) = getJson(url.toString())
        return parseJson { json.decodeFromString<NodeDetailDto>(body).toModel() }
    }

    suspend fun fetchAllNodeOptions(): List<NodeOption> {
        val (body, _) = getJson("$baseUrl/api/nodes/s2.json")
        return parseJson {
            val dtos = json.decodeFromString<List<NodeOptionDto>>(body)
            dtos.map { dto ->
                NodeOption(
                    id = dto.id,
                    text = dto.text,
                    topicsCount = dto.topics,
                    isHot = false,
                )
            }
        }
    }

    suspend fun fetchMemberJson(username: String): UserProfile {
        val url = "$baseUrl/api/members/show.json".toHttpUrl().newBuilder()
            .addQueryParameter("username", username)
            .build()
        val (body, _) = getJson(url.toString())
        return parseJson {
            val dto = json.decodeFromString<MemberDto>(body)
            UserProfile(
                username = dto.username.ifEmpty { username },
                avatar = ParserUtils.normalizeAvatar(dto.avatarLarge),
                userId = dto.id.toString(),
                website = dto.website,
                twitter = dto.twitter,
                github = dto.github,
                location = dto.location,
                tagline = dto.tagline,
                bio = dto.bio,
                createdEpochSeconds = dto.created,
            )
        }
    }

    // --- Optional V2EX API v2 Bearer Token Endpoints ---

    fun hasApiV2Token(): Boolean = configProvider.currentConfig().hasApiV2Token

    suspend fun fetchNodeV2(nodeName: String, tokenOverride: String? = null): NodeDetail {
        val token = requireBearerToken(tokenOverride)
        val (body, _) = getJson("$baseUrl/api/v2/nodes/$nodeName", bearerToken = token)
        return parseJson {
            val envelope = json.decodeFromString<ApiV2Envelope<NodeDetailDto>>(body)
            requireNotNull(envelope.result) { envelope.message.ifEmpty { "Empty API v2 node result" } }.toModel()
        }
    }

    suspend fun fetchNodeTopicsV2(
        nodeName: String,
        page: Int = 1,
        tokenOverride: String? = null,
    ): List<TopicSummary> {
        val token = requireBearerToken(tokenOverride)
        val url = "$baseUrl/api/v2/nodes/$nodeName/topics".toHttpUrl().newBuilder()
            .addQueryParameter("p", page.coerceAtLeast(1).toString())
            .build()
        val (body, _) = getJson(url.toString(), bearerToken = token)
        return parseJson {
            val envelope = json.decodeFromString<ApiV2Envelope<List<ApiV2TopicDto>>>(body)
            envelope.result.orEmpty().map { dto ->
                TopicSummary(
                    id = dto.id.toString(),
                    title = dto.title,
                    authorName = dto.member?.username.orEmpty(),
                    authorAvatar = ParserUtils.normalizeAvatar(dto.member?.avatar),
                    nodeName = dto.node?.name ?: nodeName,
                    nodeTitle = dto.node?.title ?: nodeName,
                    replyCount = dto.replies,
                    lastReplyTime = dto.lastModified.toString(),
                    lastReplyAuthor = dto.lastReplyBy,
                    topicUrl = dto.url.ifEmpty { "$baseUrl/t/${dto.id}" },
                )
            }
        }
    }

    suspend fun fetchTopicV2(topicId: String, tokenOverride: String? = null): TopicDetail {
        val token = requireBearerToken(tokenOverride)
        val (body, _) = getJson("$baseUrl/api/v2/topics/$topicId", bearerToken = token)
        return parseJson {
            val envelope = json.decodeFromString<ApiV2Envelope<ApiV2TopicDto>>(body)
            val dto = requireNotNull(envelope.result) { envelope.message.ifEmpty { "Empty API v2 topic result" } }
            TopicDetail(
                id = dto.id.toString(),
                title = dto.title,
                contentHtml = dto.contentRendered.ifEmpty { dto.content },
                authorName = dto.member?.username.orEmpty(),
                authorAvatar = ParserUtils.normalizeAvatar(dto.member?.avatar),
                nodeName = dto.node?.name.orEmpty(),
                nodeTitle = dto.node?.title.orEmpty(),
                createdTime = dto.created.toString(),
                replyCount = dto.replies,
                topicUrl = dto.url.ifEmpty { "$baseUrl/t/${dto.id}" },
            )
        }
    }

    suspend fun fetchTopicRepliesV2(
        topicId: String,
        page: Int = 1,
        tokenOverride: String? = null,
    ): List<TopicReply> {
        val token = requireBearerToken(tokenOverride)
        val url = "$baseUrl/api/v2/topics/$topicId/replies".toHttpUrl().newBuilder()
            .addQueryParameter("p", page.coerceAtLeast(1).toString())
            .build()
        val (body, _) = getJson(url.toString(), bearerToken = token)
        return parseJson {
            val envelope = json.decodeFromString<ApiV2Envelope<List<ApiV2ReplyDto>>>(body)
            val baseFloor = (page.coerceAtLeast(1) - 1) * 100
            envelope.result.orEmpty().mapIndexed { index, dto ->
                TopicReply(
                    id = dto.id.toString(),
                    floor = baseFloor + index + 1,
                    authorName = dto.member?.username.orEmpty(),
                    authorAvatar = ParserUtils.normalizeAvatar(dto.member?.avatar),
                    contentHtml = dto.contentRendered.ifEmpty { dto.content },
                    time = dto.created.toString(),
                )
            }
        }
    }

    suspend fun fetchNotificationsV2(
        page: Int = 1,
        tokenOverride: String? = null,
    ): NotificationPage {
        val token = requireBearerToken(tokenOverride)
        val url = "$baseUrl/api/v2/notifications".toHttpUrl().newBuilder()
            .addQueryParameter("p", page.coerceAtLeast(1).toString())
            .build()
        val (body, _) = getJson(url.toString(), bearerToken = token)
        return parseJson {
            val envelope = json.decodeFromString<ApiV2Envelope<List<ApiV2NotificationDto>>>(body)
            val items = envelope.result.orEmpty().map { dto ->
                val fragment = Jsoup.parseBodyFragment(dto.text)
                val topicAnchor = fragment.selectFirst("a[href*=/t/]")
                val rawLink = topicAnchor?.attr("href").orEmpty()
                val topicId = ParserUtils.extractTopicId(rawLink)
                val topicLink = if (rawLink.isNotEmpty()) {
                    ParserUtils.normalizeUrl(rawLink)
                } else {
                    ""
                }
                NotificationItem(
                    id = dto.id.toString(),
                    senderName = dto.member?.username.orEmpty(),
                    senderAvatar = ParserUtils.normalizeAvatar(dto.member?.avatar),
                    title = fragment.text().ifEmpty { dto.text },
                    topicLink = topicLink,
                    topicId = topicId,
                    contentHtml = dto.payloadRendered.ifEmpty { dto.payload },
                    time = dto.created.toString(),
                )
            }
            NotificationPage(
                items = items,
                totalCount = items.size,
                page = page,
                hasMore = items.size >= 20,
            )
        }
    }

    private suspend inline fun <T> parseJson(crossinline block: () -> T): T =
        withContext(Dispatchers.Default) { block() }

    private fun requireBearerToken(override: String?): String {
        val token = override?.trim().takeIf { !it.isNullOrEmpty() }
            ?: configProvider.currentConfig().v2exApiV2Token.trim()
        require(token.isNotEmpty()) { "V2EX API v2 Personal Access Token is not configured" }
        return token
    }

    private suspend fun getJson(url: String, bearerToken: String? = null): Pair<String, String> {
        val builder = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json")
        if (!bearerToken.isNullOrBlank()) {
            builder.header("Authorization", "Bearer $bearerToken")
        }
        return client.newCall(builder.build()).awaitBodyString()
    }

    // --- Internal DTOs ---

    @Serializable
    private data class DailyHotDto(
        val id: Long = 0L,
        val title: String = "",
        val url: String = "",
        val content: String = "",
        val replies: Int = 0,
        val created: Long = 0L,
        val member: DailyHotMemberDto? = null,
        val node: DailyHotNodeDto? = null,
    )

    @Serializable
    private data class DailyHotMemberDto(
        val id: Long = 0L,
        val username: String = "",
        @SerialName("avatar_large") val avatarLarge: String = "",
    )

    @Serializable
    private data class DailyHotNodeDto(
        val id: Long = 0L,
        val name: String = "",
        val title: String = "",
        @SerialName("avatar_large") val avatarLarge: String = "",
    )

    @Serializable
    private data class NodeDetailDto(
        val id: Int = 0,
        val name: String = "",
        val url: String = "",
        val title: String = "",
        val topics: Int = 0,
        val stars: Int = 0,
        val header: String? = "",
        val created: Long = 0L,
        @SerialName("avatar_large") val avatarLarge: String? = "",
        val avatar: String? = "",
    ) {
        fun toModel(): NodeDetail = NodeDetail(
            id = id,
            name = name,
            title = title,
            url = url,
            topicsCount = topics,
            starsCount = stars,
            header = header.orEmpty(),
            createdEpochSeconds = created,
            avatar = ParserUtils.normalizeAvatar(avatarLarge?.takeIf { it.isNotEmpty() } ?: avatar),
        )
    }

    @Serializable
    private data class NodeOptionDto(
        val id: String = "",
        val text: String = "",
        val topics: Int = 0,
    )

    @Serializable
    private data class MemberDto(
        val id: Long = 0L,
        val username: String = "",
        val website: String = "",
        val twitter: String = "",
        val github: String = "",
        val location: String = "",
        val tagline: String = "",
        val bio: String = "",
        @SerialName("avatar_large") val avatarLarge: String = "",
        val created: Long = 0L,
    )

    @Serializable
    private data class ApiV2Envelope<T>(
        val success: Boolean = false,
        val message: String = "",
        val result: T? = null,
    )

    @Serializable
    private data class ApiV2MemberDto(
        val id: Long = 0L,
        val username: String = "",
        val avatar: String = "",
    )

    @Serializable
    private data class ApiV2NodeDto(
        val id: Long = 0L,
        val name: String = "",
        val title: String = "",
    )

    @Serializable
    private data class ApiV2TopicDto(
        val id: Long = 0L,
        val title: String = "",
        val content: String = "",
        @SerialName("content_rendered") val contentRendered: String = "",
        val url: String = "",
        val replies: Int = 0,
        val created: Long = 0L,
        @SerialName("last_modified") val lastModified: Long = 0L,
        @SerialName("last_reply_by") val lastReplyBy: String = "",
        val member: ApiV2MemberDto? = null,
        val node: ApiV2NodeDto? = null,
    )

    @Serializable
    private data class ApiV2ReplyDto(
        val id: Long = 0L,
        val content: String = "",
        @SerialName("content_rendered") val contentRendered: String = "",
        val created: Long = 0L,
        val member: ApiV2MemberDto? = null,
    )

    @Serializable
    private data class ApiV2NotificationDto(
        val id: Long = 0L,
        val text: String = "",
        val payload: String = "",
        @SerialName("payload_rendered") val payloadRendered: String = "",
        val created: Long = 0L,
        val member: ApiV2MemberDto? = null,
    )
}
