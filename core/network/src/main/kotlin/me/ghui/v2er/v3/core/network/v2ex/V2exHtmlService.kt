package me.ghui.v2er.v3.core.network.v2ex

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.ghui.v2er.v3.core.model.AppendTopicPage
import me.ghui.v2er.v3.core.model.AuthResult
import me.ghui.v2er.v3.core.model.CreateTopicPage
import me.ghui.v2er.v3.core.model.DailyCheckInInfo
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.LoginParam
import me.ghui.v2er.v3.core.model.NewsPage
import me.ghui.v2er.v3.core.model.NodeNavGroup
import me.ghui.v2er.v3.core.model.NodeTopicPage
import me.ghui.v2er.v3.core.model.NotificationPage
import me.ghui.v2er.v3.core.model.StarredNodeItem
import me.ghui.v2er.v3.core.model.ThankResult
import me.ghui.v2er.v3.core.model.TopicPage
import me.ghui.v2er.v3.core.model.UserProfile
import me.ghui.v2er.v3.core.model.XnaPage
import me.ghui.v2er.v3.core.model.suspendRunCatching
import me.ghui.v2er.v3.core.network.client.HttpBodyResult
import me.ghui.v2er.v3.core.network.client.HttpStatusException
import me.ghui.v2er.v3.core.network.client.V2exConstants
import me.ghui.v2er.v3.core.network.client.awaitBodyResult
import me.ghui.v2er.v3.core.network.client.awaitIsSuccessful
import me.ghui.v2er.v3.core.network.client.awaitStatusAndBody
import me.ghui.v2er.v3.core.network.v2ex.parser.AuthParser
import me.ghui.v2er.v3.core.network.v2ex.parser.EditorParser
import me.ghui.v2er.v3.core.network.v2ex.parser.FeedParser
import me.ghui.v2er.v3.core.network.v2ex.parser.NodeParser
import me.ghui.v2er.v3.core.network.v2ex.parser.NotificationParser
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
    private val loginBaseUrl: String = V2exConstants.LOGIN_BASE_URL,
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

    suspend fun fetchXna(page: Int = 1): XnaPage {
        val url = "$baseUrl/xna".toHttpUrl().newBuilder()
            .addQueryParameter("p", page.coerceAtLeast(1).toString())
            .build()
        val (html, _) = getHtml(url.toString(), desktopUa = true)
        return parseHtml { FeedParser.parseXnaPage(html, page = page) }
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

    suspend fun fetchStarredNodes(): List<StarredNodeItem> {
        val (html, _) = getHtml("$baseUrl/my/nodes")
        return parseHtml { FeedParser.parseStarredNodes(html) }
    }

    // --- Topic Reads & Writes ---

    suspend fun fetchTopic(topicId: String, page: Int = 1): TopicPage {
        val url = "$baseUrl/t/$topicId".toHttpUrl().newBuilder()
            .addQueryParameter("p", page.coerceAtLeast(1).toString())
            .build()
        val (html, _) = getHtml(url.toString())
        return parseHtml { TopicParser.parseTopicPage(html, fallbackTopicId = topicId, requestedPage = page) }
    }

    suspend fun replyTopic(topicId: String, content: String, once: String): TopicPage {
        val form = FormBody.Builder()
            .add("content", content)
            .add("once", once)
            .build()
        val (html, _) = postForm(
            url = "$baseUrl/t/$topicId",
            form = form,
            referer = "$baseUrl/t/$topicId",
            origin = baseUrl,
        )
        return parseHtml { TopicParser.parseTopicPage(html, fallbackTopicId = topicId) }
    }

    suspend fun starTopic(topicId: String, once: String): TopicPage {
        val url = "$baseUrl/favorite/topic/$topicId".toHttpUrl().newBuilder()
            .addQueryParameter("once", once)
            .build()
        val (html, _) = getHtml(url.toString(), referer = "$baseUrl/t/$topicId")
        return parseHtml { TopicParser.parseTopicPage(html, fallbackTopicId = topicId) }
    }

    suspend fun unstarTopic(topicId: String, once: String): TopicPage {
        val url = "$baseUrl/unfavorite/topic/$topicId".toHttpUrl().newBuilder()
            .addQueryParameter("once", once)
            .build()
        val (html, _) = getHtml(url.toString(), referer = "$baseUrl/t/$topicId")
        return parseHtml { TopicParser.parseTopicPage(html, fallbackTopicId = topicId) }
    }

    suspend fun ignoreTopic(topicId: String, once: String): NewsPage {
        val url = "$baseUrl/ignore/topic/$topicId".toHttpUrl().newBuilder()
            .addQueryParameter("once", once)
            .build()
        val (html, _) = getHtml(url.toString(), referer = "$baseUrl/t/$topicId")
        return parseHtml { FeedParser.parseNewsPage(html) }
    }

    suspend fun ignoreReply(replyId: String, once: String): Boolean {
        val url = "$baseUrl/ignore/reply/$replyId".toHttpUrl().newBuilder()
            .addQueryParameter("once", once)
            .build()
        val request = Request.Builder()
            .url(url)
            .post(ByteArray(0).toRequestBody(null))
            .header("Referer", V2exConstants.TINY_REFERER)
            .build()
        return client.newCall(request).awaitIsSuccessful()
    }

    /**
     * Chained V2EX thank flow: `POST /thank/topic/{id}?once=` followed by `POST /ajax/money`.
     */
    suspend fun thankTopic(topicId: String, once: String): ThankResult =
        thankTopicOutcome(topicId, once).result

    suspend fun thankTopicOutcome(topicId: String, once: String): ThankOutcome {
        val thankUrl = "$baseUrl/thank/topic/$topicId".toHttpUrl().newBuilder()
            .addQueryParameter("once", once)
            .build()
        val thankReq = Request.Builder()
            .url(thankUrl)
            .post(ByteArray(0).toRequestBody(null))
            .header("Referer", "$baseUrl/t/$topicId")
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

    /**
     * Chained V2EX thank flow: `POST /thank/reply/{id}?once=` followed by `POST /ajax/money`.
     */
    suspend fun thankReply(replyId: String, once: String): ThankResult =
        thankReplyOutcome(replyId, once).result

    suspend fun thankReplyOutcome(replyId: String, once: String): ThankOutcome {
        val thankUrl = "$baseUrl/thank/reply/$replyId".toHttpUrl().newBuilder()
            .addQueryParameter("once", once)
            .build()
        val thankReq = Request.Builder()
            .url(thankUrl)
            .post(ByteArray(0).toRequestBody(null))
            .header("Referer", V2exConstants.TINY_REFERER)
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

    suspend fun fadeTopic(fadePathOrUrl: String, topicId: String = ""): TopicPage {
        val (html, _) = getHtml(resolveRelativeUrl(fadePathOrUrl))
        return parseHtml { TopicParser.parseTopicPage(html, fallbackTopicId = topicId) }
    }

    suspend fun stickyTopic(stickyPathOrUrl: String, topicId: String = ""): TopicPage {
        val (html, _) = getHtml(resolveRelativeUrl(stickyPathOrUrl))
        return parseHtml { TopicParser.parseTopicPage(html, fallbackTopicId = topicId) }
    }

    suspend fun reportTopic(reportPathOrUrl: String): Boolean {
        val req = Request.Builder()
            .url(resolveRelativeUrl(reportPathOrUrl))
            .get()
            .header("Referer", V2exConstants.TINY_REFERER)
            .build()
        return client.newCall(req).awaitIsSuccessful()
    }

    suspend fun voteTopic(topicId: String, votePathOrUrl: String): Boolean {
        val req = Request.Builder()
            .url(resolveRelativeUrl(votePathOrUrl))
            .get()
            .header("Referer", "$baseUrl/t/$topicId")
            .build()
        return client.newCall(req).awaitIsSuccessful()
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

    suspend fun starNode(favoritePathOrUrl: String): Boolean {
        val req = Request.Builder()
            .url(resolveRelativeUrl(favoritePathOrUrl))
            .get()
            .header("Referer", V2exConstants.TINY_REFERER)
            .build()
        return client.newCall(req).awaitIsSuccessful()
    }

    suspend fun ignoreNode(nodeId: String, once: String, nodeName: String = ""): NodeTopicPage {
        val url = "$baseUrl/settings/ignore/node/$nodeId".toHttpUrl().newBuilder()
            .addQueryParameter("once", once)
            .build()
        val (html, _) = getHtml(url.toString())
        return parseHtml { NodeParser.parseNodeTopicPage(html, nodeName = nodeName) }
    }

    suspend fun unignoreNode(nodeId: String, once: String, nodeName: String = ""): NodeTopicPage {
        val url = "$baseUrl/settings/unignore/node/$nodeId".toHttpUrl().newBuilder()
            .addQueryParameter("once", once)
            .build()
        val (html, _) = getHtml(url.toString())
        return parseHtml { NodeParser.parseNodeTopicPage(html, nodeName = nodeName) }
    }

    // --- User & Notifications ---

    suspend fun fetchUserProfile(username: String): UserProfile {
        val url = "$baseUrl/member".toHttpUrl().newBuilder()
            .addPathSegment(requireValidPathSegment(username, "username"))
            .build()
        val (html, _) = getHtml(url.toString())
        return parseHtml { UserParser.parseUserProfile(html, fallbackUsername = username) }
    }

    suspend fun followUser(username: String, followPathOrUrl: String): UserProfile {
        val memberUrl = "$baseUrl/member".toHttpUrl().newBuilder()
            .addPathSegment(requireValidPathSegment(username, "username"))
            .build()
        val (html, _) = getHtml(
            url = resolveRelativeUrl(followPathOrUrl),
            referer = memberUrl.toString(),
        )
        return parseHtml { UserParser.parseUserProfile(html, fallbackUsername = username) }
    }

    suspend fun blockUser(blockPathOrUrl: String): Boolean {
        val req = Request.Builder()
            .url(resolveRelativeUrl(blockPathOrUrl))
            .get()
            .header("Referer", V2exConstants.TINY_REFERER)
            .build()
        return client.newCall(req).awaitIsSuccessful()
    }

    suspend fun fetchNotifications(page: Int = 1): NotificationPage {
        val url = "$baseUrl/notifications".toHttpUrl().newBuilder()
            .addQueryParameter("p", page.coerceAtLeast(1).toString())
            .build()
        val (html, _) = getHtml(url.toString(), desktopUa = true)
        return parseHtml { NotificationParser.parseNotificationPage(html, page = page) }
    }

    // --- Auth & Daily Check-In ---

    suspend fun fetchLoginParam(): LoginParam {
        val (html, _) = getHtml(
            "$loginBaseUrl/signin?next=/mission/daily",
            rejectLoginRedirect = false,
        )
        return parseHtml { AuthParser.parseLoginParam(html) }
    }

    fun captchaImageUrl(once: String): String = "$loginBaseUrl/_captcha?once=$once"

    suspend fun signIn(
        loginParam: LoginParam,
        username: String,
        password: String,
        captcha: String = "",
    ): AuthResult {
        val formBuilder = FormBody.Builder()
            .add(loginParam.usernameField, username)
            .add(loginParam.passwordField, password)
            .add("once", loginParam.once)
            .add("next", "/mission/daily")
        if (!loginParam.captchaField.isNullOrBlank()) {
            formBuilder.add(loginParam.captchaField!!, captcha)
        }
        val (html, finalUrl) = postForm(
            url = "$loginBaseUrl/signin",
            form = formBuilder.build(),
            referer = "$loginBaseUrl/signin",
            origin = loginBaseUrl,
            rejectLoginRedirect = false,
        )
        return parseHtml { AuthParser.parseLoginResponse(html, finalUrl = finalUrl) }
    }

    suspend fun submitTwoFactor(code: String, once: String): AuthResult {
        val form = FormBody.Builder()
            .add("code", code)
            .add("once", once)
            .build()
        val (html, _) = postForm(
            url = "$loginBaseUrl/2fa?next=/mission/daily",
            form = form,
            referer = "$loginBaseUrl/signin",
            origin = loginBaseUrl,
            rejectLoginRedirect = false,
        )
        return parseHtml { AuthParser.parseTwoFactorResponse(html) }
    }

    suspend fun fetchDailyCheckInInfo(): DailyCheckInInfo {
        val (html, _) = getHtml("$baseUrl/mission/daily")
        return parseHtml { UserParser.parseDailyCheckIn(html) }
    }

    suspend fun redeemDailyCheckIn(once: String): DailyCheckInInfo {
        val url = "$baseUrl/mission/daily/redeem".toHttpUrl().newBuilder()
            .addQueryParameter("once", once)
            .build()
        val (html, _) = getHtml(url.toString(), referer = "$baseUrl/mission/daily")
        return parseHtml { UserParser.parseDailyCheckIn(html) }
    }

    // --- Editor (Create & Append Topic) ---

    suspend fun fetchCreateTopicPage(): CreateTopicPage {
        val (html, _) = getHtml("$baseUrl/new")
        return parseHtml { EditorParser.parseCreateTopicPage(html) }
    }

    suspend fun createTopic(
        title: String,
        content: String,
        nodeName: String,
        once: String,
    ): TopicPage {
        val form = FormBody.Builder()
            .add("title", title)
            .add("content", content)
            .add("node_name", nodeName)
            .add("once", once)
            .build()
        val (html, _) = postForm(
            url = "$baseUrl/new",
            form = form,
            referer = "$baseUrl/new",
            origin = baseUrl,
        )
        return parseHtml { TopicParser.parseTopicPage(html) }
    }

    suspend fun fetchAppendTopicPage(topicId: String): AppendTopicPage {
        val (html, _) = getHtml(
            url = "$baseUrl/append/topic/$topicId",
            referer = "$baseUrl/t/$topicId",
        )
        return parseHtml { EditorParser.parseAppendTopicPage(html) }
    }

    suspend fun appendTopic(topicId: String, content: String, once: String): TopicPage {
        val form = FormBody.Builder()
            .add("once", once)
            .add("content", content)
            .build()
        val (html, _) = postForm(
            url = "$baseUrl/append/topic/$topicId",
            form = form,
            referer = "$baseUrl/append/topic/$topicId",
            origin = baseUrl,
        )
        return parseHtml { TopicParser.parseTopicPage(html, fallbackTopicId = topicId) }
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
        return LOGIN_FORM_MARKERS.any { lowerBody.contains(it) }
    }

    private companion object {
        val LOGIN_FORM_MARKERS = listOf(
            "action=\"/signin\"",
            "action='/signin'",
            "action=\"/2fa\"",
            "action='/2fa'",
        )
    }

    private fun resolveRelativeUrl(pathOrUrl: String): String {
        val trimmed = pathOrUrl.trim()
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("/") -> "$baseUrl$trimmed"
            else -> "$baseUrl/$trimmed"
        }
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
