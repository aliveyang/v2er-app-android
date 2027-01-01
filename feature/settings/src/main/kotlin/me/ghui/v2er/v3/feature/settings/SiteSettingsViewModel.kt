package me.ghui.v2er.v3.feature.settings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.model.ProxyType
import me.ghui.v2er.v3.core.model.suspendRunCatching
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.data.SiteConfig
import me.ghui.v2er.v4.core.data.SiteNetworkConfigSnapshotProvider
import me.ghui.v2er.v4.core.data.SiteNetworkMode
import me.ghui.v2er.v4.core.data.SiteSessionCoordinator
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheCoordinator
import me.ghui.v2er.v4.core.forum.SiteCapabilities
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import javax.inject.Inject

data class SiteSettingsUiState(
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val siteId: SiteId = SiteId.V2EX,
    val siteName: String = "",
    val baseUrl: String = "",
    val capabilities: SiteCapabilities = SiteCapabilities(),
    val account: UserAccount? = null,
    val enabled: Boolean = true,
    val canDisable: Boolean = true,
    val networkMode: SiteNetworkMode = SiteNetworkMode.FOLLOW_GLOBAL,
    val proxyEnabled: Boolean = false,
    val proxyType: ProxyType = ProxyType.HTTP,
    val proxyHost: String = "",
    val proxyPortText: String = "",
    val dohUrl: String = "",
    val mirrorOrigin: String = "",
    val apiV2Token: String = "",
    val proxyHostError: String? = null,
    val proxyPortError: String? = null,
    val dohUrlError: String? = null,
    val mirrorOriginError: String? = null,
    val tokenError: String? = null,
) {
    val isLoggedIn: Boolean
        get() = account != null && account.username.isNotBlank()

    val accountName: String
        get() = account?.displayName?.takeIf { it.isNotBlank() }
            ?: account?.username.orEmpty()

    val hasErrors: Boolean
        get() = proxyHostError != null ||
            proxyPortError != null ||
            dohUrlError != null ||
            mirrorOriginError != null ||
            tokenError != null
}

sealed interface SiteSettingsEvent {
    data class Message(val text: String) : SiteSettingsEvent
}

@HiltViewModel
class SiteSettingsViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val siteRegistry: SiteRegistry,
    private val preferencesStore: MultiSitePreferencesStore,
    private val settingsRepository: SettingsRepository,
    private val siteSessionCoordinator: SiteSessionCoordinator,
    private val siteNetworkConfigSnapshotProvider: SiteNetworkConfigSnapshotProvider,
    private val siteHttpClientFactory: SiteHttpClientFactory,
    private val siteCookieStore: SiteCookieStore,
    private val cacheCoordinator: MultiSiteCacheCoordinator? = null,
) : ViewModel() {

    private val siteId: SiteId = savedStateHandle.get<String>("siteId")
        ?.takeIf { it.isNotBlank() }
        ?.let { runCatching { SiteId(it) }.getOrNull() }
        ?: SiteId.V2EX

    private val _uiState = MutableStateFlow(SiteSettingsUiState(siteId = siteId))
    val uiState: StateFlow<SiteSettingsUiState> = _uiState.asStateFlow()

    private val _events = Channel<SiteSettingsEvent>(Channel.BUFFERED)
    val events: Flow<SiteSettingsEvent> = _events.receiveAsFlow()

    init {
        load()
        observeAccount()
    }

    private fun observeAccount() {
        viewModelScope.launch {
            preferencesStore.observeAccount(siteId).collectLatest { account ->
                _uiState.update { it.copy(account = account) }
            }
        }
    }

    private fun load() {
        viewModelScope.launch {
            val site = siteRegistry.find(siteId)
            val descriptor = site?.descriptor
            val allSiteIds = siteRegistry.sites.map { it.descriptor.id }
            val allConfigs = preferencesStore.observeAllSiteConfigs(allSiteIds).first()
            val hasSaved = preferencesStore.hasSavedSiteConfig(siteId).first()
            val rawConfig = allConfigs[siteId] ?: SiteConfig()
            val globalConfig = settingsRepository.settings.first().networkExitConfig

            val effectiveInitial = if (!hasSaved && siteId == SiteId.V2EX) {
                rawConfig.copy(
                    mirrorOrigin = rawConfig.mirrorOrigin.ifBlank { globalConfig.mirrorOrigin },
                    apiV2Token = rawConfig.apiV2Token.ifBlank { globalConfig.v2exApiV2Token },
                )
            } else {
                rawConfig
            }

            val enabledCount = allConfigs.values.count { it.enabled }
            val canDisable = !effectiveInitial.enabled || enabledCount > 1

            _uiState.update {
                it.copy(
                    isLoading = false,
                    siteId = siteId,
                    siteName = descriptor?.displayName ?: siteId.value,
                    baseUrl = descriptor?.baseUrl.orEmpty(),
                    capabilities = descriptor?.capabilities ?: SiteCapabilities(),
                    enabled = effectiveInitial.enabled,
                    canDisable = canDisable,
                    networkMode = effectiveInitial.networkMode,
                    proxyEnabled = effectiveInitial.proxyEnabled,
                    proxyType = effectiveInitial.proxyType,
                    proxyHost = effectiveInitial.proxyHost,
                    proxyPortText = if (effectiveInitial.proxyPort > 0) effectiveInitial.proxyPort.toString() else "",
                    dohUrl = effectiveInitial.dohUrl,
                    mirrorOrigin = effectiveInitial.mirrorOrigin,
                    apiV2Token = effectiveInitial.apiV2Token,
                )
            }
        }
    }

    fun onEnabledChange(enabled: Boolean) {
        val current = _uiState.value
        if (!enabled && !current.canDisable) {
            viewModelScope.launch {
                _events.send(SiteSettingsEvent.Message("至少需要保留一个启用的站点"))
            }
            return
        }
        _uiState.update { it.copy(enabled = enabled) }
    }

    fun onNetworkModeChange(mode: SiteNetworkMode) {
        _uiState.update {
            it.copy(
                networkMode = mode,
                proxyHostError = null,
                proxyPortError = null,
                dohUrlError = null,
            )
        }
    }

    fun onProxyEnabledChange(enabled: Boolean) {
        _uiState.update {
            it.copy(
                proxyEnabled = enabled,
                proxyHostError = if (enabled) it.proxyHostError else null,
                proxyPortError = if (enabled) it.proxyPortError else null,
            )
        }
    }

    fun onProxyTypeChange(type: ProxyType) {
        _uiState.update { it.copy(proxyType = type) }
    }

    fun onProxyHostChange(host: String) {
        _uiState.update { it.copy(proxyHost = host, proxyHostError = null) }
    }

    fun onProxyPortChange(portText: String) {
        val filtered = portText.filter(Char::isDigit).take(5)
        _uiState.update { it.copy(proxyPortText = filtered, proxyPortError = null) }
    }

    fun onDohUrlChange(url: String) {
        _uiState.update { it.copy(dohUrl = url, dohUrlError = null) }
    }

    fun onMirrorOriginChange(origin: String) {
        _uiState.update { it.copy(mirrorOrigin = origin, mirrorOriginError = null) }
    }

    fun onApiV2TokenChange(token: String) {
        _uiState.update { it.copy(apiV2Token = token, tokenError = null) }
    }

    fun resetNetworkOverrides() {
        _uiState.update {
            it.copy(
                networkMode = SiteNetworkMode.FOLLOW_GLOBAL,
                proxyEnabled = false,
                proxyType = ProxyType.HTTP,
                proxyHost = "",
                proxyPortText = "",
                dohUrl = "",
                mirrorOrigin = "",
                apiV2Token = "",
                proxyHostError = null,
                proxyPortError = null,
                dohUrlError = null,
                mirrorOriginError = null,
                tokenError = null,
            )
        }
    }

    fun save() {
        val state = _uiState.value
        if (state.isSaving) return

        val validateCustom = state.networkMode == SiteNetworkMode.CUSTOM
        val proxyHostError = if (validateCustom && state.proxyEnabled) {
            NetworkSettingsViewModel.validateProxyHost(state.proxyHost)
        } else {
            null
        }
        val proxyPortError = if (validateCustom && state.proxyEnabled) {
            NetworkSettingsViewModel.validateProxyPort(state.proxyPortText)
        } else {
            null
        }
        val dohUrlError = if (validateCustom) {
            NetworkSettingsViewModel.validateDohUrl(state.dohUrl)
        } else {
            null
        }
        val mirrorOriginError = if (state.capabilities.supportsMirrorOrigin) {
            NetworkSettingsViewModel.validateMirrorOrigin(state.mirrorOrigin)
        } else {
            null
        }
        val tokenError = if (state.capabilities.supportsApiV2Token) {
            NetworkSettingsViewModel.validateApiV2Token(state.apiV2Token)
        } else {
            null
        }

        val validated = state.copy(
            proxyHostError = proxyHostError,
            proxyPortError = proxyPortError,
            dohUrlError = dohUrlError,
            mirrorOriginError = mirrorOriginError,
            tokenError = tokenError,
        )
        _uiState.value = validated
        if (validated.hasErrors) return

        val normalizedHost = NetworkSettingsViewModel.normalizeProxyHost(state.proxyHost)
        val parsedPort = state.proxyPortText.trim().toIntOrNull()?.coerceIn(0, 65535) ?: 0
        val newConfig = SiteConfig(
            enabled = state.enabled,
            networkMode = state.networkMode,
            proxyEnabled = state.proxyEnabled,
            proxyType = state.proxyType,
            proxyHost = normalizedHost,
            proxyPort = parsedPort,
            dohUrl = state.dohUrl.trim(),
            mirrorOrigin = if (state.capabilities.supportsMirrorOrigin) {
                state.mirrorOrigin.trim().trimEnd('/')
            } else {
                ""
            },
            apiV2Token = if (state.capabilities.supportsApiV2Token) {
                state.apiV2Token.trim()
            } else {
                ""
            },
        )

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            suspendRunCatching {
                val allSiteIds = siteRegistry.sites.map { it.descriptor.id }
                val allConfigs = preferencesStore.observeAllSiteConfigs(allSiteIds).first()
                val otherEnabled = allSiteIds.filter { it != siteId && (allConfigs[it]?.enabled != false) }
                if (!newConfig.enabled && otherEnabled.isEmpty()) {
                    throw IllegalStateException("至少需要保留一个启用的站点")
                }

                preferencesStore.updateSiteConfig(siteId, newConfig)
                siteNetworkConfigSnapshotProvider.updateSiteSnapshot(siteId, newConfig)

                if (state.capabilities.supportsMirrorOrigin) {
                    siteCookieStore.setSiteMirrorHost(
                        siteId = siteId,
                        mirrorOrigin = newConfig.mirrorOrigin.takeIf { it.isNotBlank() },
                    )
                }

                cacheCoordinator?.epochManager?.advance(siteId)
                cacheCoordinator?.feedCache?.invalidateSite(siteId)
                cacheCoordinator?.topicCache?.invalidateSite(siteId)
                siteHttpClientFactory.evict(siteId)

                if (!newConfig.enabled) {
                    val active = preferencesStore.activeSiteId.first()
                    if (active == siteId) {
                        preferencesStore.setActiveSiteId(otherEnabled.first())
                    }
                }
            }.onSuccess {
                _uiState.update { it.copy(isSaving = false) }
                _events.send(SiteSettingsEvent.Message("${state.siteName} 配置已保存并生效"))
            }.onFailure { throwable ->
                _uiState.update { it.copy(isSaving = false) }
                _events.send(SiteSettingsEvent.Message(throwable.message ?: "保存站点配置失败"))
            }
        }
    }

    fun logout() {
        if (_uiState.value.isSaving) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            suspendRunCatching {
                siteSessionCoordinator.logout(siteId)
            }.onSuccess {
                _uiState.update { it.copy(isSaving = false) }
                _events.send(SiteSettingsEvent.Message("已退出 ${_uiState.value.siteName} 账号"))
            }.onFailure { throwable ->
                _uiState.update { it.copy(isSaving = false) }
                _events.send(SiteSettingsEvent.Message(throwable.message ?: "退出登录失败，请稍后重试"))
            }
        }
    }

    fun clearSiteData() {
        viewModelScope.launch {
            suspendRunCatching {
                preferencesStore.clearReadHistory(siteId)
                siteHttpClientFactory.evict(siteId)
                cacheCoordinator?.onSessionChanged(siteId)
            }
            _events.send(SiteSettingsEvent.Message("已清理 ${_uiState.value.siteName} 已读记录与连接缓存"))
        }
    }
}
