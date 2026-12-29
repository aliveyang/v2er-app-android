package me.ghui.v2er.v3.core.network.v2ex.parser

import me.ghui.v2er.v3.core.model.AppendTopicPage
import me.ghui.v2er.v3.core.model.CreateTopicPage
import org.jsoup.Jsoup

object EditorParser {

    fun parseCreateTopicPage(html: String): CreateTopicPage {
        val doc = Jsoup.parse(html)
        val wrapper = doc.selectFirst("div#Wrapper") ?: doc.body()
        val once = wrapper.selectFirst("input[name=once]")?.attr("value")?.trim().orEmpty()

        val hotNodeIds = wrapper.select("a.node").mapNotNull { el ->
            val href = el.attr("href")
            val firstQuote = href.indexOf('\'')
            val lastQuote = href.lastIndexOf('\'')
            if (firstQuote >= 0 && lastQuote > firstQuote) {
                href.substring(firstQuote + 1, lastQuote).trim().takeIf { it.isNotEmpty() }
            } else {
                null
            }
        }.distinct()

        val problemEl = wrapper.selectFirst("div.problem")
        val problemTitle = problemEl?.ownText()?.trim().orEmpty()
        val problemTips = problemEl?.select("ul li")?.map { it.text().trim() }?.filter { it.isNotEmpty() }.orEmpty()

        val messageText = wrapper.selectFirst("div.message, div.inner")?.text()?.trim().orEmpty()
        val isBanned = once.isEmpty() && (
            messageText.contains("新用户") ||
                messageText.contains("不能创建") ||
                messageText.contains("禁言") ||
                wrapper.text().contains("新注册用户")
            )

        return CreateTopicPage(
            once = once,
            hotNodeIds = hotNodeIds,
            isBanned = isBanned,
            bannedMessage = if (isBanned) messageText else "",
            problemTitle = problemTitle,
            problemTips = problemTips,
        )
    }

    fun parseAppendTopicPage(html: String): AppendTopicPage {
        val doc = Jsoup.parse(html)
        val wrapper = doc.selectFirst("div#Wrapper") ?: doc.body()
        val once = wrapper.selectFirst("input[name=once]")?.attr("value")?.trim().orEmpty()
        val tips = wrapper.select("div.inner ul li").map { it.text().trim() }.filter { it.isNotEmpty() }
        val problemEl = wrapper.selectFirst("div.problem")
        val problemTitle = problemEl?.ownText()?.trim().orEmpty()
        val problemTips = problemEl?.select("ul li")?.map { it.text().trim() }?.filter { it.isNotEmpty() }.orEmpty()

        return AppendTopicPage(
            once = once,
            tips = tips,
            problemTitle = problemTitle,
            problemTips = problemTips,
        )
    }
}
