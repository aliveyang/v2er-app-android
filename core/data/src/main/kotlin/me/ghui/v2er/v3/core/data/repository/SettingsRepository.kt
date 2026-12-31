package me.ghui.v2er.v3.core.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import me.ghui.v2er.v3.core.data.cache.CacheEpochManager
import me.ghui.v2er.v3.core.data.cache.FeedMemoryCache
import me.ghui.v2er.v3.core.data.cache.TopicMemoryCache
import me.ghui.v2er.v3.core.data.preferences.NetworkConfigSnapshotProvider
import me.ghui.v2er.v3.core.data.preferences.SettingsDataStore
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.model.DarkModeConfig
import me.ghui.v2er.v3.core.model.FontScale
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ThemeStyle
import me.ghui.v2er.v3.core.network.client.HttpClientFactory
import me.ghui.v2er.v3.core.network.client.V2erCookieJar
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import javax.inject.Inject
import javax.inject.Singleton

interface SettingsRepository {
    val settings: Flow<AppSettings>
    val lastSelectTab: Flow<HomeTab>
    val xnaSubTab: Flow<Int>
    val starSubTab: Flow<Int>
    val dynamicShortcutVersion: Flow<Int>

    suspend fun setLastSelectTab(tab: HomeTab)
    suspend fun setXnaSubTab(index: Int)
    suspend fun setStarSubTab(index: Int)
    suspend fun setDynamicShortcutVersion(version: Int)

    suspend fun updateThemeStyle(style: ThemeStyle)
    suspend fun updateDarkModeConfig(config: DarkModeConfig)
    suspend fun updateFontScale(scale: FontScale)
    suspend fun updateLongPressToThank(enabled: Boolean)
    suspend fun updateAutoCheckIn(enabled: Boolean)
    suspend fun updateReverseReplyOrder(enabled: Boolean)
    suspend fun updateUseBuiltInBrowser(enabled: Boolean)
    suspend fun updateScrollToCollapseTopBar(enabled: Boolean)
    suspend fun updateTitleOverviewTwoLines(enabled: Boolean)
    suspend fun updateHideReplyButton(enabled: Boolean)
    suspend fun updateHighlightCommentCount(enabled: Boolean)
    suspend fun updateHighlightOpReply(enabled: Boolean)
    suspend fun updateDisableListAnimation(enabled: Boolean)
    suspend fun updateImgurClientId(clientId: String)
    suspend fun updateDefaultHomeTab(tab: HomeTab)
    suspend fun updateNetworkExitConfig(newConfig: NetworkExitConfig)
}

@Singleton
class DefaultSettingsRepository @Inject constructor(
    private val settingsDataStore: SettingsDataStore,
    private val networkConfigSnapshotProvider: NetworkConfigSnapshotProvider,
    private val cacheEpochManager: CacheEpochManager,
    private val feedMemoryCache: FeedMemoryCache,
    private val topicMemoryCache: TopicMemoryCache,
    private val cookieJar: V2erCookieJar,
    private val httpClientFactory: HttpClientFactory,
    private val siteHttpClientFactory: SiteHttpClientFactory,
) : SettingsRepository {

    override val settings: Flow<AppSettings> = settingsDataStore.settings
    override val lastSelectTab: Flow<HomeTab> = settingsDataStore.lastSelectTab
    override val xnaSubTab: Flow<Int> = settingsDataStore.xnaSubTab
    override val starSubTab: Flow<Int> = settingsDataStore.starSubTab
    override val dynamicShortcutVersion: Flow<Int> = settingsDataStore.dynamicShortcutVersion

    override suspend fun setLastSelectTab(tab: HomeTab) = settingsDataStore.setLastSelectTab(tab)
    override suspend fun setXnaSubTab(index: Int) = settingsDataStore.setXnaSubTab(index)
    override suspend fun setStarSubTab(index: Int) = settingsDataStore.setStarSubTab(index)
    override suspend fun setDynamicShortcutVersion(version: Int) =
        settingsDataStore.setDynamicShortcutVersion(version)

    override suspend fun updateThemeStyle(style: ThemeStyle) = settingsDataStore.setThemeStyle(style)
    override suspend fun updateDarkModeConfig(config: DarkModeConfig) =
        settingsDataStore.setDarkModeConfig(config)
    override suspend fun updateFontScale(scale: FontScale) = settingsDataStore.setFontScale(scale)
    override suspend fun updateLongPressToThank(enabled: Boolean) =
        settingsDataStore.setLongPressToThank(enabled)
    override suspend fun updateAutoCheckIn(enabled: Boolean) =
        settingsDataStore.setAutoCheckIn(enabled)
    override suspend fun updateReverseReplyOrder(enabled: Boolean) =
        settingsDataStore.setReverseReplyOrder(enabled)
    override suspend fun updateUseBuiltInBrowser(enabled: Boolean) =
        settingsDataStore.setUseBuiltInBrowser(enabled)
    override suspend fun updateScrollToCollapseTopBar(enabled: Boolean) =
        settingsDataStore.setScrollToCollapseTopBar(enabled)
    override suspend fun updateTitleOverviewTwoLines(enabled: Boolean) =
        settingsDataStore.setTitleOverviewTwoLines(enabled)
    override suspend fun updateHideReplyButton(enabled: Boolean) =
        settingsDataStore.setHideReplyButton(enabled)
    override suspend fun updateHighlightCommentCount(enabled: Boolean) =
        settingsDataStore.setHighlightCommentCount(enabled)
    override suspend fun updateHighlightOpReply(enabled: Boolean) =
        settingsDataStore.setHighlightOpReply(enabled)
    override suspend fun updateDisableListAnimation(enabled: Boolean) =
        settingsDataStore.setDisableListAnimation(enabled)
    override suspend fun updateImgurClientId(clientId: String) =
        settingsDataStore.setImgurClientId(clientId)
    override suspend fun updateDefaultHomeTab(tab: HomeTab) =
        settingsDataStore.setDefaultHomeTab(tab)

    override suspend fun updateNetworkExitConfig(newConfig: NetworkExitConfig) {
        val oldConfig = settingsDataStore.networkExitConfig.first()
        val normalized = newConfig.copy(
            proxyHost = newConfig.proxyHost.trim(),
            mirrorOrigin = newConfig.mirrorOrigin.trim(),
            dohUrl = newConfig.dohUrl.trim(),
            v2exApiV2Token = newConfig.v2exApiV2Token.trim(),
        )

        settingsDataStore.setNetworkExitConfig(normalized)
        networkConfigSnapshotProvider.updateSnapshot(normalized)

        cacheEpochManager.advance()
        feedMemoryCache.clear()
        topicMemoryCache.clear()

        val oldMirror = oldConfig.mirrorOrigin.trim()
        val newMirror = normalized.mirrorOrigin
        if (oldMirror.isNotEmpty() && !oldMirror.equals(newMirror, ignoreCase = true)) {
            cookieJar.clearMirrorCookies(oldMirror)
        }
        if (newMirror.isNotEmpty()) {
            cookieJar.mirrorLoginCookiesTo(newMirror)
        }

        httpClientFactory.evictConnections()
        siteHttpClientFactory.evictAll()
    }
}
