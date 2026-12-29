package me.ghui.v2er.v3.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ProxyType
import java.net.URI
import javax.inject.Inject

data class NetworkSettingsUiState(
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val proxyEnabled: Boolean = false,
    val proxyType: ProxyType = ProxyType.HTTP,
    val proxyHost: String = "",
    val proxyPortText: String = "",
    val mirrorOrigin: String = "",
    val dohUrl: String = "",
    val v2exApiV2Token: String = "",
    val proxyHostError: String? = null,
    val proxyPortError: String? = null,
    val mirrorOriginError: String? = null,
    val dohUrlError: String? = null,
    val tokenError: String? = null,
) {
    val hasErrors: Boolean
        get() = proxyHostError != null ||
            proxyPortError != null ||
            mirrorOriginError != null ||
            dohUrlError != null ||
            tokenError != null
}

sealed interface NetworkSettingsEvent {
    data object Saved : NetworkSettingsEvent
    data class Error(val message: String) : NetworkSettingsEvent
}

@HiltViewModel
class NetworkSettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(NetworkSettingsUiState())
    val uiState: StateFlow<NetworkSettingsUiState> = _uiState.asStateFlow()

    private val _events = Channel<NetworkSettingsEvent>(Channel.BUFFERED)
    val events: Flow<NetworkSettingsEvent> = _events.receiveAsFlow()

    init {
        load()
    }

    private fun load() {
        viewModelScope.launch {
            val config = settingsRepository.settings.first().networkExitConfig
            _uiState.update {
                it.copy(
                    isLoading = false,
                    proxyEnabled = config.proxyEnabled,
                    proxyType = config.proxyType,
                    proxyHost = config.proxyHost,
                    proxyPortText = if (config.proxyPort > 0) config.proxyPort.toString() else "",
                    mirrorOrigin = config.mirrorOrigin,
                    dohUrl = config.dohUrl,
                    v2exApiV2Token = config.v2exApiV2Token,
                )
            }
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

    fun onMirrorOriginChange(origin: String) {
        _uiState.update { it.copy(mirrorOrigin = origin, mirrorOriginError = null) }
    }

    fun onDohUrlChange(url: String) {
        _uiState.update { it.copy(dohUrl = url, dohUrlError = null) }
    }

    fun onApiV2TokenChange(token: String) {
        _uiState.update { it.copy(v2exApiV2Token = token, tokenError = null) }
    }

    fun resetToDefault() {
        _uiState.update {
            it.copy(
                proxyEnabled = false,
                proxyType = ProxyType.HTTP,
                proxyHost = "",
                proxyPortText = "",
                mirrorOrigin = "",
                dohUrl = "",
                v2exApiV2Token = "",
                proxyHostError = null,
                proxyPortError = null,
                mirrorOriginError = null,
                dohUrlError = null,
                tokenError = null,
            )
        }
    }

    fun save() {
        val state = _uiState.value
        if (state.isSaving) return

        val proxyHostError = if (state.proxyEnabled) {
            validateProxyHost(state.proxyHost)
        } else {
            null
        }
        val proxyPortError = if (state.proxyEnabled) {
            validateProxyPort(state.proxyPortText)
        } else {
            null
        }
        val mirrorOriginError = validateMirrorOrigin(state.mirrorOrigin)
        val dohUrlError = validateDohUrl(state.dohUrl)
        val tokenError = validateApiV2Token(state.v2exApiV2Token)

        val validated = state.copy(
            proxyHostError = proxyHostError,
            proxyPortError = proxyPortError,
            mirrorOriginError = mirrorOriginError,
            dohUrlError = dohUrlError,
            tokenError = tokenError,
        )
        _uiState.value = validated
        if (validated.hasErrors) return

        val normalizedHost = normalizeProxyHost(state.proxyHost)
        val parsedPort = state.proxyPortText.trim().toIntOrNull() ?: 0
        val newConfig = NetworkExitConfig(
            proxyEnabled = state.proxyEnabled,
            proxyType = state.proxyType,
            proxyHost = if (state.proxyEnabled) normalizedHost else normalizedHost,
            proxyPort = if (state.proxyEnabled) parsedPort else parsedPort.coerceIn(0, 65535),
            mirrorOrigin = state.mirrorOrigin.trim().trimEnd('/'),
            dohUrl = state.dohUrl.trim(),
            v2exApiV2Token = state.v2exApiV2Token.trim(),
        )

        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            runCatching { settingsRepository.updateNetworkExitConfig(newConfig) }
                .onSuccess {
                    _uiState.update { it.copy(isSaving = false) }
                    _events.send(NetworkSettingsEvent.Saved)
                }
                .onFailure { throwable ->
                    _uiState.update { it.copy(isSaving = false) }
                    _events.send(NetworkSettingsEvent.Error(throwable.message ?: "保存网络配置失败"))
                }
        }
    }

    companion object {
        private val IPV4_REGEX = Regex("^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$")
        private val HOSTNAME_REGEX = Regex("^[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?(\\.[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)*$")
        private val IPV6_CHARS_REGEX = Regex("^[0-9a-fA-F:]+$")

        fun normalizeProxyHost(raw: String): String {
            val trimmed = raw.trim()
            return if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length > 2) {
                trimmed.substring(1, trimmed.length - 1)
            } else {
                trimmed
            }
        }

        fun validateProxyHost(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return "请输入代理主机地址"
            if (trimmed.any(Char::isWhitespace)) return "代理主机不能包含空格"
            if (trimmed.contains("://") || trimmed.contains('/')) {
                return "仅填写主机名或 IP，不要包含协议或路径"
            }
            val unwrapped = normalizeProxyHost(trimmed)
            if (unwrapped.isEmpty()) return "代理主机格式无效"
            if (unwrapped.contains(':')) {
                if (!isValidIpv6Literal(unwrapped)) {
                    return "IPv6 地址格式无效（示例：::1 或 2001:db8::1）"
                }
                return null
            }
            if (IPV4_REGEX.matches(unwrapped) || HOSTNAME_REGEX.matches(unwrapped)) {
                return null
            }
            return "代理主机格式无效"
        }

        private fun isValidIpv6Literal(candidate: String): Boolean {
            if (!IPV6_CHARS_REGEX.matches(candidate)) return false
            if (candidate.contains(":::")) return false
            val doubleColonCount = candidate.windowed(2).count { it == "::" }
            if (doubleColonCount > 1) return false
            if (candidate.startsWith(":") && !candidate.startsWith("::")) return false
            if (candidate.endsWith(":") && !candidate.endsWith("::")) return false

            val groups = if (doubleColonCount == 1) {
                val halves = candidate.split("::")
                val left = if (halves[0].isEmpty()) emptyList() else halves[0].split(':')
                val right = if (halves[1].isEmpty()) emptyList() else halves[1].split(':')
                if (left.size + right.size >= 8) return false
                left + right
            } else {
                val parts = candidate.split(':')
                if (parts.size != 8) return false
                parts
            }
            return groups.all { it.length in 1..4 }
        }

        fun validateProxyPort(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return "请输入代理端口"
            val port = trimmed.toIntOrNull() ?: return "端口必须为数字"
            if (port !in 1..65535) return "端口范围必须为 1 - 65535"
            return null
        }

        fun validateMirrorOrigin(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.any(Char::isWhitespace)) return "镜像源地址不能包含空格"
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return "镜像源 URL 格式无效"
            if (!uri.scheme.equals("https", ignoreCase = true)) {
                return "镜像源仅支持 HTTPS 协议（https://...）"
            }
            if (uri.host.isNullOrBlank()) return "镜像源缺少有效域名"
            if (!uri.rawQuery.isNullOrEmpty() || !uri.rawFragment.isNullOrEmpty()) {
                return "镜像源不能包含查询参数或锚点"
            }
            return null
        }

        fun validateDohUrl(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.any(Char::isWhitespace)) return "DoH 地址不能包含空格"
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return "DoH URL 格式无效"
            if (!uri.scheme.equals("https", ignoreCase = true)) {
                return "DoH 地址必须使用 HTTPS 协议（https://...）"
            }
            if (uri.host.isNullOrBlank()) return "DoH 地址缺少有效域名"
            return null
        }

        fun validateApiV2Token(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.any { it.isWhitespace() || it.isISOControl() }) {
                return "Bearer Token 不能包含空白或控制字符"
            }
            return null
        }
    }
}
