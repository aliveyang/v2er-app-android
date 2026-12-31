package me.ghui.v2er.v3.core.data.di

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.data.cache.DiskSnapshotCache
import me.ghui.v2er.v3.core.data.preferences.DraftDataStore
import me.ghui.v2er.v3.core.data.preferences.HistoryDataStore
import me.ghui.v2er.v3.core.data.preferences.NetworkConfigSnapshotProvider
import me.ghui.v2er.v3.core.data.preferences.SessionDataStore
import me.ghui.v2er.v3.core.data.preferences.SettingsDataStore
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.data.repository.DefaultAuthRepository
import me.ghui.v2er.v3.core.data.repository.DefaultEditorRepository
import me.ghui.v2er.v3.core.data.repository.DefaultFeedRepository
import me.ghui.v2er.v3.core.data.repository.DefaultImgurRepository
import me.ghui.v2er.v3.core.data.repository.DefaultMemberRepository
import me.ghui.v2er.v3.core.data.repository.DefaultNodeRepository
import me.ghui.v2er.v3.core.data.repository.DefaultNotificationRepository
import me.ghui.v2er.v3.core.data.repository.DefaultSearchRepository
import me.ghui.v2er.v3.core.data.repository.DefaultSettingsRepository
import me.ghui.v2er.v3.core.data.repository.DefaultTopicRepository
import me.ghui.v2er.v3.core.data.repository.EditorRepository
import me.ghui.v2er.v3.core.data.repository.FeedRepository
import me.ghui.v2er.v3.core.data.repository.ImgurRepository
import me.ghui.v2er.v3.core.data.repository.MemberRepository
import me.ghui.v2er.v3.core.data.repository.NodeRepository
import me.ghui.v2er.v3.core.data.repository.NotificationRepository
import me.ghui.v2er.v3.core.data.repository.SearchRepository
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.data.repository.TopicRepository
import me.ghui.v2er.v3.core.network.client.NetworkConfigProvider
import me.ghui.v2er.v4.core.network.SiteSecretStore
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {

    @Binds
    @Singleton
    abstract fun bindNetworkConfigProvider(
        impl: NetworkConfigSnapshotProvider,
    ): NetworkConfigProvider

    @Binds
    @Singleton
    abstract fun bindSettingsRepository(
        impl: DefaultSettingsRepository,
    ): SettingsRepository

    @Binds
    @Singleton
    abstract fun bindAuthRepository(
        impl: DefaultAuthRepository,
    ): AuthRepository

    @Binds
    @Singleton
    abstract fun bindFeedRepository(
        impl: DefaultFeedRepository,
    ): FeedRepository

    @Binds
    @Singleton
    abstract fun bindTopicRepository(
        impl: DefaultTopicRepository,
    ): TopicRepository

    @Binds
    @Singleton
    abstract fun bindNodeRepository(
        impl: DefaultNodeRepository,
    ): NodeRepository

    @Binds
    @Singleton
    abstract fun bindMemberRepository(
        impl: DefaultMemberRepository,
    ): MemberRepository

    @Binds
    @Singleton
    abstract fun bindNotificationRepository(
        impl: DefaultNotificationRepository,
    ): NotificationRepository

    @Binds
    @Singleton
    abstract fun bindSearchRepository(
        impl: DefaultSearchRepository,
    ): SearchRepository

    @Binds
    @Singleton
    abstract fun bindEditorRepository(
        impl: DefaultEditorRepository,
    ): EditorRepository

    @Binds
    @Singleton
    abstract fun bindImgurRepository(
        impl: DefaultImgurRepository,
    ): ImgurRepository

    companion object {

        @Provides
        @Singleton
        fun provideSettingsDataStore(
            @ApplicationContext context: Context,
            secretStore: SiteSecretStore,
        ): SettingsDataStore = SettingsDataStore(
            dataStore = PreferenceDataStoreFactory.create(
                produceFile = { context.preferencesDataStoreFile("v2er_settings") },
            ),
            secretStore = secretStore,
        )

        @Provides
        @Singleton
        fun provideSessionDataStore(
            @ApplicationContext context: Context,
            json: Json,
        ): SessionDataStore = SessionDataStore(
            dataStore = PreferenceDataStoreFactory.create(
                produceFile = { context.preferencesDataStoreFile("v2er_session") },
            ),
            json = json,
        )

        @Provides
        @Singleton
        fun provideDraftDataStore(
            @ApplicationContext context: Context,
            json: Json,
        ): DraftDataStore = DraftDataStore(
            dataStore = PreferenceDataStoreFactory.create(
                produceFile = { context.preferencesDataStoreFile("v2er_drafts") },
            ),
            json = json,
        )

        @Provides
        @Singleton
        fun provideHistoryDataStore(
            @ApplicationContext context: Context,
            json: Json,
        ): HistoryDataStore = HistoryDataStore(
            dataStore = PreferenceDataStoreFactory.create(
                produceFile = { context.preferencesDataStoreFile("v2er_history") },
            ),
            json = json,
        )

        @Provides
        @Singleton
        fun provideDiskSnapshotCache(
            @ApplicationContext context: Context,
            json: Json,
        ): DiskSnapshotCache = DiskSnapshotCache(
            cacheDir = context.cacheDir,
            json = json,
        )
    }
}
