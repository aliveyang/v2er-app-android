package me.ghui.v2er.v3.core.network.v2ex

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.ghui.v2er.v3.core.model.DailyCheckInInfo
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.NewsPage
import me.ghui.v2er.v3.core.model.NodeNavGroup
import me.ghui.v2er.v3.core.model.NodeTopicPage
import me.ghui.v2er.v3.core.model.NotificationPage
import me.ghui.v2er.v3.core.model.ThankResult
import me.ghui.v2er.v3.core.model.TopicPage
import me.ghui.v2er.v3.core.model.UserProfile
import me.ghui.v2er.v3.core.model.suspendRunCatching
import me.ghui.v2er.v3.core.network.client.HttpBodyResult
import me.ghui.v2er.v3.core.network.client.HttpStatusException
import me.ghui.v2er.v3.core.network.client.V2exConstants
import me.ghui.v2er.v3.core.network.client.awaitBodyResult
import me.ghui.v2er.v3.core.network.client.awaitStatusAndBody
import me.ghui.v2er.v3.core.network.v2ex.parser.FeedParser
import me.ghui.v2er.v3.core.network.v2ex.parser.NodeParser
import me.ghui.v2er.v3.core.network.v2ex.parser.NotificationParser
import me.ghui.v2er.v3.core.network.v2ex.parser.ParsedTopicDom
import me.ghui.v2er.v3.core.network.v2ex.parser.TopicParser
import me.ghui.v2er.v3.core.network.v2ex.parser.UserParser
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale

/**
 * Raised when V2EX follows a redirect (or renders its login form) because the session is missing
 * or expired, so callers can map it to `ForumError.AuthRequired` (or `null` account state).
 */
class V2exAuthRequiredException(
    val finalUrl: String? = null,
) : IOException("V2EX login required: ${finalUrl.orEmpty()}")

data class ThankOutcome(
    val result: ThankResult,
    val nextOnce: String? = null,
)

class V2exHtmlService(
    private val client: OkHttpClient,
    private val baseUrl: String = V2exConstants.BASE_URL,
) {
    // --- Feed & Discovery ---

    suspend fun fetchHomeNews(tab: HomeTab): NewsPage {
        val url = "$baseUrl/".toHttpUrl().newBuilder()
            .addQueryParameter("tab", tab.tabKey)
            .build()
        val (html, _) = getHtml(url.toString())
        return parseHtml { FeedParser.parseNewsPage(html, page = 1) }
    }

    suspend fun fetchRecentNews(page: Int = 1): NewsPage {
        val url = "$baseUrl/recent".toHttpUrl().newBuilder()
            .addQueryParameter("p", page.coerceAtLeast(1).toString())
            .build()
        val (html, _) = getHtml(url.toString())
        return parseHtml { FeedParser.parseNewsPage(html, page = page) }
    }

    suspend fun fetchNodeNav(): List<NodeNavGroup> {
        val (html, _) = getHtml("$baseUrl/planes")
        return parseHtml { FeedParser.parseNodeNav(html) }
    }

    suspend fun fetchStarredTopics(page: Int = 1): NewsPage {
        val url = "$baseUrl/my/topics".toHttpUrl().newBuilder()
            .addQueryParameter("p", page.coerceAtLeast(1).toString())
            .build()
        val (html, _) = getHtml(url.toString())
        return parseHtml { FeedParser.parseStarredTopics(html, page = page) }
    }

    suspend fun fetchFollowingTopics(page: Int = 1): NewsPage {
        val url = "$baseUrl/my/following".toHttpUrl().newBuilder()
            .addQueryParameter("p", page.coerceAtLeast(1).toString())
            .build()
        val (html, _) = getHtml(url.toString())
        return parseHtml { FeedParser.parseFollowingTopics(html, page = page) }
    }

    // --- Topic Reads & Writes ---

    suspend fun fetchTopic(topicId: String, page: Int = 1): TopicPage {
        val safeTopicId = requireValidPathSegment(topicId, "topicId")
        val url = "$baseUrl/t".toHttpUrl().newBuilder()
            .addPathSegment(safeTopicId)
            .addQueryParameter("p", page.coerceAtLeast(1).toString())
            .build()
        val (html, _) = getHtml(url.toString())
        return parseHtml { TopicParser.parseTopicPage(html, fallbackTopicId = safeTopicId, requestedPage = page) }
    }

    suspend fun fetchTopicDom(topicId: String, page: Int = 1): ParsedTopicDom {
        val safeTopicId = requireValidPathSegment(topicId, "topicId")
        val url = "$baseUrl/t".toHttpUrl().newBuilder()
            .addPathSegment(safeTopicId)
            .addQueryParameter("p", page.coerceAtLeast(1).toString())
            .build()
        val (html, _) = getHtml(url.toString())
        return parseHtml { TopicParser.parseTopicDom(html, fallbackTopicId = safeTopicId, requestedPage = page) }
    }

    suspend fun replyTopic(topicId: String, content: String, once: String): TopicPage {
        val safeTopicId = requireValidPathSegment(topicId, "topicId")
        val topicUrl = "$baseUrl/t".toHttpUrl().newBuilder()
            .addPathSegment(safeTopicId)
            .build()
            .toString()
        val form = FormBody.Builder()
            .add("content", content)
            .add("once", once)
            .build()
        val (html, _) = postForm(
            url = topicUrl,
            form = form,
            referer = topicUrl,
            origin = baseUrl,
        )
        return parseHtml { TopicParser.parseTopicPage(html, fallbackTopicId = safeTopicId) }
    }

    suspend fun starTopic(topicId: String, once: String): TopicPage {
        val safeTopicId = requireValidPathSegment(topicId, "topicId")
        val url = "$baseUrl/favorite/topic".toHttpUrl().newBuilder()
            .addPathSegment(safeTopicId)
            .addQueryParameter("once", once)
            .build()
        val referer = "$baseUrl/t".toHttpUrl().newBuilder().addPathSegment(safeTopicId).build().toString()
        val (html, _) = getHtml(url.toString(), referer = referer)
        return parseHtml { TopicParser.parseTopicPage(html, fallbackTopicId = safeTopicId) }
    }

    suspend fun unstarTopic(topicId: String, once: String): TopicPage {
        val safeTopicId = requireValidPathSegment(topicId, "topicId")
        val url = "$baseUrl/unfavorite/topic".toHttpUrl().newBuilder()
            .addPathSegment(safeTopicId)
            .addQueryParameter("once", once)
            .build()
        val referer = "$baseUrl/t".toHttpUrl().newBuilder().addPathSegment(safeTopicId).build().toString()
        val (html, _) = getHtml(url.toString(), referer = referer)
        return parseHtml { TopicParser.parseTopicPage(html, fallbackTopicId = safeTopicId) }
    }

    /**
     * Chained V2EX thank flow: `POST /thank/topic/{id}?once=` followed by `POST /ajax/money`.
     */
    suspend fun thankTopicOutcome(topicId: String, once: String): ThankOutcome {
        val safeTopicId = requireValidPathSegment(topicId, "topicId")
        val thankUrl = "$baseUrl/thank/topic".toHttpUrl().newBuilder()
            .addPathSegment(safeTopicId)
            .addQueryParameter("once", once)
            .build()
        val referer = "$baseUrl/t".toHttpUrl().newBuilder().addPathSegment(safeTopicId).build().toString()
        return thankOutcome(thankUrl = thankUrl, referer = referer)
    }

    /**
     * Chained V2EX thank flow: `POST /thank/reply/{id}?once=` followed by `POST /ajax/money`.
     */
    suspend fun thankReplyOutcome(replyId: String, once: String): ThankOutcome {
        val safeReplyId = requireValidPathSegment(replyId, "replyId")
        val thankUrl = "$baseUrl/thank/reply".toHttpUrl().newBuilder()
            .addPathSegment(safeReplyId)
            .addQueryParameter("once", once)
            .build()
        return thankOutcome(thankUrl = thankUrl, referer = "$baseUrl/t")
    }

    private suspend fun thankOutcome(thankUrl: okhttp3.HttpUrl, referer: String): ThankOutcome {
        val thankReq = Request.Builder()
            .url(thankUrl)
            .post(ByteArray(0).toRequestBody(null))
            .header("Referer", referer)
            .header("Origin", baseUrl)
            .build()
        val response = client.newCall(thankReq).awaitBodyResult()
        validateResponse(response, rejectLoginRedirect = true)
        val moneyBody = fetchAjaxMoney()
        val result = parseHtml {
            TopicParser.parseThankResponse(response.body, balanceHtml = moneyBody)
        }
        return ThankOutcome(
            result = result,
            nextOnce = TopicParser.extractOnceFromJson(response.body),
        )
    }

    private suspend fun fetchAjaxMoney(): String {
        val req = Request.Builder()
            .url("$baseUrl/ajax/money")
            .post(ByteArray(0).toRequestBody(null))
            .header("Referer", V2exConstants.TINY_REFERER)
            .header("Origin", baseUrl)
            .build()
        return suspendRunCatching {
            val (ok, _, body) = client.newCall(req).awaitStatusAndBody()
            if (ok) body else ""
        }.getOrDefault("")
    }

    // --- Node ---

    suspend fun fetchNodeTopics(nodeName: String, page: Int = 1): NodeTopicPage {
        val url = "$baseUrl/go".toHttpUrl().newBuilder()
            .addPathSegment(requireValidPathSegment(nodeName, "nodeName"))
            .addQueryParameter("p", page.coerceAtLeast(1).toString())
            .build()
        val (html, _) = getHtml(url.toString())
        return parseHtml { NodeParser.parseNodeTopicPage(html, nodeName = nodeName, page = page) }
    }

    // --- User & Notifications ---

    suspend fun fetchUserProfile(username: String): UserProfile {
        val url = "$baseUrl/member".toHttpUrl().newBuilder()
            .addPathSegment(requireValidPathSegment(username, "username"))
            .build()
        val (html, _) = getHtml(url.toString())
        return parseHtml { UserParser.parseUserProfile(html, fallbackUsername = username) }
    }

    suspend fun fetchNotifications(page: Int = 1): NotificationPage {
        val url = "$baseUrl/notifications".toHttpUrl().newBuilder()
            .addQueryParameter("p", page.coerceAtLeast(1).toString())
            .build()
        val (html, _) = getHtml(url.toString())
        return parseHtml { NotificationParser.parseNotificationPage(html, page = page) }
    }

    suspend fun fetchDailyCheckInInfo(): DailyCheckInInfo {
        val (html, _) = getHtml("$baseUrl/mission/daily")
        return parseHtml { UserParser.parseDailyCheckIn(html) }
    }

    // --- Helpers ---

    private suspend inline fun <T> parseHtml(crossinline block: () -> T): T =
        withContext(Dispatchers.Default) { block() }

    private suspend fun getHtml(
        url: String,
        desktopUa: Boolean = false,
        referer: String? = null,
        rejectLoginRedirect: Boolean = true,
    ): Pair<String, String> {
        val builder = Request.Builder().url(url).get()
        if (desktopUa) {
            builder.header(V2exConstants.HEADER_USER_AGENT, V2exConstants.WEB_USER_AGENT)
        }
        if (!referer.isNullOrBlank()) {
            builder.header("Referer", referer)
        }
        val response = client.newCall(builder.build()).awaitBodyResult()
        validateResponse(response, rejectLoginRedirect)
        return response.body to response.finalUrl
    }

    private suspend fun postForm(
        url: String,
        form: FormBody,
        referer: String? = null,
        origin: String? = null,
        rejectLoginRedirect: Boolean = true,
    ): Pair<String, String> {
        val builder = Request.Builder().url(url).post(form)
        if (!referer.isNullOrBlank()) {
            builder.header("Referer", referer)
        }
        if (!origin.isNullOrBlank()) {
            builder.header("Origin", origin)
        }
        val response = client.newCall(builder.build()).awaitBodyResult()
        validateResponse(response, rejectLoginRedirect)
        return response.body to response.finalUrl
    }

    private fun validateResponse(
        response: HttpBodyResult,
        rejectLoginRedirect: Boolean,
    ) {
        if (isCfMitigated(response)) {
            throw HttpStatusException(
                code = response.code,
                url = response.finalUrl,
                headers = response.headers,
                body = response.body,
            )
        }
        if (rejectLoginRedirect &&
            (isLoginRedirectPath(response.finalUrl) || looksLikeLoginPage(response))
        ) {
            throw V2exAuthRequiredException(response.finalUrl)
        }
    }

    private fun isCfMitigated(response: HttpBodyResult): Boolean {
        val mitigated = response.headers.entries
            .firstOrNull { (key, _) -> key.equals("cf-mitigated", ignoreCase = true) }
            ?.value
            .orEmpty()
        return mitigated.contains("challenge", ignoreCase = true)
    }

    private fun isLoginRedirectPath(url: String): Boolean {
        val path = url.toHttpUrlOrNull()?.encodedPath?.trimEnd('/').orEmpty()
        return path == "/signin" ||
            path.endsWith("/signin") ||
            path == "/2fa" ||
            path.endsWith("/2fa")
    }

    private fun looksLikeLoginPage(response: HttpBodyResult): Boolean {
        val contentType = response.headers.entries
            .firstOrNull { (key, _) -> key.equals("content-type", ignoreCase = true) }
            ?.value
            .orEmpty()
            .lowercase(Locale.ROOT)
        if (!contentType.contains("text/html")) return false
        val lowerBody = response.body.lowercase(Locale.ROOT)
        // 如果页面已包含正常话题/回复/信息流容器，不应因正文引用了 `action="/signin"` 代码片段而误判为登录页。
        if (NORMAL_CONTENT_MARKERS.any { lowerBody.contains(it) }) return false
        return LOGIN_FORM_MARKERS.any { lowerBody.contains(it) }
    }

    private companion object {
        val NORMAL_CONTENT_MARKERS = listOf(
            "class=\"topic_content\"",
            "class='topic_content'",
            "class=\"reply_content\"",
            "class='reply_content'",
            "class=\"cell item\"",
            "class='cell item'",
        )
        val LOGIN_FORM_MARKERS = listOf(
            "action=\"/signin\"",
            "action='/signin'",
            "action=\"/2fa\"",
            "action='/2fa'",
        )
    }

    private fun requireValidPathSegment(raw: String, label: String): String {
        val trimmed = raw.trim()
        require(
            trimmed.isNotEmpty() &&
                !trimmed.contains('/') &&
                !trimmed.contains('\\') &&
                !trimmed.contains('?') &&
                !trimmed.contains('#') &&
                !trimmed.contains(".."),
        ) { "Invalid V2EX $label" }
        return trimmed
    }
}
