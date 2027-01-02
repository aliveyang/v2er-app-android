package me.ghui.v2er.v4.core.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.data.preferences.SettingsDataStore
import me.ghui.v2er.v3.core.data.repository.DefaultSettingsRepository
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheCoordinator
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheEpochManager
import me.ghui.v2er.v4.core.data.cache.MultiSiteDiskSnapshotCache
import me.ghui.v2er.v4.core.data.cache.MultiSiteFeedMemoryCache
import me.ghui.v2er.v4.core.data.cache.MultiSiteInFlightDeduplicator
import me.ghui.v2er.v4.core.data.cache.MultiSiteTopicMemoryCache
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.InMemorySiteRegistry
import me.ghui.v2er.v4.core.forum.SiteDataHooks
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteNetworkConfigProvider
import me.ghui.v2er.v4.core.network.SiteSecretStore
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import java.util.Locale
import javax.inject.Singleton

/**
 * Hilt bindings for the v4 multi-site data layer.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class V4DataModule {

    @Multibinds
    abstract fun bindForumSites(): Set<@JvmSuppressWildcards ForumSite>

    @Binds
    @Singleton
    abstract fun bindSiteNetworkConfigProvider(
        impl: SiteNetworkConfigSnapshotProvider,
    ): SiteNetworkConfigProvider

    @Binds
    @Singleton
    abstract fun bindSiteNetworkConfigUpdater(
        impl: SiteNetworkConfigSnapshotProvider,
    ): SiteNetworkConfigUpdater

    @Binds
    @Singleton
    abstract fun bindSettingsRepository(
        impl: DefaultSettingsRepository,
    ): SettingsRepository

    companion object {

        private const val MULTISITE_PREFS_FILE = "v4_multisite_prefs"
        private const val SETTINGS_PREFS_FILE = "v2er_settings"

        @Provides
        @Singleton
        fun provideSettingsDataStore(
            @ApplicationContext context: Context,
            secretStore: SiteSecretStore,
        ): SettingsDataStore = SettingsDataStore(
            dataStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                produceFile = { context.preferencesDataStoreFile(SETTINGS_PREFS_FILE) },
            ),
            secretStore = secretStore,
        )

        @Provides
        @Singleton
        fun provideMultiSitePreferencesStore(
            @ApplicationContext context: Context,
            json: Json,
            secretStore: SiteSecretStore,
        ): MultiSitePreferencesStore = MultiSitePreferencesStore(
            dataStore = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                produceFile = { context.preferencesDataStoreFile(MULTISITE_PREFS_FILE) },
            ),
            json = json,
            secretStore = secretStore,
        )

        @Provides
        @Singleton
        fun provideMultiSiteCacheEpochManager(): MultiSiteCacheEpochManager =
            MultiSiteCacheEpochManager()

        @Provides
        @Singleton
        fun provideMultiSiteFeedMemoryCache(
            epochManager: MultiSiteCacheEpochManager,
        ): MultiSiteFeedMemoryCache = MultiSiteFeedMemoryCache(epochManager)

        @Provides
        @Singleton
        fun provideMultiSiteTopicMemoryCache(
            epochManager: MultiSiteCacheEpochManager,
        ): MultiSiteTopicMemoryCache = MultiSiteTopicMemoryCache(epochManager)

        @Provides
        @Singleton
        fun provideMultiSiteDiskSnapshotCache(
            @ApplicationContext context: Context,
            json: Json,
        ): MultiSiteDiskSnapshotCache = MultiSiteDiskSnapshotCache(
            cacheDir = context.cacheDir,
            json = json,
        )

        @Provides
        @Singleton
        fun provideMultiSiteInFlightDeduplicator(
            epochManager: MultiSiteCacheEpochManager,
        ): MultiSiteInFlightDeduplicator = MultiSiteInFlightDeduplicator(epochManager)

        @Provides
        @Singleton
        fun provideMultiSiteCacheCoordinator(
            epochManager: MultiSiteCacheEpochManager,
            feedCache: MultiSiteFeedMemoryCache,
            topicCache: MultiSiteTopicMemoryCache,
            diskCache: MultiSiteDiskSnapshotCache,
            deduplicator: MultiSiteInFlightDeduplicator,
        ): MultiSiteCacheCoordinator = MultiSiteCacheCoordinator(
            epochManager = epochManager,
            feedCache = feedCache,
            topicCache = topicCache,
            diskCache = diskCache,
            deduplicator = deduplicator,
        )

        @Provides
        @Singleton
        fun provideSiteSessionCoordinator(
            siteRegistry: SiteRegistry,
            preferencesStore: MultiSitePreferencesStore,
            cookieStore: SiteCookieStore,
            sessionGeneration: SiteSessionGeneration,
            httpClientFactory: SiteHttpClientFactory,
            cacheCoordinator: MultiSiteCacheCoordinator,
            challengeBridge: ChallengeBridge,
        ): SiteSessionCoordinator = SiteSessionCoordinator(
            siteRegistry = siteRegistry,
            preferencesStore = preferencesStore,
            cookieStore = cookieStore,
            sessionGeneration = sessionGeneration,
            httpClientFactory = httpClientFactory,
            cacheCoordinator = cacheCoordinator,
            challengeBridge = challengeBridge,
        )

        @Provides
        @Singleton
        fun provideSiteDataHooks(
            preferencesStore: MultiSitePreferencesStore,
            cacheCoordinator: MultiSiteCacheCoordinator,
        ): SiteDataHooks = object : SiteDataHooks {
            override suspend fun cachedUsername(siteId: SiteId): String? =
                preferencesStore.observeAccount(siteId).firstOrNull()?.username

            override suspend fun loadBoardGroups(siteId: SiteId): List<BoardGroup>? =
                cacheCoordinator.diskCache.getBoardGroups(siteId)

            override suspend fun saveBoardGroups(siteId: SiteId, groups: List<BoardGroup>) {
                cacheCoordinator.diskCache.putBoardGroups(siteId, groups)
            }
        }

        @Provides
        @Singleton
        fun provideSiteRegistry(
            sites: Set<@JvmSuppressWildcards ForumSite>,
        ): SiteRegistry {
            val ordered = sites.sortedWith(
                compareBy<ForumSite>(
                    { sitePriority(it.descriptor.id) },
                    { it.descriptor.displayName.lowercase(Locale.ROOT) },
                    { it.descriptor.id.value },
                ),
            )
            return InMemorySiteRegistry(ordered)
        }

        private fun sitePriority(siteId: SiteId): Int = when (siteId) {
            SiteId.V2EX -> 0
            SiteId.LINUX_DO -> 1
            else -> 2
        }
    }
}
