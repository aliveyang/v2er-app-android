package me.ghui.v2er.v3.navigation

import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.navigation.V4Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkParserTest {

    @Test
    fun `parses dailyHot shortcut uri`() {
        val result = DeepLinkParser.parse("v2er://me.ghui.v2er.v3/daily_hot")
        assertEquals(
            ParsedDeepLink(
                route = V4Route.Home,
                shortcutId = DeepLinkParser.SHORTCUT_ID_DAILY_HOT,
            ),
            result,
        )
    }

    @Test
    fun `parses myStar shortcut uri`() {
        val result = DeepLinkParser.parse("v2er://me.ghui.v2er.v3/my_star")
        assertEquals(
            ParsedDeepLink(
                route = V4Route.Home,
                shortcutId = DeepLinkParser.SHORTCUT_ID_MY_STAR,
            ),
            result,
        )
    }

    @Test
    fun `parses createTopic shortcut uri`() {
        val result = DeepLinkParser.parse("v2er://me.ghui.v2er.v3/create_topic")
        assertEquals(
            ParsedDeepLink(
                route = V4Route.Home,
                shortcutId = DeepLinkParser.SHORTCUT_ID_NEW_POST,
            ),
            result,
        )
    }

    @Test
    fun `parses shortcuts with v4 application host`() {
        assertEquals(
            ParsedDeepLink(
                route = V4Route.Home,
                shortcutId = DeepLinkParser.SHORTCUT_ID_DAILY_HOT,
            ),
            DeepLinkParser.parse("v2er://me.ghui.v2er.v4/daily_hot"),
        )
        assertEquals(
            ParsedDeepLink(
                route = V4Route.Home,
                shortcutId = DeepLinkParser.SHORTCUT_ID_MY_STAR,
            ),
            DeepLinkParser.parse("v2er://me.ghui.v2er.v4/my_star"),
        )
        assertEquals(
            ParsedDeepLink(
                route = V4Route.Home,
                shortcutId = DeepLinkParser.SHORTCUT_ID_NEW_POST,
            ),
            DeepLinkParser.parse("v2er://me.ghui.v2er.v4/create_topic"),
        )
        assertNull(DeepLinkParser.parse("v2er://me.ghui.v2er.v4/unknown"))
    }

    @Test
    fun `ignores unknown shortcut path`() {
        assertNull(DeepLinkParser.parse("v2er://me.ghui.v2er.v3/unknown"))
        assertNull(DeepLinkParser.parse("v2er://other.host/daily_hot"))
    }

    @Test
    fun `parses v2ex topic links across schemes and fragments`() {
        assertEquals(
            ParsedDeepLink(route = V4Route.Topic(siteId = SiteId.V2EX.value, topicId = "1054321")),
            DeepLinkParser.parse("https://www.v2ex.com/t/1054321#reply42"),
        )
        assertEquals(
            ParsedDeepLink(route = V4Route.Topic(siteId = SiteId.V2EX.value, topicId = "987654")),
            DeepLinkParser.parse("http://v2ex.com/t/987654?p=2"),
        )
        assertEquals(
            ParsedDeepLink(route = V4Route.Topic(siteId = SiteId.V2EX.value, topicId = "12345")),
            DeepLinkParser.parse("/t/12345#reply1"),
        )
    }

    @Test
    fun `parses v2ex node links`() {
        assertEquals(
            ParsedDeepLink(
                route = V4Route.BoardTopics(
                    siteId = SiteId.V2EX.value,
                    boardId = "android",
                    boardName = "android",
                ),
            ),
            DeepLinkParser.parse("https://v2ex.com/go/android"),
        )
        assertEquals(
            ParsedDeepLink(
                route = V4Route.BoardTopics(
                    siteId = SiteId.V2EX.value,
                    boardId = "programmer",
                    boardName = "programmer",
                ),
            ),
            DeepLinkParser.parse("https://www.v2ex.com/go/programmer?p=3"),
        )
        assertEquals(
            ParsedDeepLink(
                route = V4Route.BoardTopics(
                    siteId = SiteId.V2EX.value,
                    boardId = "kotlin",
                    boardName = "kotlin",
                ),
            ),
            DeepLinkParser.parse("https://www.v2ex.com/go/kotlin?p=0"),
        )
    }

    @Test
    fun `parses v2ex member links`() {
        assertEquals(
            ParsedDeepLink(route = V4Route.Member(siteId = SiteId.V2EX.value, username = "livid")),
            DeepLinkParser.parse("https://www.v2ex.com/member/livid"),
        )
        assertEquals(
            ParsedDeepLink(route = V4Route.Member(siteId = SiteId.V2EX.value, username = "ghui")),
            DeepLinkParser.parse("http://v2ex.com/member/ghui/topics"),
        )
    }

    @Test
    fun `routes other trusted v2ex https paths to WapBrowser`() {
        val url = "https://www.v2ex.com/mission/daily"
        assertEquals(
            ParsedDeepLink(route = V4Route.WapBrowser(url = url)),
            DeepLinkParser.parse(url),
        )
    }

    @Test
    fun `supports configured https mirror origin`() {
        val mirror = "https://v2.mirror.example.com"
        assertEquals(
            ParsedDeepLink(route = V4Route.Topic(siteId = SiteId.V2EX.value, topicId = "666888")),
            DeepLinkParser.parse("https://v2.mirror.example.com/t/666888", mirrorOrigin = mirror),
        )
        assertEquals(
            ParsedDeepLink(route = V4Route.WapBrowser(url = "https://v2.mirror.example.com/about")),
            DeepLinkParser.parse("https://v2.mirror.example.com/about", mirrorOrigin = mirror),
        )
    }

    @Test
    fun `preserves literal plus in board path and blocks wap fallback when disabled`() {
        assertEquals(
            ParsedDeepLink(
                route = V4Route.BoardTopics(
                    siteId = SiteId.V2EX.value,
                    boardId = "c++",
                    boardName = "c++",
                ),
            ),
            DeepLinkParser.parse("https://www.v2ex.com/go/c++"),
        )
        assertNull(
            DeepLinkParser.parse(
                rawUrl = "https://www.v2ex.com/signout",
                allowWapFallback = false,
            ),
        )
    }

    @Test
    fun `returns null for external or invalid urls`() {
        assertNull(DeepLinkParser.parse("https://github.com/ghuiii/v2er-app-android"))
        assertNull(DeepLinkParser.parse("mailto:test@example.com"))
        assertNull(DeepLinkParser.parse("   "))
        assertNull(DeepLinkParser.parse(null))
        assertNull(DeepLinkParser.parse("http://www.v2ex.com/about"))
    }
}
