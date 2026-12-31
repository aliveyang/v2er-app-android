package me.ghui.v2er.v3.core.network.v2ex.parser

import me.ghui.v2er.v3.core.model.NewsPage
import me.ghui.v2er.v3.core.model.NodeNavGroup
import me.ghui.v2er.v3.core.model.NodeNavItem
import me.ghui.v2er.v3.core.model.StarredNodeItem
import me.ghui.v2er.v3.core.model.TopicSummary
import me.ghui.v2er.v3.core.model.XnaItem
import me.ghui.v2er.v3.core.model.XnaPage
import org.jsoup.Jsoup

object FeedParser {

    const val XNA_PAGE_SIZE = 50

    fun parseNewsPage(html: String, page: Int = 1): NewsPage {
        val doc = Jsoup.parse(html)
        val wrapper = doc.selectFirst("div#Wrapper") ?: doc.body()

        val twoStepFormText = wrapper.selectFirst("form[action=/2fa]")?.text().orEmpty()
        val isTwoStepRequired = twoStepFormText.contains("两步验证")

        val unreadAttr = wrapper.selectFirst("input.super.special.button")?.attr("value").orEmpty()
        val unreadCount = ParserUtils.parseIntSafe(unreadAttr.substringBefore(' '))

        val items = wrapper.select("div.cell.item").mapNotNull { cell ->
            val titleEl = cell.selectFirst("span.item_title > a") ?: return@mapNotNull null
            val linkPath = titleEl.attr("href")
            val id = ParserUtils.extractTopicId(linkPath)
            val title = titleEl.text().trim()
            if (id.isEmpty() || title.isEmpty()) return@mapNotNull null

            val avatar = ParserUtils.normalizeAvatar(cell.selectFirst("td > a > img")?.attr("src"))
            val memberLink = cell.selectFirst("td > a[href^=/member/]")?.attr("href")
            val userName = cell.selectFirst("span.small.fade > strong > a")?.text()?.trim()
                ?: cell.selectFirst("span.topic_info > strong > a")?.text()?.trim()
                ?: ParserUtils.extractUsernameFromMemberLink(memberLink)

            val nodeEl = cell.selectFirst("a.node")
                ?: cell.selectFirst("span.small.fade > a[href^=/go/]")
            val nodeTitle = nodeEl?.text()?.trim().orEmpty()
            val nodeLink = nodeEl?.attr("href").orEmpty()
            val nodeName = ParserUtils.extractNodeName(nodeLink)

            val rawTime = cell.selectFirst("span.small.fade:last-child")?.ownText()
                ?: cell.selectFirst("span.topic_info span")?.ownText()
                ?: ""
            val time = rawTime.substringBefore('•').trim()

            val lastReplyAuthor = cell.select("span.small.fade strong a[href^=/member/]")
                .lastOrNull()
                ?.text()
                ?.trim()
                ?.takeIf { it != userName }
                .orEmpty()

            val replies = ParserUtils.parseIntSafe(cell.selectFirst("a[class^=count_]")?.text())

            TopicSummary(
                id = id,
                title = title,
                authorName = userName,
                authorAvatar = avatar,
                nodeName = nodeName,
                nodeTitle = nodeTitle,
                replyCount = replies,
                lastReplyTime = time,
                lastReplyAuthor = lastReplyAuthor,
                topicUrl = ParserUtils.normalizeUrl(linkPath),
            )
        }

        val hasNextLink = wrapper.selectFirst("a.page_normal, td[align=right] input[onclick*=?p=]") != null
        return NewsPage(
            items = items,
            unreadCount = unreadCount,
            page = page,
            hasMore = hasNextLink || items.size >= 20,
            isTwoStepRequired = isTwoStepRequired,
        )
    }

    fun parseStarredTopics(html: String, page: Int = 1): NewsPage {
        val doc = Jsoup.parse(html)
        val wrapper = doc.selectFirst("div#Wrapper") ?: doc.body()
        val total = ParserUtils.parseIntSafe(wrapper.selectFirst("div.fr.f12 strong.gray")?.text())

        val items = wrapper.select("div.cell.item").mapNotNull { cell ->
            val titleEl = cell.selectFirst("span.item_title a") ?: return@mapNotNull null
            val link = titleEl.attr("href")
            val id = ParserUtils.extractTopicId(link)
            val title = titleEl.text().trim()
            if (id.isEmpty() || title.isEmpty()) return@mapNotNull null

            val userLink = cell.selectFirst("td > a[href^=/member]")?.attr("href")
            val userName = ParserUtils.extractUsernameFromMemberLink(userLink)
                .ifEmpty { cell.selectFirst("strong a[href^=/member/]")?.text()?.trim().orEmpty() }
            val avatar = ParserUtils.normalizeAvatar(cell.selectFirst("img.avatar")?.attr("src"))
            val nodeEl = cell.selectFirst("a.node")
            val nodeTitle = nodeEl?.text()?.trim().orEmpty()
            val nodeName = ParserUtils.extractNodeName(nodeEl?.attr("href"))
            val replies = ParserUtils.parseIntSafe(cell.selectFirst("a[class^=count_]")?.text())
            val rawTime = cell.selectFirst("span.small.fade")?.ownText().orEmpty()
            val time = extractRelativeTime(rawTime)

            TopicSummary(
                id = id,
                title = title,
                authorName = userName,
                authorAvatar = avatar,
                nodeName = nodeName,
                nodeTitle = nodeTitle,
                replyCount = replies,
                lastReplyTime = time,
                topicUrl = ParserUtils.normalizeUrl(link),
            )
        }

        val hasMore = if (total > 0) total > page * 20 else items.size >= 20
        return NewsPage(
            items = items,
            page = page,
            totalCount = total,
            hasMore = hasMore,
        )
    }

    fun parseFollowingTopics(html: String, page: Int = 1): NewsPage {
        val doc = Jsoup.parse(html)
        val wrapper = doc.selectFirst("div#Wrapper") ?: doc.body()
        val total = ParserUtils.parseIntSafe(wrapper.selectFirst("div.fr.f12 strong.gray")?.text())

        val items = wrapper.select("div.cell.item").mapNotNull { cell ->
            val titleEl = cell.selectFirst("span.item_title a[href^=/t/]") ?: return@mapNotNull null
            val link = titleEl.attr("href")
            val id = ParserUtils.extractTopicId(link)
            val title = titleEl.text().trim()
            if (id.isEmpty() || title.isEmpty()) return@mapNotNull null

            val avatar = ParserUtils.normalizeAvatar(cell.selectFirst("img.avatar")?.attr("src"))
            val userName = cell.selectFirst("strong a[href^=/member/]")?.text()?.trim().orEmpty()
            val nodeEl = cell.selectFirst("a.node")
            val nodeTitle = nodeEl?.text()?.trim().orEmpty()
            val nodeName = ParserUtils.extractNodeName(nodeEl?.attr("href"))
            val replies = ParserUtils.parseIntSafe(cell.selectFirst("a[class^=count_]")?.text())
            val rawTime = cell.selectFirst("span.small.fade")?.ownText().orEmpty()
            val time = rawTime.split('•').getOrNull(2)?.replace(" ", "")?.trim()
                ?: extractRelativeTime(rawTime)

            TopicSummary(
                id = id,
                title = title,
                authorName = userName,
                authorAvatar = avatar,
                nodeName = nodeName,
                nodeTitle = nodeTitle,
                replyCount = replies,
                lastReplyTime = time,
                topicUrl = ParserUtils.normalizeUrl(link),
            )
        }

        val hasMore = if (total > 0) total > page * 20 else items.size >= 20
        return NewsPage(
            items = items,
            page = page,
            totalCount = total,
            hasMore = hasMore,
        )
    }

    fun parseXnaPage(html: String, page: Int = 1): XnaPage {
        val doc = Jsoup.parse(html)
        val wrapper = doc.selectFirst("div#Wrapper") ?: doc.body()
        val items = wrapper.select("div.xna-entry").mapNotNull { entry ->
            val linkEl = entry.selectFirst("div.xna-entry-title a.topic-link") ?: return@mapNotNull null
            val title = linkEl.text().trim()
            val link = linkEl.attr("href").trim()
            if (title.isEmpty() || link.isEmpty()) return@mapNotNull null

            XnaItem(
                title = title,
                link = link,
                avatar = ParserUtils.normalizeAvatar(
                    entry.selectFirst("div.xna-entry-avatar-container img.avatar")?.attr("src"),
                ),
                source = entry.selectFirst("span.xna-entry-source a")?.text()?.trim().orEmpty(),
                author = entry.selectFirst("span.xna-source-author a")?.text()?.trim().orEmpty(),
                time = entry.selectFirst("span.xna-entry-date")?.text()?.trim().orEmpty(),
            )
        }
        return XnaPage(
            items = items,
            page = page,
            hasMore = items.size >= XNA_PAGE_SIZE,
        )
    }

    fun parseNodeNav(html: String): List<NodeNavGroup> {
        val doc = Jsoup.parse(html)
        return doc.select("div.box").mapNotNull { box ->
            val category = box.selectFirst("div.header")?.ownText()?.trim().orEmpty()
            if (category.isEmpty()) return@mapNotNull null
            val nodes = box.select("a.item_node").mapNotNull { a ->
                val title = a.text().trim()
                val link = a.attr("href").trim()
                val name = ParserUtils.extractNodeName(link)
                if (title.isEmpty() || name.isEmpty()) return@mapNotNull null
                NodeNavItem(name = name, title = title, link = link)
            }
            if (nodes.isEmpty()) return@mapNotNull null
            NodeNavGroup(category = category, nodes = nodes)
        }
    }

    fun parseStarredNodes(html: String): List<StarredNodeItem> {
        val doc = Jsoup.parse(html)
        val container = doc.selectFirst("div#my-nodes") ?: doc.body()
        return container.select("a.fav-node").mapNotNull { a ->
            val link = a.attr("href").trim()
            val name = ParserUtils.extractNodeName(link)
            val title = a.selectFirst("span.fav-node-name")?.ownText()?.trim().orEmpty()
            if (name.isEmpty() && title.isEmpty()) return@mapNotNull null
            StarredNodeItem(
                name = name.ifEmpty { title },
                title = title.ifEmpty { name },
                avatar = ParserUtils.normalizeAvatar(a.selectFirst("img")?.attr("src")),
                topicCount = ParserUtils.parseIntSafe(a.selectFirst("span.fade.f12")?.text()),
                link = link,
            )
        }
    }

    private fun extractRelativeTime(raw: String): String {
        if (raw.isBlank()) return ""
        val compact = raw.replace(" ", "")
        val endIdx = compact.indexOf('前')
        if (endIdx < 0) return raw.substringBefore('•').trim()
        val startIdx = compact.lastIndexOf('•', startIndex = endIdx)
        return compact.substring(startIdx + 1, endIdx + 1).trim()
    }
}
