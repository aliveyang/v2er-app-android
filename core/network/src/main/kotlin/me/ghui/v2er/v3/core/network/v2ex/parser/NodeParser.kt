package me.ghui.v2er.v3.core.network.v2ex.parser

import me.ghui.v2er.v3.core.model.NodeTopicPage
import me.ghui.v2er.v3.core.model.TopicSummary
import org.jsoup.Jsoup

object NodeParser {

    fun parseNodeTopicPage(
        html: String,
        nodeName: String,
        page: Int = 1,
    ): NodeTopicPage {
        val doc = Jsoup.parse(html)
        val wrapper = doc.selectFirst("div#Wrapper") ?: doc.body()

        val totalRaw = wrapper.selectFirst("span.topic-count strong")?.text().orEmpty()
        val totalTopics = ParserUtils.parseIntSafe(totalRaw)

        val favoriteLink = wrapper.selectFirst("a[href*=favorite/]")?.attr("href")?.trim()
        val isStarred = !favoriteLink.isNullOrBlank() && favoriteLink.contains("/unfavorite/node/")
        val once = ParserUtils.extractQueryParam(favoriteLink, "once")

        val items = wrapper.select("div.box div.cell:has(table)").mapNotNull { cell ->
            val titleEl = cell.selectFirst("span.item_title a") ?: return@mapNotNull null
            val topicLink = titleEl.attr("href")
            val id = ParserUtils.extractTopicId(topicLink)
            val title = titleEl.text().trim()
            if (id.isEmpty() || title.isEmpty()) return@mapNotNull null

            val avatar = ParserUtils.normalizeAvatar(cell.selectFirst("img.avatar")?.attr("src"))
            val userName = cell.selectFirst("span.small.fade strong, span.topic_info strong")
                ?.text()?.trim().orEmpty()
            val rawTime = cell.selectFirst("span.small.fade, span.topic_info span")?.ownText().orEmpty()
            val divider = rawTime.lastIndexOf('•')
            val time = if (divider >= 0) rawTime.substring(divider + 1).trim() else rawTime.trim()
            val replies = ParserUtils.parseIntSafe(cell.selectFirst("a[class^=count_]")?.text())

            TopicSummary(
                id = id,
                title = title,
                authorName = userName,
                authorAvatar = avatar,
                nodeName = nodeName,
                nodeTitle = nodeName,
                replyCount = replies,
                lastReplyTime = time,
                topicUrl = ParserUtils.normalizeUrl(topicLink),
            )
        }

        val hasMore = if (totalTopics > 0) totalTopics > page * 20 else items.size >= 20
        return NodeTopicPage(
            nodeName = nodeName,
            totalTopics = totalTopics,
            isStarred = isStarred,
            favoriteUrl = favoriteLink,
            once = once,
            items = items,
            page = page,
            hasMore = hasMore,
        )
    }
}
