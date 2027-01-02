package me.ghui.v2er.v3.core.network.v2ex.parser

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import me.ghui.v2er.v3.core.model.ThankResult
import me.ghui.v2er.v3.core.model.TopicActionState
import me.ghui.v2er.v3.core.model.TopicAppendix
import me.ghui.v2er.v3.core.model.TopicDetail
import me.ghui.v2er.v3.core.model.TopicPage
import me.ghui.v2er.v3.core.model.TopicReply
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

/**
 * 单遍 Jsoup 解析结果：保留主帖、附言与各回复的原始 [Element] 引用，
 * 供上层直接调用 `HtmlContentParser.parseElement` 避免 `.html()` 二次序列化与重解析。
 */
data class ParsedTopicDom(
    val page: TopicPage,
    val contentElement: Element?,
    val appendixElements: List<Element?>,
    val replyElements: List<Element?>,
)

object TopicParser {

    fun parseTopicPage(
        html: String,
        fallbackTopicId: String = "",
        requestedPage: Int = 1,
    ): TopicPage = parseTopicDomInternal(
        html = html,
        fallbackTopicId = fallbackTopicId,
        requestedPage = requestedPage,
        includeHtmlStrings = true,
    ).page

    fun parseTopicDom(
        html: String,
        fallbackTopicId: String = "",
        requestedPage: Int = 1,
    ): ParsedTopicDom = parseTopicDomInternal(
        html = html,
        fallbackTopicId = fallbackTopicId,
        requestedPage = requestedPage,
        includeHtmlStrings = false,
    )

    private fun parseTopicDomInternal(
        html: String,
        fallbackTopicId: String,
        requestedPage: Int,
        includeHtmlStrings: Boolean,
    ): ParsedTopicDom {
        val doc = Jsoup.parse(html)
        val wrapper = doc.selectFirst("div#Wrapper") ?: doc.body()
        val mainBox = wrapper.selectFirst("div.box")

        val ogUrl = doc.selectFirst("meta[property=og:url]")?.attr("content").orEmpty()
        val topicId = ParserUtils.extractTopicId(ogUrl).ifEmpty { fallbackTopicId }

        val title = mainBox?.selectFirst("h1")?.text()?.trim().orEmpty()
        val authorName = mainBox?.selectFirst("small.gray a[href^=/member/]")?.text()?.trim()
            ?: mainBox?.selectFirst("small.gray a")?.text()?.trim().orEmpty()
        val authorAvatar = ParserUtils.normalizeAvatar(
            mainBox?.selectFirst("div.header img.avatar")?.attr("src")
                ?: mainBox?.selectFirst("img.avatar")?.attr("src"),
        )

        val nodeEl = mainBox?.selectFirst("div.header a[href^=/go/]")
            ?: mainBox?.selectFirst("a[href^=/go/]")
        val nodeTitle = nodeEl?.text()?.trim().orEmpty()
        val nodeName = ParserUtils.extractNodeName(nodeEl?.attr("href"))

        val headerMetaOwnText = mainBox?.selectFirst("small.gray")?.ownText().orEmpty()
        val createdTime = parseCreatedTime(headerMetaOwnText)
        val viewCount = parseViewCount(headerMetaOwnText)

        val commentText = wrapper.selectFirst("div.cell span.gray:contains(回复)")?.text().orEmpty()
        val replyCount = ParserUtils.parseIntSafe(commentText.substringBefore(' '))

        // Extract body content HTML and appendices
        val contentBox = doc.selectFirst("div.content div.box") ?: mainBox
        val appendices = mutableListOf<TopicAppendix>()
        val appendixElements = mutableListOf<Element?>()
        var contentElement: Element? = null
        val contentHtml = if (contentBox != null) {
            val cloned = contentBox.clone()
            cloned.select("div.header, div.inner, div.topic_buttons").remove()
            cloned.select("div.subtle").forEachIndexed { idx, subtleEl ->
                val meta = subtleEl.selectFirst("span.fade")?.text()?.trim().orEmpty()
                val subtleContent = subtleEl.selectFirst("div.topic_content")
                    ?: subtleEl.clone().apply { select("span.fade").remove() }
                appendixElements.add(subtleContent)
                val body = if (includeHtmlStrings) subtleContent.html().trim() else ""
                appendices += TopicAppendix(index = idx + 1, meta = meta, contentHtml = body)
            }
            cloned.select("div.subtle").remove()
            val topicContentEl = cloned.selectFirst("div.topic_content")
            val isEmptyBody = topicContentEl == null && cloned.text().isBlank() &&
                cloned.selectFirst(".embedded_video_wrapper") == null
            if (isEmptyBody) {
                ""
            } else {
                val targetEl = topicContentEl ?: cloned
                contentElement = targetEl
                // 登录跳转检测需要轻量文本/链接特征，仅在 includeHtmlStrings 或稀疏页时读取 html。
                if (includeHtmlStrings || (authorName.isBlank() && createdTime.isBlank())) {
                    targetEl.html().trim()
                } else {
                    ""
                }
            }
        } else {
            ""
        }

        // Problem box (e.g. validation error on reply submit)
        val problemEl = doc.selectFirst("div.problem")
        val problemTitle = problemEl?.ownText()?.trim().orEmpty()
        val problemTips = problemEl?.select("ul li")?.map { it.text().trim() }?.filter { it.isNotEmpty() }.orEmpty()

        // Pagination
        val lastNormalPage = wrapper.select("div.box a.page_normal").lastOrNull()?.text()
            ?.let { ParserUtils.parseIntSafe(it) } ?: 0
        val currentPageParsed = wrapper.selectFirst("div.box span.page_current")?.text()
            ?.let { ParserUtils.parseIntSafe(it) } ?: 0
        val currentPage = if (currentPageParsed > 0) currentPageParsed else requestedPage
        val totalPages = maxOf(1, lastNormalPage, currentPage)

        // Action state
        // 收藏按钮限定在操作区（div.topic_buttons / div.inner），避免帖子正文中的外部链接伪造收藏状态。
        val favoriteLink = (
            mainBox?.selectFirst("div.topic_buttons a[href*=favorite/]")
                ?: mainBox?.selectFirst("div.inner a[href*=favorite/]")
            )?.attr("href")?.trim().orEmpty()
        val isStarred = favoriteLink.contains("/unfavorite/")
        val tParam = ParserUtils.extractQueryParam(favoriteLink, "t").orEmpty()
        val starUrl = if (!isStarred && favoriteLink.isNotEmpty()) favoriteLink else null
        val unstarUrl = if (isStarred && favoriteLink.isNotEmpty()) favoriteLink else null

        val thankDiv = mainBox?.selectFirst("div#topic_thank")
        val thankedText = thankDiv?.text().orEmpty()
        val isThanked = thankedText.contains("已发送")
        val canSendThanks = mainBox?.selectFirst("div.inner div#topic_thank") != null || thankDiv != null

        val ignoreOnClick = mainBox?.selectFirst("a[onclick*=/ignore/topic/]")?.attr("onclick")
        // 锁帖/归档帖没有回复表单的 input[name=once]，从收藏/感谢/忽略操作链接回退提取 once。
        val once = doc.selectFirst("input[name=once]")?.attr("value")?.trim().orEmpty()
            .ifEmpty { ParserUtils.extractQueryParam(favoriteLink, "once").orEmpty() }
            .ifEmpty { ParserUtils.extractQueryParam(ignoreOnClick, "once").orEmpty() }
            .ifEmpty {
                val thankOnClick = thankDiv?.selectFirst("a[onclick]")?.attr("onclick")
                ParserUtils.extractQueryParam(thankOnClick, "once").orEmpty()
            }
        val thankUrl = if (topicId.isNotEmpty() && once.isNotEmpty()) "/thank/topic/$topicId?once=$once" else null

        val ignoreUrl = ParserUtils.extractQuotedPathFromOnClick(ignoreOnClick, "/ignore/topic/")
            ?: if (topicId.isNotEmpty() && once.isNotEmpty()) "/ignore/topic/$topicId?once=$once" else null

        val appendTxt = mainBox?.selectFirst("div.header a.op")?.text()?.trim().orEmpty()
        val canAppend = appendTxt.equals("APPEND", ignoreCase = true)

        val reportOnClick = doc.selectFirst("a[onclick*=/report/topic/]")?.attr("onclick")
        val hasReportedText = doc.selectFirst("div.content div.box div.inner span.fade")?.text().orEmpty()
        val isReported = hasReportedText.contains("已对本主题进行了报告")
        val reportUrl = if (isReported) {
            null
        } else {
            ParserUtils.extractQuotedPathFromOnClick(reportOnClick, "/report/topic/")
        }
        val canReport = isReported || !reportUrl.isNullOrBlank()

        val fadeOnClick = doc.selectFirst("a[onclick*=/fade/topic/]")?.attr("onclick")
        val fadeUrl = ParserUtils.extractQuotedPathFromOnClick(fadeOnClick, "/fade/topic/")

        val stickyOnClick = doc.selectFirst("a[onclick*=/sticky/topic/]")?.attr("onclick")
        val stickyUrl = ParserUtils.extractQuotedPathFromOnClick(stickyOnClick, "/sticky/topic/")

        // Replies
        val replyElements = mutableListOf<Element?>()
        val replies = doc.select("div[id^=r_]").mapNotNull { replyEl ->
            val rawId = replyEl.attr("id")
            val replyId = rawId.substringAfter('_', "")
            val replyAuthor = replyEl.selectFirst("strong a.dark[href^=/member]")?.text()?.trim().orEmpty()
            if (replyId.isEmpty() && replyAuthor.isEmpty()) return@mapNotNull null

            val replyAvatar = ParserUtils.normalizeAvatar(replyEl.selectFirst("img.avatar")?.attr("src"))
            val replyContentEl = replyEl.selectFirst("div.reply_content")
            replyElements.add(replyContentEl)
            val replyHtml = if (includeHtmlStrings) replyContentEl?.html()?.trim().orEmpty() else ""
            val replyTime = replyEl.selectFirst("span.ago")?.text()?.trim()?.takeIf { it.isNotEmpty() }
                ?: replyEl.selectFirst("span.fade.small:not(:contains(♥)):not(:has(img))")?.text()?.trim().orEmpty()
            val loveText = replyEl.selectFirst("span.small.fade:has(img)")?.text()?.trim()
                ?: replyEl.selectFirst("span.small.fade:contains(♥)")?.text()?.trim().orEmpty()
            val thanksCount = ParserUtils.parseIntSafe(loveText)
            val floor = ParserUtils.parseIntSafe(replyEl.selectFirst("span.no")?.text())
            val alreadyThanked = replyEl.selectFirst("div.thank_area.thanked") != null

            TopicReply(
                id = replyId,
                floor = floor,
                authorName = replyAuthor,
                authorAvatar = replyAvatar,
                contentHtml = replyHtml,
                time = replyTime,
                thanksCount = thanksCount,
                isThanked = alreadyThanked,
                isOp = authorName.isNotEmpty() && authorName == replyAuthor,
            )
        }

        val detail = TopicDetail(
            id = topicId,
            title = title,
            contentHtml = contentHtml,
            appendices = appendices,
            authorName = authorName,
            authorAvatar = authorAvatar,
            nodeName = nodeName,
            nodeTitle = nodeTitle,
            createdTime = createdTime,
            viewCount = viewCount,
            replyCount = if (replyCount > 0) replyCount else replies.size,
            topicUrl = ogUrl.ifEmpty { if (topicId.isNotEmpty()) "${me.ghui.v2er.v3.core.network.client.V2exConstants.BASE_URL}/t/$topicId" else "" },
            problemTitle = problemTitle,
            problemTips = problemTips,
        )

        val actionState = TopicActionState(
            once = once,
            tParam = tParam,
            isStarred = isStarred,
            isThanked = isThanked,
            canSendThanks = canSendThanks,
            isIgnored = false,
            isReported = isReported,
            canReport = canReport,
            canAppend = canAppend,
            stickyUrl = stickyUrl,
            fadeUrl = fadeUrl,
            reportUrl = reportUrl,
            unstarUrl = unstarUrl,
            starUrl = starUrl,
            ignoreUrl = ignoreUrl,
            thankUrl = thankUrl,
        )

        val page = TopicPage(
            detail = detail,
            replies = replies,
            actionState = actionState,
            currentPage = currentPage,
            totalPages = totalPages,
        )
        return ParsedTopicDom(
            page = page,
            contentElement = contentElement,
            appendixElements = appendixElements,
            replyElements = replyElements,
        )
    }

    fun parseThankResponse(body: String, balanceHtml: String = ""): ThankResult {
        val trimmed = body.trim()
        val jsonSuccess = if (trimmed.startsWith("{")) {
            runCatching {
                val root = json.parseToJsonElement(trimmed).jsonObject
                (root["success"] as? JsonPrimitive)?.contentOrNull?.equals("true", ignoreCase = true)
            }.getOrNull()
        } else {
            null
        }
        val success = jsonSuccess ?: trimmed.contains("感谢已发送")
        return ThankResult(
            success = success,
            balanceHtml = balanceHtml,
            message = if (success) "" else trimmed.take(200),
        )
    }

    /**
     * Extracts the refreshed single-use `once` token from a V2EX thank/reply JSON response, if any.
     */
    fun extractOnceFromJson(body: String): String? {
        val trimmed = body.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        val root = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
            ?: return null
        return (root["once"] as? JsonPrimitive)
            ?.contentOrNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    private val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private fun parseCreatedTime(rawMeta: String): String {
        if (rawMeta.isBlank()) return ""
        val firstPart = rawMeta.substringBefore('·').trim()
        val cleaned = firstPart.removePrefix("By").trim()
        val noAt = if (cleaned.startsWith("at ")) cleaned.removePrefix("at ").trim() else cleaned
        val compact = noAt.replace(" ", "")
        return if (compact.contains("-") && compact.contains("+") && compact.length >= 10) {
            compact.substring(0, 10)
        } else {
            noAt
        }
    }

    private fun parseViewCount(rawMeta: String): Int {
        if (!rawMeta.contains('·')) return 0
        val secondPart = rawMeta.substringAfter('·').trim()
        return ParserUtils.parseIntSafe(secondPart.substringBefore(' '))
    }
}
