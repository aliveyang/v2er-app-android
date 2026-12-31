package me.ghui.v2er.v3.core.data.repository

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import me.ghui.v2er.v3.core.data.preferences.InMemoryPreferencesDataStore
import me.ghui.v2er.v3.core.data.preferences.SettingsDataStore
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.data.SiteNetworkConfigSnapshotProvider
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheCoordinator
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheEpochManager
import me.ghui.v2er.v4.core.data.cache.MultiSiteDiskSnapshotCache
import me.ghui.v2er.v4.core.data.cache.MultiSiteFeedMemoryCache
import me.ghui.v2er.v4.core.data.cache.MultiSiteInFlightDeduplicator
import me.ghui.v2er.v4.core.data.cache.MultiSiteTopicMemoryCache
import me.ghui.v2er.v4.core.forum.AuthorSummary
import me.ghui.v2er.v4.core.forum.PagedResult
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.TopicDetail
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteUserAgentProvider
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createCoordinator(): MultiSiteCacheCoordinator {
        val epochManager = MultiSiteCacheEpochManager()
        return MultiSiteCacheCoordinator(
            epochManager = epochManager,
            feedCache = MultiSiteFeedMemoryCache(epochManager),
            topicCache = MultiSiteTopicMemoryCache(epochManager),
            diskCache = MultiSiteDiskSnapshotCache(tempFolder.newFolder("snapshots")),
            deduplicator = MultiSiteInFlightDeduplicator(epochManager),
        )
    }

    @Test
    fun updateNetworkExitConfig_updatesSnapshotAndClearsV4Caches() = runTest {
        val settingsDataStore = SettingsDataStore(InMemoryPreferencesDataStore())
        val preferencesStore = MultiSitePreferencesStore(InMemoryPreferencesDataStore())
        val cookieStore = SiteCookieStore()
        val snapshotProvider = SiteNetworkConfigSnapshotProvider(
            settingsDataStore = settingsDataStore,
            preferencesStore = preferencesStore,
            siteCookieStore = cookieStore,
        )
        val cacheCoordinator = createCoordinator()
        val siteHttpClientFactory = SiteHttpClientFactory(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
        )

        val repository = DefaultSettingsRepository(
            settingsDataStore = settingsDataStore,
            siteNetworkConfigSnapshotProvider = snapshotProvider,
            cacheCoordinator = cacheCoordinator,
            siteHttpClientFactory = siteHttpClientFactory,
        )

        cacheCoordinator.feedCache.put(
            siteId = SiteId.V2EX,
            tabId = "all",
            pageKey = "initial",
            result = PagedResult(
                items = listOf(
                    TopicCard(
                        siteId = SiteId.V2EX,
                        id = "42",
                        title = "Cached",
                        author = AuthorSummary(id = "u1", username = "alice"),
                    ),
                ),
            ),
        )
        cacheCoordinator.topicCache.put(
            siteId = SiteId.V2EX,
            topicId = "42",
            page = TopicDetailPage(
                detail = TopicDetail(
                    siteId = SiteId.V2EX,
                    id = "42",
                    title = "Cached",
                    author = AuthorSummary(id = "u1", username = "alice"),
                ),
                posts = PagedResult(items = emptyList()),
            ),
        )

        val mirrorA = "https://mirror-a.example.com"
        repository.updateNetworkExitConfig(NetworkExitConfig(mirrorOrigin = "  $mirrorA  "))

        assertEquals(mirrorA, snapshotProvider.globalConfig().mirrorOrigin)
        assertEquals(mirrorA, repository.settings.first().networkExitConfig.mirrorOrigin)
        assertNull(cacheCoordinator.feedCache.getFresh(SiteId.V2EX, "all", "initial"))
        assertNull(cacheCoordinator.topicCache.getFresh(SiteId.V2EX, "42"))
    }

    @Test
    fun updateNetworkExitConfig_evictsV4SiteHttpClientConnections() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val settingsDataStore = SettingsDataStore(InMemoryPreferencesDataStore())
            val preferencesStore = MultiSitePreferencesStore(InMemoryPreferencesDataStore())
            val cookieStore = SiteCookieStore()
            val snapshotProvider = SiteNetworkConfigSnapshotProvider(
                settingsDataStore = settingsDataStore,
                preferencesStore = preferencesStore,
                siteCookieStore = cookieStore,
            )
            val cacheCoordinator = createCoordinator()
            val siteHttpClientFactory = SiteHttpClientFactory(
                cookieStore = cookieStore,
                userAgentProvider = SiteUserAgentProvider(),
            )
            val repository = DefaultSettingsRepository(
                settingsDataStore = settingsDataStore,
                siteNetworkConfigSnapshotProvider = snapshotProvider,
                cacheCoordinator = cacheCoordinator,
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
                response.body.string()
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
