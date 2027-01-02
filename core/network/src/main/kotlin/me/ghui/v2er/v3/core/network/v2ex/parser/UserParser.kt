package me.ghui.v2er.v3.core.network.v2ex.parser

import me.ghui.v2er.v3.core.model.DailyCheckInInfo
import me.ghui.v2er.v3.core.model.UserProfile
import me.ghui.v2er.v3.core.model.UserReplyItem
import me.ghui.v2er.v3.core.model.UserTopicItem
import org.jsoup.Jsoup

object UserParser {

    private val consecutiveDaysRegex = Regex("(\\d+)\\s*天")
    private val memberNoRegex = Regex("第\\s*(\\d+)\\s*号会员")
    private val joinedAtRegex = Regex("加入于\\s*(\\d{4}-\\d{2}-\\d{2}(?:\\s+\\d{2}:\\d{2}:\\d{2})?)")
    private val joinedDateTimeFormatter = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val joinedDateFormatter = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd")

    fun parseUserProfile(html: String, fallbackUsername: String = ""): UserProfile {
        val doc = Jsoup.parse(html)
        val wrapper = doc.selectFirst("div#Wrapper") ?: doc.body()

        val username = wrapper.selectFirst("h1")?.text()?.trim().orEmpty().ifEmpty { fallbackUsername }
        val avatar = ParserUtils.normalizeAvatar(wrapper.selectFirst("img.avatar")?.attr("src"))
        val tagline = wrapper.selectFirst("td[valign=top] > span.bigger")?.text()?.trim().orEmpty()
        val description = wrapper.selectFirst("td[valign=top] > span.gray")?.text()?.trim().orEmpty()
        val userId = memberNoRegex.find(description)?.groupValues?.getOrNull(1).orEmpty()
        val createdEpochSeconds = joinedAtRegex.find(description)?.groupValues?.getOrNull(1)?.let { raw ->
            runCatching {
                if (raw.contains(':')) {
                    java.time.LocalDateTime.parse(raw, joinedDateTimeFormatter)
                        .atZone(java.time.ZoneOffset.ofHours(8))
                        .toEpochSecond()
                } else {
                    java.time.LocalDate.parse(raw, joinedDateFormatter)
                        .atStartOfDay(java.time.ZoneOffset.ofHours(8))
                        .toEpochSecond()
                }
            }.getOrDefault(0L)
        } ?: 0L
        val socialWidgets = wrapper.select("div.widgets a.social_label")
        val website = socialWidgets.firstOrNull { a ->
            val href = a.attr("href")
            href.startsWith("http://") || href.startsWith("https://")
        }?.attr("href")?.trim().orEmpty()
        val location = socialWidgets.firstOrNull { a ->
            a.attr("href").contains("google.com/maps") || a.selectFirst("img[src*=location]") != null
        }?.text()?.trim().orEmpty()
        val online = wrapper.selectFirst("strong.online")?.text()?.trim().equals("ONLINE", ignoreCase = true)

        val followOnClick = wrapper.selectFirst("div.fr input")?.attr("onclick")
        val blockOnClick = wrapper.selectFirst("div.fr input[value*=lock], div.fr input[onclick*=block]")
            ?.attr("onclick")

        val isFollowed = !followOnClick.isNullOrBlank() &&
            (followOnClick.contains("取消") || followOnClick.contains("/unfollow/"))
        val isBlocked = !blockOnClick.isNullOrBlank() && blockOnClick.contains("/unblock/")

        val followUrl = ParserUtils.extractLocationHref(followOnClick)
        val blockUrl = ParserUtils.extractLocationHref(blockOnClick)

        val topics = wrapper.select("div.box:has(div.cell_tabs) > div.cell.item").mapNotNull { cell ->
            val titleEl = cell.selectFirst("span.item_title a") ?: return@mapNotNull null
            val link = titleEl.attr("href")
            val id = ParserUtils.extractTopicId(link)
            val title = titleEl.text().trim()
            if (id.isEmpty() || title.isEmpty()) return@mapNotNull null

            val author = cell.selectFirst("strong > a[href^=/member/]")?.text()?.trim().orEmpty().ifEmpty { username }
            val nodeEl = cell.selectFirst("a.node")
            val nodeTitle = nodeEl?.text()?.trim().orEmpty()
            val nodeName = ParserUtils.extractNodeName(nodeEl?.attr("href"))
            val time = cell.selectFirst("span.small.fade:last-child")?.text()?.trim().orEmpty()
            val replies = ParserUtils.parseIntSafe(cell.selectFirst("a[class^=count_]")?.text())

            UserTopicItem(
                id = id,
                title = title,
                authorName = author,
                nodeName = nodeName,
                nodeTitle = nodeTitle,
                time = time,
                replyCount = replies,
                link = link,
            )
        }

        val replyBox = wrapper.select("div.box").lastOrNull { it.selectFirst("div.dock_area") != null }
        val dockEls = replyBox?.select("div.dock_area").orEmpty()
        val contentEls = replyBox?.select("div.reply_content").orEmpty()
        val replyCount = minOf(dockEls.size, contentEls.size)
        val replies = (0 until replyCount).map { idx ->
            val dock = dockEls[idx]
            val content = contentEls[idx]
            val topicLink = dock.selectFirst("span.gray > a")?.attr("href").orEmpty()
            val topicTitle = dock.selectFirst("span.gray")?.text()?.trim().orEmpty()
            val time = dock.selectFirst("span.fade")?.text()?.trim().orEmpty()
            UserReplyItem(
                topicId = ParserUtils.extractTopicId(topicLink),
                topicTitle = topicTitle,
                topicLink = topicLink,
                time = time,
                contentHtml = content.html().trim(),
            )
        }

        return UserProfile(
            userId = userId,
            username = username,
            avatar = avatar,
            tagline = tagline,
            location = location,
            website = website,
            createdEpochSeconds = createdEpochSeconds,
            description = description,
            isOnline = online,
            isFollowed = isFollowed,
            isBlocked = isBlocked,
            followUrl = followUrl,
            blockUrl = blockUrl,
            topics = topics,
            replies = replies,
        )
    }

    fun parseDailyCheckIn(html: String): DailyCheckInInfo {
        val doc = Jsoup.parse(html)
        val userLink = doc.selectFirst("header#site-header a[href^=/member/]")?.attr("href")
            ?: doc.selectFirst("header#site-header a[href*=/member/]")?.attr("href")
            ?: doc.selectFirst("div#menu-body a[href^=/member/]")?.attr("href")
            ?: doc.selectFirst("div#menu-body a[href*=/member/]")?.attr("href")
            ?: doc.selectFirst("div#Top a[href^=/member/]")?.attr("href")
            ?: doc.selectFirst("div#Top a[href*=/member/]")?.attr("href")
            ?: doc.selectFirst("div.header a[href^=/member/]")?.attr("href")
            ?: doc.selectFirst("div.user_card a[href^=/member/]")?.attr("href")
        val username = ParserUtils.extractUsernameFromMemberLink(userLink)
        val avatarSrc = listOf(
            "header#site-header img.avatar",
            "header#site-header img[src*=avatar/]",
            "header#site-header img[src*=gravatar/]",
            "img[src*=avatar/]",
            "img[src*=gravatar/]",
        ).firstNotNullOfOrNull { selector ->
            doc.selectFirst(selector)?.attr("src")?.takeIf { it.isNotBlank() }
        }
        val avatar = ParserUtils.normalizeAvatar(avatarSrc)
        val title = doc.selectFirst("h1")?.text()?.trim().orEmpty()
        val daysText = doc.selectFirst("div.cell:contains(已连续)")?.text().orEmpty()
        val days = consecutiveDaysRegex.find(daysText)?.groupValues?.get(1)?.toIntOrNull()
            ?: ParserUtils.parseIntSafe(daysText)

        val buttonOnClick = doc.selectFirst("div.cell input[type=button]")?.attr("onclick").orEmpty()
        val hasCheckedIn = buttonOnClick.contains("'/balance'") || buttonOnClick.contains("\"/balance\"")
        val redeemUrl = ParserUtils.extractLocationHref(buttonOnClick).orEmpty()
        val once = ParserUtils.extractQueryParam(redeemUrl.ifEmpty { buttonOnClick }, "once").orEmpty()

        return DailyCheckInInfo(
            username = username,
            avatar = avatar,
            title = title,
            consecutiveDays = days,
            hasCheckedIn = hasCheckedIn,
            once = once,
            redeemUrl = redeemUrl,
        )
    }
}
