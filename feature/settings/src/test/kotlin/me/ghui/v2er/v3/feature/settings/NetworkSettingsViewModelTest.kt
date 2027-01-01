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
    fun `rejects non-HTTPS DoH URL while keeping migrated fields unblocked`() = runTest {
        val repo = FakeSettingsRepository(
            initial = AppSettings(
                networkExitConfig = NetworkExitConfig(
                    mirrorOrigin = "http://legacy-dirty-mirror.example.com",
                    v2exApiV2Token = "legacy token with space",
                ),
            ),
        )
        val viewModel = NetworkSettingsViewModel(repo)
        advanceUntilIdle()

        viewModel.onDohUrlChange("http://dns.example.com/dns-query")
        viewModel.save()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull(state.mirrorOriginError)
        assertNotNull(state.dohUrlError)
        assertNull(state.tokenError)
        assertNull(repo.savedNetworkConfig)
    }

    @Test
    fun `resetToDefault preserves migrated V2EX mirror and token while resetting proxy and DoH`() = runTest {
        val repo = FakeSettingsRepository(
            initial = AppSettings(
                networkExitConfig = NetworkExitConfig(
                    proxyEnabled = true,
                    proxyType = ProxyType.SOCKS5,
                    proxyHost = "127.0.0.1",
                    proxyPort = 1080,
                    mirrorOrigin = "https://mirror.example.com",
                    dohUrl = "https://cloudflare-dns.com/dns-query",
                    v2exApiV2Token = "v2ex-token-abc123",
                ),
            ),
        )
        val viewModel = NetworkSettingsViewModel(repo)
        advanceUntilIdle()

        viewModel.resetToDefault()
        viewModel.events.test {
            viewModel.save()
            advanceUntilIdle()
            assertEquals(NetworkSettingsEvent.Saved, awaitItem())
        }

        val saved = repo.savedNetworkConfig
        assertNotNull(saved)
        assertEquals(false, saved?.proxyEnabled)
        assertEquals("", saved?.dohUrl)
        assertEquals("https://mirror.example.com", saved?.mirrorOrigin)
        assertEquals("v2ex-token-abc123", saved?.v2exApiV2Token)
    }

    @Test
    fun `validates mirror origin helper directly`() {
        assertNotNull(NetworkSettingsViewModel.validateMirrorOrigin("https://mirror.example.com?foo=bar"))
        assertNotNull(NetworkSettingsViewModel.validateMirrorOrigin("http://mirror.example.com"))
        assertNull(NetworkSettingsViewModel.validateMirrorOrigin("https://mirror.example.com"))
    }

    private class FakeSettingsRepository(
        initial: AppSettings = AppSettings(),
    ) : SettingsRepository {
        private val state = MutableStateFlow(initial)
        override val settings: Flow<AppSettings> = state

        var savedNetworkConfig: NetworkExitConfig? = null

        override suspend fun updateThemeStyle(style: ThemeStyle) = Unit
        override suspend fun updateDarkModeConfig(config: DarkModeConfig) = Unit
        override suspend fun updateFontScale(scale: FontScale) = Unit
        override suspend fun updateUseBuiltInBrowser(enabled: Boolean) = Unit

        override suspend fun updateNetworkExitConfig(newConfig: NetworkExitConfig) {
            savedNetworkConfig = newConfig
            state.value = state.value.copy(networkExitConfig = newConfig)
        }
    }
}
