package me.ghui.v2er.v4

import me.ghui.v2er.v4.core.forum.InMemorySiteRegistry
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.ChallengeDetector
import me.ghui.v2er.v4.core.network.InMemorySiteCookiePersistence
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteUserAgentProvider
import me.ghui.v2er.v4.navigation.GallerySessionStore
import me.ghui.v2er.v4.navigation.DiscourseUserApiKeyAuthBridge
import me.ghui.v2er.v4.navigation.V4Route
import me.ghui.v2er.v4.navigation.resolveV4IntentRoute
import me.ghui.v2er.v4.navigation.resolveV4Route
import me.ghui.v2er.v4.site.linuxdo.LinuxDoSiteModule
import me.ghui.v2er.v4.site.v2ex.V2exSiteModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class V4LinkRoutingTest {

    private lateinit var registry: InMemorySiteRegistry

    @Before
    fun setUp() {
        val cookieStore = SiteCookieStore(InMemorySiteCookiePersistence())
        val userAgentProvider = SiteUserAgentProvider()
        val clientFactory = SiteHttpClientFactory(cookieStore, userAgentProvider)
        val v2ex = V2exSiteModule.provideV2exSite(
            httpClientFactory = clientFactory,
            cookieStore = cookieStore,
        )
        val linuxDo = LinuxDoSiteModule.provideLinuxDoSite(
            httpClientFactory = clientFactory,
            challengeDetector = ChallengeDetector(),
            cookieStore = cookieStore,
        )
        registry = InMemorySiteRegistry(listOf(v2ex, linuxDo))
    }

    @Test
    fun `resolves v2ex topic node and member links`() {
        assertEquals(
            V4Route.Topic(siteId = SiteId.V2EX.value, topicId = "12345", initialFloor = null),
            resolveV4Route(registry, "https://www.v2ex.com/t/12345"),
        )
        assertEquals(
            V4Route.Topic(siteId = SiteId.V2EX.value, topicId = "12345", initialFloor = 7),
            resolveV4Route(registry, "https://www.v2ex.com/t/12345#reply7"),
        )
        assertEquals(
            V4Route.BoardTopics(siteId = SiteId.V2EX.value, boardId = "python", boardName = "python"),
            resolveV4Route(registry, "https://www.v2ex.com/go/python"),
        )
        assertEquals(
            V4Route.Member(siteId = SiteId.V2EX.value, username = "alice"),
            resolveV4Route(registry, "https://v2ex.com/member/alice"),
        )
    }

    @Test
    fun `resolves linuxdo topic floor category and member links`() {
        assertEquals(
            V4Route.Topic(siteId = SiteId.LINUX_DO.value, topicId = "67890", initialFloor = null),
            resolveV4Route(registry, "https://linux.do/t/topic/67890"),
        )
        assertEquals(
            V4Route.Topic(siteId = SiteId.LINUX_DO.value, topicId = "67890", initialFloor = 12),
            resolveV4Route(registry, "https://linux.do/t/topic/67890/12"),
        )
        assertEquals(
            V4Route.Topic(siteId = SiteId.LINUX_DO.value, topicId = "67890", initialFloor = 5),
            resolveV4Route(registry, "https://linux.do/t/general-discussion/67890/5"),
        )
        assertEquals(
            V4Route.BoardTopics(siteId = SiteId.LINUX_DO.value, boardId = "7", boardName = "7"),
            resolveV4Route(registry, "https://linux.do/c/dev/7"),
        )
        assertEquals(
            V4Route.Member(siteId = SiteId.LINUX_DO.value, username = "bob"),
            resolveV4Route(registry, "https://linux.do/u/bob"),
        )
    }

    @Test
    fun `returns null for unrecognized hosts and resolves relative intent urls`() {
        assertNull(resolveV4Route(registry, "https://example.com/t/12345"))
        assertNull(resolveV4Route(registry, ""))

        assertEquals(
            V4Route.Topic(siteId = SiteId.V2EX.value, topicId = "12345", initialFloor = null),
            resolveV4IntentRoute(registry, "/t/12345"),
        )
        assertEquals(
            V4Route.Topic(siteId = SiteId.LINUX_DO.value, topicId = "67890", initialFloor = 3),
            resolveV4IntentRoute(registry, "https://linux.do/t/topic/67890/3"),
        )
        assertNull(resolveV4IntentRoute(registry, null))

        assertEquals(
            V4Route.Home,
            resolveV4IntentRoute(registry, "v2er://me.ghui.v2er.v3/create_topic"),
        )
        assertEquals(
            V4Route.Home,
            resolveV4IntentRoute(registry, "v2er://me.ghui.v2er.v3/daily_hot"),
        )
        assertNull(resolveV4IntentRoute(registry, "https://example.com/article"))
    }

    @Test
    fun `rejects unknown external urls and path traversal segments`() {
        assertNull(resolveV4IntentRoute(registry, "https://example.com/article"))
        assertNull(resolveV4IntentRoute(registry, "javascript:alert(1)"))
        assertNull(resolveV4IntentRoute(registry, "intent://example.com/#Intent;end"))
        assertNull(resolveV4IntentRoute(registry, "file:///etc/passwd"))
        assertNull(resolveV4Route(registry, "https://www.v2ex.com/go/%2E%2E"))
        assertNull(resolveV4Route(registry, "https://www.v2ex.com/member/a%5Cb"))
        assertNull(resolveV4Route(registry, "https://www.v2ex.com/member/a%2Fb"))
        val parsed = me.ghui.v2er.v3.navigation.DeepLinkParser.parse(
            "https://www.v2ex.com/member/..%2Fsecret",
        )
        assertFalse(parsed?.route is me.ghui.v2er.v3.navigation.V2erRoute.Member)
    }

    @Test
    fun `resolves v4 shortcut host and www linuxdo links`() {
        assertEquals(
            V4Route.Home,
            resolveV4IntentRoute(registry, "v2er://me.ghui.v2er.v4/create_topic"),
        )
        assertEquals(
            V4Route.Home,
            resolveV4IntentRoute(registry, "v2er://me.ghui.v2er.v4/daily_hot"),
        )
        assertEquals(
            V4Route.Home,
            resolveV4IntentRoute(registry, "v2er://me.ghui.v2er.v4/my_star"),
        )
        assertNull(resolveV4IntentRoute(registry, "v2er://me.ghui.v2er.v4/unknown"))
        assertEquals(
            V4Route.Topic(siteId = SiteId.LINUX_DO.value, topicId = "67890", initialFloor = null),
            resolveV4Route(registry, "https://www.linux.do/t/topic/67890"),
        )
    }

    @Test
    fun `discourse auth callback is not misrouted as topic link`() {
        val callback = "v2er://me.ghui.v2er.v4/auth/discourse" +
            "?siteId=${SiteId.LINUX_DO.value}&payload=abc&oneTimePassword=def"
        assertNull(resolveV4Route(registry, callback))
        assertNull(resolveV4IntentRoute(registry, callback))
        assertNull(
            resolveV4IntentRoute(
                registry,
                "v2er://me.ghui.v2er.v3/auth/discourse?siteId=${SiteId.LINUX_DO.value}",
            ),
        )
        assertNull(resolveV4IntentRoute(registry, "v2er://me.ghui.v2er.v4/auth/discourse"))
    }

    @Test
    fun `reflection bridge builds authorize url for discourse site only`() {
        val linuxDo = registry.find(SiteId.LINUX_DO)
        val v2ex = registry.find(SiteId.V2EX)
        assertNotNull(linuxDo)
        assertTrue(DiscourseUserApiKeyAuthBridge.supports(linuxDo))
        assertFalse(DiscourseUserApiKeyAuthBridge.supports(v2ex))

        val authUrl = DiscourseUserApiKeyAuthBridge.buildAuthorizeUrl(
            site = linuxDo!!,
            siteId = SiteId.LINUX_DO,
            applicationName = "V2er",
            authRedirect = "v2er://me.ghui.v2er.v4/auth/discourse?siteId=${SiteId.LINUX_DO.value}",
            sessionGen = 0L,
        )
        assertNotNull(authUrl)
        assertTrue(authUrl!!.startsWith("https://linux.do/user-api-key/new?"))
        assertTrue(authUrl.contains("scopes=one_time_password"))
    }

    @Test
    fun `gallery session store returns urls and evicts oldest entries`() {
        val urls = listOf("https://example.com/a.jpg", "https://example.com/b.jpg")
        val galleryId = GallerySessionStore.put(urls)
        assertEquals(urls, GallerySessionStore.get(galleryId))
        assertTrue(GallerySessionStore.get("missing-gallery-id").isEmpty())

        val ids = (0 until 20).map { index ->
            GallerySessionStore.put(listOf("https://example.com/$index.jpg"))
        }
        assertTrue(GallerySessionStore.get(ids.first()).isEmpty())
        assertEquals(
            listOf("https://example.com/19.jpg"),
            GallerySessionStore.get(ids.last()),
        )
    }
}
