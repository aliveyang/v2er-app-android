package me.ghui.v2er.v4.core.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.preferences.SettingsDataStore
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v4.core.forum.SiteCapabilities
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteNetworkConfigProvider
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Thread-safe synchronous [SiteNetworkConfigProvider] backed by an in-memory snapshot of:
 * - Global default network config ([SettingsDataStore.networkExitConfig])
 * - Per-site configs ([MultiSitePreferencesStore.observeAllStoredSiteConfigs])
 *
 * Intentionally does NOT depend on `SiteRegistry` to avoid a Hilt dependency cycle with
 * `SiteHttpClientFactory` -> `ForumSite` -> `SiteRegistry`.
 */
@Singleton
class SiteNetworkConfigSnapshotProvider @Inject constructor(
    settingsDataStore: SettingsDataStore,
    preferencesStore: MultiSitePreferencesStore,
    private val siteCookieStore: SiteCookieStore,
) : SiteNetworkConfigProvider {

    private val globalSnapshot = AtomicReference(NetworkExitConfig())
    private val siteSnapshots = ConcurrentHashMap<String, SiteConfig>()
    private val savedSiteKeys = ConcurrentHashMap.newKeySet<String>()
    private val hydrated = AtomicBoolean(false)
    private val hydrationLatch = CountDownLatch(1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        scope.launch {
            try {
                combine(
                    settingsDataStore.networkExitConfig,
                    preferencesStore.observeAllStoredSiteConfigs(),
                ) { global, storedSites ->
                    global to storedSites
                }.collectLatest { (global, storedSites) ->
                    globalSnapshot.set(global)
                    val activeKeys = storedSites.keys.mapTo(HashSet()) { it.value }
                    siteSnapshots.keys.retainAll(activeKeys)
                    savedSiteKeys.retainAll(activeKeys)
                    storedSites.forEach { (siteId, config) ->
                        siteSnapshots[siteId.value] = config
                        savedSiteKeys.add(siteId.value)
                    }
                    syncV2exMirrorHost()
                    markHydrated()
                }
            } finally {
                markHydrated()
            }
        }
    }

    override fun globalConfig(): NetworkExitConfig {
        if (!hydrated.get()) {
            runCatching { hydrationLatch.await(2L, TimeUnit.SECONDS) }
        }
        return globalSnapshot.get()
    }

    override fun effectiveConfigFor(siteId: SiteId): NetworkExitConfig {
        if (!hydrated.get()) {
            runCatching { hydrationLatch.await(2L, TimeUnit.SECONDS) }
        }
        val global = globalSnapshot.get()
        val capabilities = defaultCapabilitiesFor(siteId)
        val rawSiteConfig = siteSnapshots[siteId.value] ?: SiteConfig()
        val migratedConfig = applyLegacyMigration(siteId, rawSiteConfig, global, capabilities)
        return migratedConfig.toEffectiveNetworkConfig(global, capabilities)
    }

    fun updateGlobalSnapshot(globalConfig: NetworkExitConfig) {
        globalSnapshot.set(globalConfig)
        syncV2exMirrorHost()
        markHydrated()
    }

    fun updateSiteSnapshot(siteId: SiteId, siteConfig: SiteConfig) {
        siteSnapshots[siteId.value] = siteConfig
        savedSiteKeys.add(siteId.value)
        if (siteId == SiteId.V2EX) {
            syncV2exMirrorHost()
        }
        markHydrated()
    }

    private fun syncV2exMirrorHost() {
        val global = globalSnapshot.get()
        val capabilities = defaultCapabilitiesFor(SiteId.V2EX)
        val rawSiteConfig = siteSnapshots[SiteId.V2EX.value] ?: SiteConfig()
        val migrated = applyLegacyMigration(SiteId.V2EX, rawSiteConfig, global, capabilities)
        val mirror = migrated.toEffectiveNetworkConfig(global, capabilities).mirrorOrigin
        siteCookieStore.setSiteMirrorHost(SiteId.V2EX, mirror.takeIf { it.isNotBlank() })
    }

    private fun defaultCapabilitiesFor(siteId: SiteId): SiteCapabilities =
        if (siteId == SiteId.V2EX) {
            SiteCapabilities(supportsMirrorOrigin = true, supportsApiV2Token = true)
        } else {
            SiteCapabilities(supportsMirrorOrigin = false, supportsApiV2Token = false)
        }

    private fun applyLegacyMigration(
        siteId: SiteId,
        siteConfig: SiteConfig,
        global: NetworkExitConfig,
        capabilities: SiteCapabilities,
    ): SiteConfig {
        if (siteId != SiteId.V2EX || siteId.value in savedSiteKeys) return siteConfig
        if (!capabilities.supportsMirrorOrigin && !capabilities.supportsApiV2Token) return siteConfig
        val legacyMirror = if (siteConfig.mirrorOrigin.isBlank()) global.mirrorOrigin.trim() else siteConfig.mirrorOrigin
        val legacyToken = if (siteConfig.apiV2Token.isBlank()) global.v2exApiV2Token.trim() else siteConfig.apiV2Token
        return siteConfig.copy(
            mirrorOrigin = legacyMirror,
            apiV2Token = legacyToken,
        )
    }

    private fun markHydrated() {
        if (hydrated.compareAndSet(false, true)) {
            hydrationLatch.countDown()
        }
    }
}
