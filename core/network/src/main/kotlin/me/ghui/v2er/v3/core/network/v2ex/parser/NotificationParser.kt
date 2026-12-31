package me.ghui.v2er.v3.core.network.v2ex.parser

import me.ghui.v2er.v3.core.model.NotificationItem
import me.ghui.v2er.v3.core.model.NotificationPage
import org.jsoup.Jsoup

object NotificationParser {

    fun parseNotificationPage(html: String, page: Int = 1): NotificationPage {
        val doc = Jsoup.parse(html)
        val box = doc.selectFirst("div#Main div.box") ?: doc.body()
        val total = ParserUtils.parseIntSafe(box.selectFirst("div.fr.f12 strong")?.text())

        val items = box.select("div.cell[id^=n_]").mapNotNull { cell ->
            val id = cell.attr("id").removePrefix("n_")
            val senderName = cell.selectFirst("a[href^=/member/] strong")?.text()?.trim().orEmpty()
            val senderAvatar = ParserUtils.normalizeAvatar(
                cell.selectFirst("a[href^=/member/] img")?.attr("src"),
            )
            val rawTitle = cell.selectFirst("span.fade")?.text()?.trim().orEmpty()
            val cleanTitle = when {
                rawTitle.isEmpty() -> "有新的提醒"
                senderName.isNotEmpty() -> rawTitle.replace(senderName, "").trim().ifEmpty { "有新的提醒" }
                else -> rawTitle
            }
            val rawLink = cell.selectFirst("a[href^=/t/]")?.attr("href").orEmpty()
            val topicLink = if (rawLink.isNotEmpty()) ParserUtils.normalizeUrl(rawLink) else ""
            val topicId = ParserUtils.extractTopicId(rawLink)
            val contentHtml = cell.selectFirst("div.payload")?.html()?.trim().orEmpty()
            val time = cell.selectFirst("span.snow")?.text()?.trim().orEmpty()

            if (id.isEmpty() && senderName.isEmpty() && rawLink.isEmpty()) return@mapNotNull null

            NotificationItem(
                id = id,
                senderName = senderName,
                senderAvatar = senderAvatar,
                title = cleanTitle,
                topicLink = topicLink,
                topicId = topicId,
                contentHtml = contentHtml,
                time = time,
            )
        }

        val hasMore = if (total > 0) total > page * 20 else items.size >= 20
        return NotificationPage(
            items = items,
            totalCount = total,
            page = page,
            hasMore = hasMore,
        )
    }
}
