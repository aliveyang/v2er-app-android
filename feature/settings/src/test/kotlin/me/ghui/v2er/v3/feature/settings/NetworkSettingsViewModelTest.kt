package me.ghui.v2er.v3.feature.settings

import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.model.DarkModeConfig
import me.ghui.v2er.v3.core.model.FontScale
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ProxyType
import me.ghui.v2er.v3.core.model.ThemeStyle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkSettingsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `rejects invalid proxy host and port when proxy is enabled`() = runTest {
        val repo = FakeSettingsRepository()
        val viewModel = NetworkSettingsViewModel(repo)
        advanceUntilIdle()

        viewModel.onProxyEnabledChange(true)
        viewModel.onProxyHostChange("http://127.0.0.1")
        viewModel.onProxyPortChange("70000")
        viewModel.save()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNotNull(state.proxyHostError)
        assertNotNull(state.proxyPortError)
        assertNull(repo.savedNetworkConfig)
    }

    @Test
    fun `accepts bracketed IPv6 proxy host and normalizes brackets on save`() = runTest {
        val repo = FakeSettingsRepository()
        val viewModel = NetworkSettingsViewModel(repo)
        advanceUntilIdle()

        viewModel.onProxyEnabledChange(true)
        viewModel.onProxyTypeChange(ProxyType.SOCKS5)
        viewModel.onProxyHostChange("[2001:db8::1]")
        viewModel.onProxyPortChange("1080")

        viewModel.events.test {
            viewModel.save()
            advanceUntilIdle()
            assertEquals(NetworkSettingsEvent.Saved, awaitItem())
        }

        val saved = repo.savedNetworkConfig
        assertNotNull(saved)
        assertEquals(true, saved?.proxyEnabled)
        assertEquals(ProxyType.SOCKS5, saved?.proxyType)
        assertEquals("2001:db8::1", saved?.proxyHost)
        assertEquals(1080, saved?.proxyPort)
    }

    @Test
    fun `rejects non-HTTPS mirror origin and DoH URL`() = runTest {
        val repo = FakeSettingsRepository()
        val viewModel = NetworkSettingsViewModel(repo)
        advanceUntilIdle()

        viewModel.onMirrorOriginChange("http://mirror.example.com")
        viewModel.onDohUrlChange("http://dns.example.com/dns-query")
        viewModel.onApiV2TokenChange("invalid token with space")
        viewModel.save()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNotNull(state.mirrorOriginError)
        assertNotNull(state.dohUrlError)
        assertNotNull(state.tokenError)
        assertNull(repo.savedNetworkConfig)
    }

    @Test
    fun `accepts valid HTTPS mirror, DoH, and Bearer token`() = runTest {
        val repo = FakeSettingsRepository()
        val viewModel = NetworkSettingsViewModel(repo)
        advanceUntilIdle()

        viewModel.onMirrorOriginChange("https://mirror.example.com/")
        viewModel.onDohUrlChange("https://cloudflare-dns.com/dns-query")
        viewModel.onApiV2TokenChange("v2ex-token-abc123")

        viewModel.events.test {
            viewModel.save()
            advanceUntilIdle()
            assertEquals(NetworkSettingsEvent.Saved, awaitItem())
        }

        val saved = repo.savedNetworkConfig
        assertEquals("https://mirror.example.com", saved?.mirrorOrigin)
        assertEquals("https://cloudflare-dns.com/dns-query", saved?.dohUrl)
        assertEquals("v2ex-token-abc123", saved?.v2exApiV2Token)
    }

    @Test
    fun `rejects mirror origin with query string`() = runTest {
        val repo = FakeSettingsRepository()
        val viewModel = NetworkSettingsViewModel(repo)
        advanceUntilIdle()

        viewModel.onMirrorOriginChange("https://mirror.example.com?foo=bar")
        viewModel.save()
        advanceUntilIdle()

        assertNotNull(viewModel.uiState.value.mirrorOriginError)
        assertNull(repo.savedNetworkConfig)
    }

    private class FakeSettingsRepository(
        initial: AppSettings = AppSettings(),
    ) : SettingsRepository {
        private val state = MutableStateFlow(initial)
        override val settings: Flow<AppSettings> = state
        override val lastSelectTab: Flow<HomeTab> = MutableStateFlow(HomeTab.ALL)
        override val xnaSubTab: Flow<Int> = MutableStateFlow(0)
        override val starSubTab: Flow<Int> = MutableStateFlow(0)
        override val dynamicShortcutVersion: Flow<Int> = MutableStateFlow(0)

        var savedNetworkConfig: NetworkExitConfig? = null

        override suspend fun setLastSelectTab(tab: HomeTab) = Unit
        override suspend fun setXnaSubTab(index: Int) = Unit
        override suspend fun setStarSubTab(index: Int) = Unit
        override suspend fun setDynamicShortcutVersion(version: Int) = Unit
        override suspend fun updateThemeStyle(style: ThemeStyle) = Unit
        override suspend fun updateDarkModeConfig(config: DarkModeConfig) = Unit
        override suspend fun updateFontScale(scale: FontScale) = Unit
        override suspend fun updateLongPressToThank(enabled: Boolean) = Unit
        override suspend fun updateAutoCheckIn(enabled: Boolean) = Unit
        override suspend fun updateReverseReplyOrder(enabled: Boolean) = Unit
        override suspend fun updateUseBuiltInBrowser(enabled: Boolean) = Unit
        override suspend fun updateScrollToCollapseTopBar(enabled: Boolean) = Unit
        override suspend fun updateTitleOverviewTwoLines(enabled: Boolean) = Unit
        override suspend fun updateHideReplyButton(enabled: Boolean) = Unit
        override suspend fun updateHighlightCommentCount(enabled: Boolean) = Unit
        override suspend fun updateHighlightOpReply(enabled: Boolean) = Unit
        override suspend fun updateDisableListAnimation(enabled: Boolean) = Unit
        override suspend fun updateImgurClientId(clientId: String) = Unit
        override suspend fun updateDefaultHomeTab(tab: HomeTab) = Unit

        override suspend fun updateNetworkExitConfig(newConfig: NetworkExitConfig) {
            savedNetworkConfig = newConfig
            state.value = state.value.copy(networkExitConfig = newConfig)
        }
    }
}
