package me.ghui.v2er.v3.core.network.thirdparty

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.ghui.v2er.v3.core.model.SoV2exHit
import me.ghui.v2er.v3.core.model.SoV2exSearchResult
import me.ghui.v2er.v3.core.network.client.awaitBodyString
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

class SoV2exService(
    private val client: OkHttpClient,
    private val json: Json,
    private val endpointUrl: String = DEFAULT_ENDPOINT,
) {
    suspend fun search(
        keyword: String,
        from: Int = 0,
        sort: String = "sumup",
        node: String? = null,
    ): SoV2exSearchResult {
        val urlBuilder = endpointUrl.toHttpUrl().newBuilder()
            .addQueryParameter("q", keyword)
            .addQueryParameter("from", from.coerceAtLeast(0).toString())
            .addQueryParameter("sort", sort)
        node?.trim()?.takeIf { it.isNotEmpty() }?.let { urlBuilder.addQueryParameter("node", it) }
        val url = urlBuilder.build()
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "application/json")
            .build()
        val (body, _) = client.newCall(request).awaitBodyString()
        val dto = json.decodeFromString<SoV2exResponseDto>(body)
        return SoV2exSearchResult(
            total = dto.total,
            hits = dto.hits.mapNotNull { hit ->
                val src = hit.source ?: return@mapNotNull null
                SoV2exHit(
                    id = src.id?.contentOrNull?.trim().orEmpty(),
                    title = src.title,
                    content = src.content,
                    nodeId = src.nodeId?.contentOrNull?.trim().orEmpty(),
                    replies = src.replies,
                    created = src.created,
                    member = src.member,
                )
            },
        )
    }

    @Serializable
    private data class SoV2exResponseDto(
        val total: Int = 0,
        val hits: List<SoV2exHitDto> = emptyList(),
    )

    @Serializable
    private data class SoV2exHitDto(
        @SerialName("_source") val source: SoV2exSourceDto? = null,
    )

    @Serializable
    private data class SoV2exSourceDto(
        val id: JsonPrimitive? = null,
        val title: String = "",
        val content: String = "",
        @SerialName("node") val nodeId: JsonPrimitive? = null,
        val replies: Long = 0L,
        val created: String = "",
        val member: String = "",
    )

    companion object {
        const val DEFAULT_ENDPOINT = "https://www.sov2ex.com/api/search"
    }
}
