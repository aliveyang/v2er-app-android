package me.ghui.v2er.v3.feature.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.SingletonImageLoader
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.model.FontScale
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ProxyType
import me.ghui.v2er.v3.core.model.ThemeStyle
import me.ghui.v2er.v3.core.model.suspendRunCatching
import me.ghui.v2er.v4.core.data.HomeNavTab
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.data.SiteConfig
import me.ghui.v2er.v4.core.data.SiteNetworkMode
import me.ghui.v2er.v4.core.data.StartupSiteMode
import me.ghui.v2er.v4.core.data.StartupSitePolicy
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheCoordinator
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.UserAccount
import java.io.File
import java.util.Locale
import javax.inject.Inject

data class SiteSettingsSummaryItem(
    val siteId: SiteId,
    val displayName: String,
    val enabled: Boolean,
    val account: UserAccount?,
    val config: SiteConfig,
) {
    val subtitle: String
        get() {
            if (!enabled) return "已隐藏"
            val parts = buildList {
                add(
                    account?.let { "已登录：${it.displayName.ifBlank { it.username }}" }
                        ?: "未登录",
                )
                val netLabel = when (config.networkMode) {
                    SiteNetworkMode.FOLLOW_GLOBAL -> "跟随全局网络"
                    SiteNetworkMode.CUSTOM -> {
                        if (config.hasCustomProxy || config.hasCustomDoh) "独立网络" else "独立直连"
                    }
                }
                add(netLabel)
                if (config.hasMirror) add("镜像源")
                if (config.hasApiV2Token) add("API v2")
            }
            return parts.joinToString(" · ")
        }
}

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val siteSummaries: List<SiteSettingsSummaryItem> = emptyList(),
    val bottomTabs: List<HomeNavTab> = HomeNavTab.DEFAULT_TABS,
    val startupSitePolicy: StartupSitePolicy = StartupSitePolicy(),
    val cacheSizeBytes: Long = 0L,
    val isClearingCache: Boolean = false,
) {
    val globalNetworkSummary: String
        get() = formatGlobalNetworkSummary(settings.networkExitConfig)

    val bottomTabsSummary: String
        get() = bottomTabs.joinToString(" / ") { it.label }

    val startupSiteSummary: String
        get() = when (startupSitePolicy.mode) {
            StartupSiteMode.LAST_ACTIVE -> "记住上次访问的站点"
            StartupSiteMode.FIXED -> {
                val fixedId = startupSitePolicy.resolveFixedSiteId()
                val name = siteSummaries.firstOrNull { it.siteId == fixedId }?.displayName ?: fixedId.value
                "默认打开 $name"
            }
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val cacheCoordinator: MultiSiteCacheCoordinator,
    private val siteRegistry: SiteRegistry,
    private val preferencesStore: MultiSitePreferencesStore,
) : ViewModel() {

    private val cacheSizeBytes = MutableStateFlow(0L)
    private val isClearingCache = MutableStateFlow(false)

    private val siteIds: List<SiteId> = siteRegistry.sites.map { it.descriptor.id }

    private val siteSummariesFlow: Flow<List<SiteSettingsSummaryItem>> = if (siteIds.isEmpty()) {
        MutableStateFlow(emptyList())
    } else {
        val accountFlows = siteIds.map { id -> preferencesStore.observeAccount(id) }
        combine(
            preferencesStore.observeAllSiteConfigs(siteIds),
            combine(accountFlows) { accounts -> accounts.toList() },
        ) { configs, accounts ->
            siteRegistry.sites.mapIndexed { index, site ->
                val id = site.descriptor.id
                SiteSettingsSummaryItem(
                    siteId = id,
                    displayName = site.descriptor.displayName,
                    enabled = configs[id]?.enabled ?: true,
                    account = accounts.getOrNull(index),
                    config = configs[id] ?: SiteConfig(),
                )
            }
        }
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.settings,
        siteSummariesFlow,
        preferencesStore.observeBottomTabs(),
        preferencesStore.observeStartupSitePolicy(),
        combine(cacheSizeBytes, isClearingCache) { size, clearing -> size to clearing },
    ) { settings, summaries, bottomTabs, startupPolicy, (cacheBytes, clearing) ->
        SettingsUiState(
            settings = settings,
            siteSummaries = summaries,
            bottomTabs = bottomTabs,
            startupSitePolicy = startupPolicy,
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

    fun clearGlobalCache(context: Context, onComplete: () -> Unit = {}) {
        if (isClearingCache.value) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            isClearingCache.value = true
            try {
                withContext(Dispatchers.IO) {
                    suspendRunCatching {
                        val loader = SingletonImageLoader.get(appContext)
                        loader.memoryCache?.clear()
                        loader.diskCache?.clear()
                    }
                    suspendRunCatching {
                        cacheCoordinator.feedCache.clear()
                        cacheCoordinator.topicCache.clear()
                        siteIds.forEach { id ->
                            cacheCoordinator.epochManager.advance(id)
                            cacheCoordinator.diskCache.clearSessionSnapshots(id)
                        }
                    }
                    suspendRunCatching {
                        File(appContext.cacheDir, "shared_images").deleteRecursively()
                    }
                }
                cacheSizeBytes.value = withContext(Dispatchers.IO) {
                    computeCacheBytes(appContext)
                }
                onComplete()
            } finally {
                isClearingCache.value = false
            }
        }
    }

    fun updateThemeStyle(style: ThemeStyle) {
        viewModelScope.launch { settingsRepository.updateThemeStyle(style) }
    }

    fun updateFontScale(scale: FontScale) {
        viewModelScope.launch { settingsRepository.updateFontScale(scale) }
    }

    fun updateUseBuiltInBrowser(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.updateUseBuiltInBrowser(enabled) }
    }

    fun updateBottomTabs(tabs: List<HomeNavTab>) {
        viewModelScope.launch { preferencesStore.setBottomTabs(tabs) }
    }

    fun updateStartupSitePolicy(policy: StartupSitePolicy) {
        viewModelScope.launch { preferencesStore.setStartupSitePolicy(policy) }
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
        val snapshotDir = File(context.cacheDir, me.ghui.v2er.v4.core.data.cache.MultiSiteDiskSnapshotCache.SNAPSHOT_DIR)
        if (snapshotDir.exists()) {
            total += snapshotDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }
        return total
    }
}

internal fun formatGlobalNetworkSummary(config: NetworkExitConfig): String {
    val parts = buildList {
        if (config.hasValidProxy) {
            val typeLabel = when (config.proxyType) {
                ProxyType.HTTP -> "HTTP"
                ProxyType.SOCKS5 -> "SOCKS5"
            }
            add("代理($typeLabel)")
        }
        if (config.hasDoh) {
            add("DoH")
        }
    }
    return if (parts.isEmpty()) "直连（默认）" else parts.joinToString(" · ")
}

internal fun formatCacheSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format(Locale.US, "%.2f MB", mb)
}
