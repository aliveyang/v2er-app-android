package me.ghui.v2er.v3.core.data.repository

import kotlinx.coroutines.flow.Flow
import me.ghui.v2er.v3.core.data.preferences.SettingsDataStore
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.model.DarkModeConfig
import me.ghui.v2er.v3.core.model.FontScale
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ThemeStyle
import me.ghui.v2er.v4.core.data.SiteNetworkConfigSnapshotProvider
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheCoordinator
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import javax.inject.Inject
import javax.inject.Singleton

interface SettingsRepository {
    val settings: Flow<AppSettings>

    suspend fun updateThemeStyle(style: ThemeStyle)
    suspend fun updateDarkModeConfig(config: DarkModeConfig)
    suspend fun updateFontScale(scale: FontScale)
    suspend fun updateUseBuiltInBrowser(enabled: Boolean)
    suspend fun updateNetworkExitConfig(newConfig: NetworkExitConfig)
}

@Singleton
class DefaultSettingsRepository @Inject constructor(
    private val settingsDataStore: SettingsDataStore,
    private val siteNetworkConfigSnapshotProvider: SiteNetworkConfigSnapshotProvider,
    private val cacheCoordinator: MultiSiteCacheCoordinator,
    private val siteHttpClientFactory: SiteHttpClientFactory,
) : SettingsRepository {

    override val settings: Flow<AppSettings> = settingsDataStore.settings

    override suspend fun updateThemeStyle(style: ThemeStyle) = settingsDataStore.setThemeStyle(style)

    override suspend fun updateDarkModeConfig(config: DarkModeConfig) =
        settingsDataStore.setDarkModeConfig(config)

    override suspend fun updateFontScale(scale: FontScale) = settingsDataStore.setFontScale(scale)

    override suspend fun updateUseBuiltInBrowser(enabled: Boolean) =
        settingsDataStore.setUseBuiltInBrowser(enabled)

    override suspend fun updateNetworkExitConfig(newConfig: NetworkExitConfig) {
        val normalized = newConfig.copy(
            proxyHost = newConfig.proxyHost.trim(),
            mirrorOrigin = newConfig.mirrorOrigin.trim(),
            dohUrl = newConfig.dohUrl.trim(),
            v2exApiV2Token = newConfig.v2exApiV2Token.trim(),
        )
        settingsDataStore.setNetworkExitConfig(normalized)
        siteNetworkConfigSnapshotProvider.updateGlobalSnapshot(normalized)
        cacheCoordinator.epochManager.advanceAll()
        cacheCoordinator.feedCache.clear()
        cacheCoordinator.topicCache.clear()
        siteHttpClientFactory.evictAll()
    }
}
