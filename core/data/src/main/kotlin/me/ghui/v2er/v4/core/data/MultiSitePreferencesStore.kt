package me.ghui.v2er.v4.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.model.suspendRunCatching
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.SiteSecretStore
import java.io.IOException

/**
 * DataStore-backed multi-site preferences. Every per-site key is namespaced with
 * `${siteId.value}:` so accounts and read history never leak across sites.
 *
 * When [secretStore] is provided, sensitive `apiV2Token` values are stored only in the encrypted
 * [SiteSecretStore] and never written in plaintext to DataStore.
 */
class MultiSitePreferencesStore(
    private val dataStore: DataStore<Preferences>,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    },
    private val secretStore: SiteSecretStore? = null,
) {

    private val safeData: Flow<Preferences> = dataStore.data.catch { throwable ->
        if (throwable is IOException) {
            emit(emptyPreferences())
        } else {
            throw throwable
        }
    }

    private val secretRevision: Flow<Long> = secretStore?.revision ?: MutableStateFlow(0L)

    val activeSiteId: Flow<SiteId> = safeData.map { prefs ->
        val raw = prefs[KEY_ACTIVE_SITE_ID]
        if (raw.isNullOrBlank()) {
            SiteId.V2EX
        } else {
            runCatching { SiteId(raw) }.getOrDefault(SiteId.V2EX)
        }
    }

    suspend fun setActiveSiteId(siteId: SiteId) {
        dataStore.edit { prefs ->
            prefs[KEY_ACTIVE_SITE_ID] = siteId.value
        }
    }

    fun observeAccount(siteId: SiteId): Flow<UserAccount?> = safeData.map { prefs ->
        val raw = prefs[accountKey(siteId)]
        if (raw.isNullOrBlank()) {
            null
        } else {
            runCatching { json.decodeFromString<UserAccount>(raw) }
                .getOrNull()
                ?.takeIf { it.siteId == siteId }
        }
    }

    suspend fun saveAccount(account: UserAccount) {
        val encoded = json.encodeToString(account)
        val key = accountKey(account.siteId)
        dataStore.edit { prefs ->
            prefs[key] = encoded
        }
    }

    suspend fun clearAccount(siteId: SiteId) {
        val key = accountKey(siteId)
        dataStore.edit { prefs ->
            prefs.remove(key)
        }
    }

    fun observeReadTopicIds(siteId: SiteId): Flow<Set<String>> = safeData.map { prefs ->
        decodeReadIds(prefs[readKey(siteId)]).toSet()
    }

    /**
     * Marks [topicId] as read for [siteId], moving it to the front and keeping the most recent
     * [MAX_READ_TOPICS] entries for that site only.
     */
    suspend fun markTopicRead(siteId: SiteId, topicId: String) {
        val normalized = topicId.trim()
        if (normalized.isEmpty()) return
        val key = readKey(siteId)
        dataStore.edit { prefs ->
            val current = decodeReadIds(prefs[key])
            val updated = buildList {
                add(normalized)
                for (id in current) {
                    if (id != normalized) add(id)
                }
            }.take(MAX_READ_TOPICS)
            prefs[key] = json.encodeToString(updated)
        }
    }

    suspend fun clearReadHistory(siteId: SiteId) {
        val key = readKey(siteId)
        dataStore.edit { prefs ->
            prefs.remove(key)
        }
    }

    fun observeSiteConfig(siteId: SiteId): Flow<SiteConfig> =
        combine(safeData, secretRevision) { prefs, _ ->
            resolveSiteConfig(siteId, prefs[siteConfigKey(siteId)])
        }.flowOn(Dispatchers.IO)

    fun observeAllSiteConfigs(siteIds: List<SiteId>): Flow<Map<SiteId, SiteConfig>> =
        combine(safeData, secretRevision) { prefs, _ ->
            val result = LinkedHashMap<SiteId, SiteConfig>(siteIds.size)
            for (siteId in siteIds) {
                result[siteId] = resolveSiteConfig(siteId, prefs[siteConfigKey(siteId)])
            }
            result
        }.flowOn(Dispatchers.IO)

    fun observeAllStoredSiteConfigs(): Flow<Map<SiteId, SiteConfig>> =
        combine(safeData, secretRevision) { prefs, _ ->
            val result = LinkedHashMap<SiteId, SiteConfig>()
            for ((key, value) in prefs.asMap()) {
                val name = key.name
                if (name.endsWith(SITE_CONFIG_SUFFIX) && value is String) {
                    val rawSiteId = name.removeSuffix(SITE_CONFIG_SUFFIX)
                    runCatching { SiteId(rawSiteId) }.getOrNull()?.let { id ->
                        result[id] = resolveSiteConfig(id, value)
                    }
                }
            }
            result
        }.flowOn(Dispatchers.IO)

    fun hasSavedSiteConfig(siteId: SiteId): Flow<Boolean> = safeData.map { prefs ->
        !prefs[siteConfigKey(siteId)].isNullOrBlank()
    }

    suspend fun updateSiteConfig(siteId: SiteId, config: SiteConfig) {
        val token = config.apiV2Token.trim()
        val normalized = config.copy(
            proxyHost = config.proxyHost.trim(),
            dohUrl = config.dohUrl.trim(),
            mirrorOrigin = config.mirrorOrigin.trim().trimEnd('/'),
            // 明文 Token 绝不写入 DataStore；仅在未注入 secretStore（旧测试/降级路径）时保留旧行为。
            apiV2Token = if (secretStore == null) token else "",
        )
        secretStore?.let { store ->
            if (token.isEmpty()) {
                store.removeSecret(siteId, SECRET_KEY_API_V2_TOKEN)
            } else {
                store.putSecret(siteId, SECRET_KEY_API_V2_TOKEN, token)
            }
        }
        val encoded = json.encodeToString(normalized)
        dataStore.edit { prefs ->
            prefs[siteConfigKey(siteId)] = encoded
        }
    }

    private suspend fun resolveSiteConfig(siteId: SiteId, raw: String?): SiteConfig {
        val decoded = decodeSiteConfig(raw)
        val store = secretStore ?: return decoded
        val secret = runCatching { store.getSecret(siteId, SECRET_KEY_API_V2_TOKEN) }
            .getOrNull()
            ?.trim()
            .orEmpty()
        if (secret.isNotEmpty()) {
            if (decoded.apiV2Token.isNotEmpty()) {
                clearLegacyPlaintextTokenCas(siteId)
            }
            return decoded.copy(apiV2Token = secret)
        }
        val legacyToken = decoded.apiV2Token.trim()
        if (legacyToken.isEmpty()) return decoded
        // 兼容历史版本写入 DataStore 的明文 Token：原子条件迁移至加密存储，再用事务内 CAS 清理明文，
        // 绝不覆盖并发 updateSiteConfig 写入的新配置或新 Token。
        suspendRunCatching {
            store.putSecretIfAbsent(siteId, SECRET_KEY_API_V2_TOKEN, legacyToken)
            clearLegacyPlaintextTokenCas(siteId)
        }
        val effectiveToken = runCatching { store.getSecret(siteId, SECRET_KEY_API_V2_TOKEN) }
            .getOrNull()
            ?.trim()
            .orEmpty()
            .ifEmpty { legacyToken }
        return decoded.copy(apiV2Token = effectiveToken)
    }

    private suspend fun clearLegacyPlaintextTokenCas(siteId: SiteId) {
        val key = siteConfigKey(siteId)
        suspendRunCatching {
            dataStore.edit { prefs ->
                val latestRaw = prefs[key] ?: return@edit
                val latest = decodeSiteConfig(latestRaw)
                if (latest.apiV2Token.isNotEmpty()) {
                    prefs[key] = json.encodeToString(latest.copy(apiV2Token = ""))
                }
            }
        }
    }

    fun observeBottomTabs(): Flow<List<HomeNavTab>> = safeData.map { prefs ->
        val raw = prefs[KEY_BOTTOM_TABS]
        if (raw.isNullOrBlank()) {
            HomeNavTab.DEFAULT_TABS
        } else {
            val decoded = runCatching { json.decodeFromString<List<HomeNavTab>>(raw) }
                .getOrNull()
                ?.takeIf { it.isNotEmpty() }
                ?: HomeNavTab.DEFAULT_TABS
            HomeNavTab.normalize(decoded)
        }
    }

    suspend fun setBottomTabs(tabs: List<HomeNavTab>) {
        val normalized = HomeNavTab.normalize(tabs)
        dataStore.edit { prefs ->
            prefs[KEY_BOTTOM_TABS] = json.encodeToString(normalized)
        }
    }

    fun observeStartupSitePolicy(): Flow<StartupSitePolicy> = safeData.map { prefs ->
        val raw = prefs[KEY_STARTUP_SITE_POLICY]
        if (raw.isNullOrBlank()) {
            StartupSitePolicy()
        } else {
            runCatching { json.decodeFromString<StartupSitePolicy>(raw) }
                .getOrDefault(StartupSitePolicy())
        }
    }

    suspend fun setStartupSitePolicy(policy: StartupSitePolicy) {
        dataStore.edit { prefs ->
            prefs[KEY_STARTUP_SITE_POLICY] = json.encodeToString(policy)
        }
    }

    private fun decodeSiteConfig(raw: String?): SiteConfig {
        if (raw.isNullOrBlank()) return SiteConfig()
        return runCatching { json.decodeFromString<SiteConfig>(raw) }.getOrDefault(SiteConfig())
    }

    private fun decodeReadIds(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
    }

    private fun accountKey(siteId: SiteId) = stringPreferencesKey("${siteId.value}:account")

    private fun readKey(siteId: SiteId) = stringPreferencesKey("${siteId.value}:read_topic_ids")

    private fun siteConfigKey(siteId: SiteId) = stringPreferencesKey("${siteId.value}$SITE_CONFIG_SUFFIX")

    companion object {
        const val MAX_READ_TOPICS = 500
        const val SECRET_KEY_API_V2_TOKEN = "apiV2Token"
        private const val SITE_CONFIG_SUFFIX = ":site_config"

        // Global (non site-scoped) keys.
        private val KEY_ACTIVE_SITE_ID = stringPreferencesKey("global:active_site_id")
        private val KEY_BOTTOM_TABS = stringPreferencesKey("global:bottom_tabs")
        private val KEY_STARTUP_SITE_POLICY = stringPreferencesKey("global:startup_site_policy")
    }
}
