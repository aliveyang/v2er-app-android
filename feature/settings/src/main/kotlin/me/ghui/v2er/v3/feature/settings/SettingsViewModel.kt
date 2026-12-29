package me.ghui.v2er.v3.feature.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.SingletonImageLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.data.repository.FeedRepository
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.model.FontScale
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ProxyType
import me.ghui.v2er.v3.core.model.ThemeStyle
import me.ghui.v2er.v3.core.model.UserSession
import java.io.File
import javax.inject.Inject

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val session: UserSession? = null,
    val cacheSizeBytes: Long = 0L,
    val isClearingCache: Boolean = false,
) {
    val isLoggedIn: Boolean
        get() = session?.isLoggedIn == true && session.username.isNotBlank()

    val networkExitSummary: String
        get() = formatNetworkExitSummary(settings.networkExitConfig)
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val authRepository: AuthRepository,
    private val feedRepository: FeedRepository,
) : ViewModel() {

    private val cacheSizeBytes = MutableStateFlow(0L)
    private val isClearingCache = MutableStateFlow(false)

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.settings,
        authRepository.session,
        cacheSizeBytes,
        isClearingCache,
    ) { settings, session, cacheBytes, clearing ->
        SettingsUiState(
            settings = settings,
            session = session,
            cacheSizeBytes = cacheBytes,
            isClearingCache = clearing,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(),
    )

    fun refreshCacheSize(context: Context) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val size = withContext(Dispatchers.IO) {
                computeCacheBytes(appContext)
            }
            cacheSizeBytes.value = size
        }
    }

    fun clearCache(context: Context, onComplete: () -> Unit = {}) {
        if (isClearingCache.value) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            isClearingCache.value = true
            withContext(Dispatchers.IO) {
                runCatching {
                    val loader = SingletonImageLoader.get(appContext)
                    loader.memoryCache?.clear()
                    loader.diskCache?.clear()
                }
                runCatching {
                    feedRepository.clearCache()
                }
                runCatching {
                    File(appContext.cacheDir, "shared_images").deleteRecursively()
                }
            }
            cacheSizeBytes.value = withContext(Dispatchers.IO) {
                computeCacheBytes(appContext)
            }
            isClearingCache.value = false
            onComplete()
        }
    }

    fun updateThemeStyle(style: ThemeStyle) {
        viewModelScope.launch { settingsRepository.updateThemeStyle(style) }
    }

    fun updateFontScale(scale: FontScale) {
        viewModelScope.launch { settingsRepository.updateFontScale(scale) }
    }

    fun updateLongPressToThank(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateLongPressToThank(enabled) }
    }

    fun updateAutoCheckIn(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateAutoCheckIn(enabled) }
    }

    fun updateReverseReplyOrder(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateReverseReplyOrder(enabled) }
    }

    fun updateUseBuiltInBrowser(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateUseBuiltInBrowser(enabled) }
    }

    fun updateScrollToCollapseTopBar(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateScrollToCollapseTopBar(enabled) }
    }

    fun updateTitleOverviewTwoLines(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateTitleOverviewTwoLines(enabled) }
    }

    fun updateHideReplyButton(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateHideReplyButton(enabled) }
    }

    fun updateHighlightCommentCount(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateHighlightCommentCount(enabled) }
    }

    fun updateHighlightOpReply(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateHighlightOpReply(enabled) }
    }

    fun updateDisableListAnimation(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateDisableListAnimation(enabled) }
    }

    fun updateImgurClientId(clientId: String) {
        viewModelScope.launch { settingsRepository.updateImgurClientId(clientId.trim()) }
    }

    fun logout(onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            authRepository.logout()
            onComplete()
        }
    }

    private fun computeCacheBytes(context: Context): Long {
        var total = 0L
        val loader = runCatching { SingletonImageLoader.get(context) }.getOrNull()
        val diskCacheSize = runCatching { loader?.diskCache?.size ?: 0L }.getOrDefault(0L)
        total += diskCacheSize
        val sharedDir = File(context.cacheDir, "shared_images")
        if (sharedDir.exists()) {
            total += sharedDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
        return total
    }
}

internal fun formatNetworkExitSummary(config: NetworkExitConfig): String {
    val parts = buildList {
        if (config.hasValidProxy) {
            val typeLabel = when (config.proxyType) {
                ProxyType.HTTP -> "HTTP"
                ProxyType.SOCKS5 -> "SOCKS5"
            }
            add("代理($typeLabel)")
        }
        if (config.hasMirror) {
            add("镜像源")
        }
        if (config.hasDoh) {
            add("DoH")
        }
        if (config.hasApiV2Token) {
            add("API v2")
        }
    }
    return if (parts.isEmpty()) "直连（默认）" else parts.joinToString(" · ")
}

internal fun formatCacheSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format("%.2f MB", mb)
}
