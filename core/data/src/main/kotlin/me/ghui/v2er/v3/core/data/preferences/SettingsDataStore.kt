package me.ghui.v2er.v3.core.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import java.io.IOException
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.model.DarkModeConfig
import me.ghui.v2er.v3.core.model.DarkModeMode
import me.ghui.v2er.v3.core.model.FontScale
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ProxyType
import me.ghui.v2er.v3.core.model.ThemeStyle
import me.ghui.v2er.v3.core.model.suspendRunCatching
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.SiteSecretStore

class SettingsDataStore(
    private val dataStore: DataStore<Preferences>,
    private val secretStore: SiteSecretStore? = null,
) {
    private val secretRevision: Flow<Long> = secretStore?.revision ?: MutableStateFlow(0L)

    private val safeData: Flow<Preferences> = dataStore.data.catch { error ->
        if (error is IOException) {
            emit(emptyPreferences())
        } else {
            throw error
        }
    }

    val settings: Flow<AppSettings> = combine(safeData, secretRevision) { prefs, _ ->
        AppSettings(
            themeStyle = parseEnum(prefs[KEY_THEME_STYLE], ThemeStyle.DYNAMIC),
            darkModeConfig = readDarkModeConfig(prefs),
            fontScale = parseEnum(prefs[KEY_FONT_SCALE], FontScale.MEDIUM),
            useBuiltInBrowser = prefs[KEY_USE_BUILT_IN_BROWSER] ?: false,
            networkExitConfig = readNetworkExitConfig(prefs),
        )
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    val networkExitConfig: Flow<NetworkExitConfig> = combine(safeData, secretRevision) { prefs, _ ->
        readNetworkExitConfig(prefs)
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    suspend fun setThemeStyle(style: ThemeStyle) {
        dataStore.edit { it[KEY_THEME_STYLE] = style.name }
    }

    suspend fun setDarkModeConfig(config: DarkModeConfig) {
        dataStore.edit { prefs ->
            prefs[KEY_DARK_MODE_MODE] = config.mode.name
            prefs[KEY_DARK_MODE_DAY_START] = config.dayStartTime
            prefs[KEY_DARK_MODE_NIGHT_START] = config.nightStartTime
        }
    }

    suspend fun setFontScale(scale: FontScale) {
        dataStore.edit { it[KEY_FONT_SCALE] = scale.name }
    }

    suspend fun setUseBuiltInBrowser(enabled: Boolean) {
        dataStore.edit { it[KEY_USE_BUILT_IN_BROWSER] = enabled }
    }

    suspend fun setNetworkExitConfig(config: NetworkExitConfig) {
        val token = config.v2exApiV2Token.trim()
        secretStore?.let { store ->
            if (token.isEmpty()) {
                store.removeSecret(SiteId.V2EX, MultiSitePreferencesStore.SECRET_KEY_API_V2_TOKEN)
            } else {
                store.putSecret(SiteId.V2EX, MultiSitePreferencesStore.SECRET_KEY_API_V2_TOKEN, token)
            }
        }
        dataStore.edit { prefs ->
            prefs[KEY_PROXY_ENABLED] = config.proxyEnabled
            prefs[KEY_PROXY_TYPE] = config.proxyType.name
            prefs[KEY_PROXY_HOST] = config.proxyHost.trim()
            prefs[KEY_PROXY_PORT] = config.proxyPort
            prefs[KEY_MIRROR_ORIGIN] = config.mirrorOrigin.trim()
            prefs[KEY_DOH_URL] = config.dohUrl.trim()
            // 注入加密存储后绝不将 Token 明文写入 DataStore。
            prefs[KEY_V2EX_API_V2_TOKEN] = if (secretStore == null) token else ""
        }
    }

    /**
     * One-time migration of the legacy plaintext `v2ex_api_v2_token` key into [secretStore]
     * (or the supplied [store]). Returns the resolved token. When migration fails (for example the
     * Keystore is temporarily unavailable) the legacy key is preserved so no secret is lost.
     */
    suspend fun migrateLegacyApiV2Token(
        store: SiteSecretStore? = secretStore,
    ): String? {
        val legacy = safeData.first()[KEY_V2EX_API_V2_TOKEN]?.trim().orEmpty()
        val target = store ?: return legacy.ifEmpty { null }
        val existing = runCatching {
            target.getSecret(SiteId.V2EX, MultiSitePreferencesStore.SECRET_KEY_API_V2_TOKEN)
        }.getOrNull()?.trim().orEmpty()
        if (existing.isNotEmpty()) {
            if (legacy.isNotEmpty()) {
                suspendRunCatching { dataStore.edit { it.remove(KEY_V2EX_API_V2_TOKEN) } }
            }
            return existing
        }
        if (legacy.isEmpty()) return null
        suspendRunCatching {
            target.putSecretIfAbsent(SiteId.V2EX, MultiSitePreferencesStore.SECRET_KEY_API_V2_TOKEN, legacy)
            dataStore.edit { it.remove(KEY_V2EX_API_V2_TOKEN) }
        }
        return legacy
    }

    /** Removes the legacy plaintext Token key without touching anything else. */
    suspend fun clearLegacyApiV2Token() {
        dataStore.edit { it.remove(KEY_V2EX_API_V2_TOKEN) }
    }

    private fun readDarkModeConfig(prefs: Preferences): DarkModeConfig = DarkModeConfig(
        mode = parseEnum(prefs[KEY_DARK_MODE_MODE], DarkModeMode.FOLLOW_SYSTEM),
        dayStartTime = prefs[KEY_DARK_MODE_DAY_START] ?: "07:00",
        nightStartTime = prefs[KEY_DARK_MODE_NIGHT_START] ?: "19:00",
    )

    private fun readNetworkExitConfig(prefs: Preferences): NetworkExitConfig {
        val legacyToken = prefs[KEY_V2EX_API_V2_TOKEN]?.trim().orEmpty()
        val secretToken = secretStore?.let { store ->
            runCatching {
                store.getSecret(SiteId.V2EX, MultiSitePreferencesStore.SECRET_KEY_API_V2_TOKEN)
            }.getOrNull()?.trim().orEmpty()
        }.orEmpty()
        return NetworkExitConfig(
            proxyEnabled = prefs[KEY_PROXY_ENABLED] ?: false,
            proxyType = parseEnum(prefs[KEY_PROXY_TYPE], ProxyType.HTTP),
            proxyHost = prefs[KEY_PROXY_HOST] ?: "",
            proxyPort = prefs[KEY_PROXY_PORT] ?: 0,
            mirrorOrigin = prefs[KEY_MIRROR_ORIGIN] ?: "",
            dohUrl = prefs[KEY_DOH_URL] ?: "",
            v2exApiV2Token = secretToken.ifEmpty { legacyToken },
        )
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, default: T): T {
        if (raw.isNullOrBlank()) return default
        return runCatching { enumValueOf<T>(raw) }.getOrDefault(default)
    }

    private companion object {
        val KEY_THEME_STYLE = stringPreferencesKey("theme_style")
        val KEY_DARK_MODE_MODE = stringPreferencesKey("dark_mode_mode")
        val KEY_DARK_MODE_DAY_START = stringPreferencesKey("dark_mode_day_start")
        val KEY_DARK_MODE_NIGHT_START = stringPreferencesKey("dark_mode_night_start")
        val KEY_FONT_SCALE = stringPreferencesKey("font_scale")
        val KEY_USE_BUILT_IN_BROWSER = booleanPreferencesKey("use_built_in_browser")

        val KEY_PROXY_ENABLED = booleanPreferencesKey("proxy_enabled")
        val KEY_PROXY_TYPE = stringPreferencesKey("proxy_type")
        val KEY_PROXY_HOST = stringPreferencesKey("proxy_host")
        val KEY_PROXY_PORT = intPreferencesKey("proxy_port")
        val KEY_MIRROR_ORIGIN = stringPreferencesKey("mirror_origin")
        val KEY_DOH_URL = stringPreferencesKey("doh_url")
        val KEY_V2EX_API_V2_TOKEN = stringPreferencesKey("v2ex_api_v2_token")
    }
}
