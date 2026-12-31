package me.ghui.v2er.v3.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeepLinkParserTest {

    @Test
    fun `parses dailyHot shortcut uri`() {
        val result = DeepLinkParser.parse("v2er://me.ghui.v2er.v3/daily_hot")
        assertEquals(
            ParsedDeepLink(
                route = V2erRoute.DailyHot,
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
                route = V2erRoute.Star(initialTab = 0),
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
                route = V2erRoute.CreateTopic(initialNodeName = null),
                shortcutId = DeepLinkParser.SHORTCUT_ID_NEW_POST,
            ),
            result,
        )
    }

    @Test
    fun `parses shortcuts with v4 application host`() {
        assertEquals(
            ParsedDeepLink(
                route = V2erRoute.DailyHot,
                shortcutId = DeepLinkParser.SHORTCUT_ID_DAILY_HOT,
            ),
            DeepLinkParser.parse("v2er://me.ghui.v2er.v4/daily_hot"),
        )
        assertEquals(
            ParsedDeepLink(
                route = V2erRoute.Star(initialTab = 0),
                shortcutId = DeepLinkParser.SHORTCUT_ID_MY_STAR,
            ),
            DeepLinkParser.parse("v2er://me.ghui.v2er.v4/my_star"),
        )
        assertEquals(
            ParsedDeepLink(
                route = V2erRoute.CreateTopic(initialNodeName = null),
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
            ParsedDeepLink(route = V2erRoute.Topic(topicId = "1054321")),
            DeepLinkParser.parse("https://www.v2ex.com/t/1054321#reply42"),
        )
        assertEquals(
            ParsedDeepLink(route = V2erRoute.Topic(topicId = "987654")),
            DeepLinkParser.parse("http://v2ex.com/t/987654?p=2"),
        )
        assertEquals(
            ParsedDeepLink(route = V2erRoute.Topic(topicId = "12345")),
            DeepLinkParser.parse("/t/12345#reply1"),
        )
    }

    @Test
    fun `parses v2ex node links with and without page query`() {
        assertEquals(
            ParsedDeepLink(route = V2erRoute.Node(nodeName = "android", initialPage = 1)),
            DeepLinkParser.parse("https://v2ex.com/go/android"),
        )
        assertEquals(
            ParsedDeepLink(route = V2erRoute.Node(nodeName = "programmer", initialPage = 3)),
            DeepLinkParser.parse("https://www.v2ex.com/go/programmer?p=3"),
        )
        assertEquals(
            ParsedDeepLink(route = V2erRoute.Node(nodeName = "kotlin", initialPage = 1)),
            DeepLinkParser.parse("https://www.v2ex.com/go/kotlin?p=0"),
        )
    }

    @Test
    fun `parses v2ex member links`() {
        assertEquals(
            ParsedDeepLink(route = V2erRoute.Member(username = "livid")),
            DeepLinkParser.parse("https://www.v2ex.com/member/livid"),
        )
        assertEquals(
            ParsedDeepLink(route = V2erRoute.Member(username = "ghui")),
            DeepLinkParser.parse("http://v2ex.com/member/ghui/topics"),
        )
    }

    @Test
    fun `routes other trusted v2ex https paths to WapBrowser`() {
        val url = "https://www.v2ex.com/mission/daily"
        assertEquals(
            ParsedDeepLink(route = V2erRoute.WapBrowser(url = url)),
            DeepLinkParser.parse(url),
        )
    }

    @Test
    fun `supports configured https mirror origin`() {
        val mirror = "https://v2.mirror.example.com"
        assertEquals(
            ParsedDeepLink(route = V2erRoute.Topic(topicId = "666888")),
            DeepLinkParser.parse("https://v2.mirror.example.com/t/666888", mirrorOrigin = mirror),
        )
        assertEquals(
            ParsedDeepLink(route = V2erRoute.WapBrowser(url = "https://v2.mirror.example.com/about")),
            DeepLinkParser.parse("https://v2.mirror.example.com/about", mirrorOrigin = mirror),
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
