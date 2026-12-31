package me.ghui.v2er.v4.core.data

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import kotlinx.serialization.json.Json
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.InMemorySiteRegistry
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteNetworkConfigProvider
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

    companion object {

        private const val MULTISITE_PREFS_FILE = "v4_multisite_prefs"

        @Provides
        @Singleton
        fun provideMultiSitePreferencesStore(
            @ApplicationContext context: Context,
            json: Json,
        ): MultiSitePreferencesStore = MultiSitePreferencesStore(
            dataStore = PreferenceDataStoreFactory.create(
                produceFile = { context.preferencesDataStoreFile(MULTISITE_PREFS_FILE) },
            ),
            json = json,
        )

        @Provides
        @Singleton
        fun provideSiteSessionCoordinator(
            siteRegistry: SiteRegistry,
            preferencesStore: MultiSitePreferencesStore,
            cookieStore: SiteCookieStore,
        ): SiteSessionCoordinator = SiteSessionCoordinator(
            siteRegistry = siteRegistry,
            preferencesStore = preferencesStore,
            cookieStore = cookieStore,
        )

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
