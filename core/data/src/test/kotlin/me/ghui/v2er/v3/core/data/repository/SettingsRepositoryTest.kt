package me.ghui.v2er.v3.core.data.repository

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import me.ghui.v2er.v3.core.data.cache.CacheEpochManager
import me.ghui.v2er.v3.core.data.cache.FeedMemoryCache
import me.ghui.v2er.v3.core.data.cache.TopicMemoryCache
import me.ghui.v2er.v3.core.data.preferences.InMemoryPreferencesDataStore
import me.ghui.v2er.v3.core.data.preferences.NetworkConfigSnapshotProvider
import me.ghui.v2er.v3.core.data.preferences.SettingsDataStore
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.NewsPage
import me.ghui.v2er.v3.core.model.TopicDetail
import me.ghui.v2er.v3.core.model.TopicPage
import me.ghui.v2er.v3.core.network.client.HttpClientFactory
import me.ghui.v2er.v3.core.network.client.V2erCookieJar
import me.ghui.v2er.v3.core.network.client.V2exConstants
import me.ghui.v2er.v3.core.network.client.WebViewCookieBridge
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteUserAgentProvider
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRepositoryTest {

    private class FakeWebViewCookieBridge : WebViewCookieBridge {
        val cookiesByUrl = LinkedHashMap<String, MutableList<String>>()
        var flushedCount = 0

        override fun getCookie(url: String): String? = null

        override fun setCookie(url: String, cookieHeader: String) {
            cookiesByUrl.getOrPut(url) { mutableListOf() }.add(cookieHeader)
        }

        override fun removeAllCookies() {
            cookiesByUrl.clear()
        }

        override fun flush() {
            flushedCount++
        }
    }

    @Test
    fun updateNetworkExitConfig_advancesEpoch_clearsCaches_andMirrorsAndClearsCookies() = runTest {
        val settingsDataStore = SettingsDataStore(InMemoryPreferencesDataStore())
        val snapshotProvider = NetworkConfigSnapshotProvider(settingsDataStore)
        val epochManager = CacheEpochManager()
        val feedCache = FeedMemoryCache(epochManager)
        val topicCache = TopicMemoryCache(epochManager)
        val cookieBridge = FakeWebViewCookieBridge()
        val cookieJar = V2erCookieJar(snapshotProvider, cookieBridge)
        val httpClientFactory = HttpClientFactory(snapshotProvider, cookieJar)
        val siteHttpClientFactory = SiteHttpClientFactory(
            SiteCookieStore(),
            SiteUserAgentProvider(),
        )

        val repository = DefaultSettingsRepository(
            settingsDataStore = settingsDataStore,
            networkConfigSnapshotProvider = snapshotProvider,
            cacheEpochManager = epochManager,
            feedMemoryCache = feedCache,
            topicMemoryCache = topicCache,
            cookieJar = cookieJar,
            httpClientFactory = httpClientFactory,
            siteHttpClientFactory = siteHttpClientFactory,
        )

        // Seed official login cookies
        val officialUrl = V2exConstants.BASE_URL.toHttpUrl()
        val a2Cookie = Cookie.Builder()
            .name("A2")
            .value("secret-a2-token")
            .hostOnlyDomain(officialUrl.host)
            .path("/")
            .secure()
            .httpOnly()
            .build()
        cookieJar.saveFromResponse(officialUrl, listOf(a2Cookie))

        // Populate caches at epoch 0
        feedCache.putNewsPage(HomeTab.ALL, 1, NewsPage(page = 1))
        topicCache.put("42", 1, TopicPage(detail = TopicDetail(id = "42", title = "Cached")))

        // 1. Switch to mirror A
        val mirrorA = "https://mirror-a.example.com"
        repository.updateNetworkExitConfig(NetworkExitConfig(mirrorOrigin = mirrorA))

        assertEquals(1L, epochManager.currentEpoch())
        assertEquals(mirrorA, snapshotProvider.currentConfig().mirrorOrigin)
        assertEquals(mirrorA, repository.settings.first().networkExitConfig.mirrorOrigin)
        assertNull(feedCache.getNewsPage(HomeTab.ALL, 1))
        assertNull(topicCache.get("42", 1))

        // G1 安全契约：不再把 A2 登录 Cookie 镜像写入 v3 V2erCookieJar 的镜像域。
        val mirrorACookies = cookieJar.loadForRequest("$mirrorA/".toHttpUrl())
        assertTrue(mirrorACookies.none { it.name == "A2" })
        val writtenToA = cookieBridge.cookiesByUrl.entries
            .filter { it.key.startsWith(mirrorA) }
            .flatMap { it.value }
        assertTrue(writtenToA.none { it.contains("A2=secret-a2-token") })

        // 2. Switch from mirror A to mirror B -> old mirror A cookies cleared, mirror B gets no cookies
        val mirrorB = "https://mirror-b.example.com"
        repository.updateNetworkExitConfig(NetworkExitConfig(mirrorOrigin = mirrorB))

        assertEquals(2L, epochManager.currentEpoch())
        assertEquals(mirrorB, snapshotProvider.currentConfig().mirrorOrigin)

        // Old mirror A had expiration headers sent to bridge
        val expiredOnA = cookieBridge.cookiesByUrl.entries
            .filter { it.key.startsWith(mirrorA) }
            .flatMap { it.value }
        assertTrue(expiredOnA.any { it.contains("A2=;") && it.contains("Max-Age=0") })

        // New mirror B must not receive the mirrored A2 login cookie either.
        val mirrorBCookies = cookieJar.loadForRequest("$mirrorB/".toHttpUrl())
        assertTrue(mirrorBCookies.none { it.name == "A2" })
        val writtenToB = cookieBridge.cookiesByUrl.entries
            .filter { it.key.startsWith(mirrorB) }
            .flatMap { it.value }
        assertTrue(writtenToB.none { it.contains("A2=secret-a2-token") })
    }

    @Test
    fun updateNetworkExitConfig_evictsV4SiteHttpClientConnections() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val settingsDataStore = SettingsDataStore(InMemoryPreferencesDataStore())
            val snapshotProvider = NetworkConfigSnapshotProvider(settingsDataStore)
            val epochManager = CacheEpochManager()
            val cookieBridge = FakeWebViewCookieBridge()
            val cookieJar = V2erCookieJar(snapshotProvider, cookieBridge)
            val httpClientFactory = HttpClientFactory(snapshotProvider, cookieJar)
            val siteHttpClientFactory = SiteHttpClientFactory(
                SiteCookieStore(),
                SiteUserAgentProvider(),
            )
            val repository = DefaultSettingsRepository(
                settingsDataStore = settingsDataStore,
                networkConfigSnapshotProvider = snapshotProvider,
                cacheEpochManager = epochManager,
                feedMemoryCache = FeedMemoryCache(epochManager),
                topicMemoryCache = TopicMemoryCache(epochManager),
                cookieJar = cookieJar,
                httpClientFactory = httpClientFactory,
                siteHttpClientFactory = siteHttpClientFactory,
            )

            val siteClient = siteHttpClientFactory.clientFor(
                SiteId.V2EX,
                server.url("/").toString(),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            siteClient.newCall(
                Request.Builder().url(server.url("/topic")).build(),
            ).execute().use { response ->
                assertEquals(200, response.code)
                response.body?.string()
            }
            assertEquals(1, siteClient.connectionPool.connectionCount())

            repository.updateNetworkExitConfig(
                NetworkExitConfig(mirrorOrigin = "https://mirror-evict.example.com"),
            )

            assertEquals(0, siteClient.connectionPool.connectionCount())
        } finally {
            server.shutdown()
        }
    }
}
