package me.ghui.v2er.v3.core.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.model.DarkModeConfig
import me.ghui.v2er.v3.core.model.DarkModeMode
import me.ghui.v2er.v3.core.model.FontScale
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ProxyType
import me.ghui.v2er.v3.core.model.ThemeStyle
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.SiteSecretStore

class SettingsDataStore(
    private val dataStore: DataStore<Preferences>,
    private val secretStore: SiteSecretStore? = null,
) {
    private val secretRevision: Flow<Long> = secretStore?.revision ?: MutableStateFlow(0L)

    val settings: Flow<AppSettings> = combine(dataStore.data, secretRevision) { prefs, _ ->
        AppSettings(
            themeStyle = parseEnum(prefs[KEY_THEME_STYLE], ThemeStyle.DYNAMIC),
            darkModeConfig = readDarkModeConfig(prefs),
            fontScale = parseEnum(prefs[KEY_FONT_SCALE], FontScale.MEDIUM),
            longPressToThank = prefs[KEY_LONG_PRESS_TO_THANK] ?: false,
            autoCheckIn = prefs[KEY_AUTO_CHECK_IN] ?: false,
            reverseReplyOrder = prefs[KEY_REVERSE_REPLY_ORDER] ?: false,
            useBuiltInBrowser = prefs[KEY_USE_BUILT_IN_BROWSER] ?: false,
            scrollToCollapseTopBar = prefs[KEY_SCROLL_TO_COLLAPSE_TOP_BAR] ?: true,
            titleOverviewTwoLines = prefs[KEY_TITLE_OVERVIEW_TWO_LINES] ?: true,
            hideReplyButton = prefs[KEY_HIDE_REPLY_BUTTON] ?: false,
            highlightCommentCount = prefs[KEY_HIGHLIGHT_COMMENT_COUNT] ?: false,
            highlightOpReply = prefs[KEY_HIGHLIGHT_OP_REPLY] ?: false,
            disableListAnimation = prefs[KEY_DISABLE_LIST_ANIMATION] ?: false,
            imgurClientId = prefs[KEY_IMGUR_CLIENT_ID] ?: "",
            networkExitConfig = readNetworkExitConfig(prefs),
            defaultHomeTab = HomeTab.fromKey(prefs[KEY_DEFAULT_HOME_TAB]),
        )
    }.distinctUntilChanged()

    val darkModeConfig: Flow<DarkModeConfig> = dataStore.data
        .map(::readDarkModeConfig)
        .distinctUntilChanged()

    val networkExitConfig: Flow<NetworkExitConfig> = combine(dataStore.data, secretRevision) { prefs, _ ->
        readNetworkExitConfig(prefs)
    }.distinctUntilChanged()

    val lastSelectTab: Flow<HomeTab> = dataStore.data
        .map { prefs -> HomeTab.fromKey(prefs[KEY_LAST_SELECT_TAB]) }
        .distinctUntilChanged()

    val xnaSubTab: Flow<Int> = dataStore.data
        .map { prefs -> prefs[KEY_XNA_SUB_TAB] ?: 0 }
        .distinctUntilChanged()

    val starSubTab: Flow<Int> = dataStore.data
        .map { prefs -> prefs[KEY_STAR_SUB_TAB] ?: 0 }
        .distinctUntilChanged()

    val dynamicShortcutVersion: Flow<Int> = dataStore.data
        .map { prefs -> prefs[KEY_DYNAMIC_SHORTCUT_VERSION] ?: 0 }
        .distinctUntilChanged()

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

    suspend fun setLongPressToThank(enabled: Boolean) {
        dataStore.edit { it[KEY_LONG_PRESS_TO_THANK] = enabled }
    }

    suspend fun setAutoCheckIn(enabled: Boolean) {
        dataStore.edit { it[KEY_AUTO_CHECK_IN] = enabled }
    }

    suspend fun setReverseReplyOrder(enabled: Boolean) {
        dataStore.edit { it[KEY_REVERSE_REPLY_ORDER] = enabled }
    }

    suspend fun setUseBuiltInBrowser(enabled: Boolean) {
        dataStore.edit { it[KEY_USE_BUILT_IN_BROWSER] = enabled }
    }

    suspend fun setScrollToCollapseTopBar(enabled: Boolean) {
        dataStore.edit { it[KEY_SCROLL_TO_COLLAPSE_TOP_BAR] = enabled }
    }

    suspend fun setTitleOverviewTwoLines(enabled: Boolean) {
        dataStore.edit { it[KEY_TITLE_OVERVIEW_TWO_LINES] = enabled }
    }

    suspend fun setHideReplyButton(enabled: Boolean) {
        dataStore.edit { it[KEY_HIDE_REPLY_BUTTON] = enabled }
    }

    suspend fun setHighlightCommentCount(enabled: Boolean) {
        dataStore.edit { it[KEY_HIGHLIGHT_COMMENT_COUNT] = enabled }
    }

    suspend fun setHighlightOpReply(enabled: Boolean) {
        dataStore.edit { it[KEY_HIGHLIGHT_OP_REPLY] = enabled }
    }

    suspend fun setDisableListAnimation(enabled: Boolean) {
        dataStore.edit { it[KEY_DISABLE_LIST_ANIMATION] = enabled }
    }

    suspend fun setImgurClientId(clientId: String) {
        dataStore.edit { it[KEY_IMGUR_CLIENT_ID] = clientId.trim() }
    }

    suspend fun setDefaultHomeTab(tab: HomeTab) {
        dataStore.edit { it[KEY_DEFAULT_HOME_TAB] = tab.tabKey }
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
        val legacy = dataStore.data.first()[KEY_V2EX_API_V2_TOKEN]?.trim().orEmpty()
        val target = store ?: return legacy.ifEmpty { null }
        val existing = runCatching {
            target.getSecret(SiteId.V2EX, MultiSitePreferencesStore.SECRET_KEY_API_V2_TOKEN)
        }.getOrNull()?.trim().orEmpty()
        if (existing.isNotEmpty()) {
            if (legacy.isNotEmpty()) {
                runCatching { dataStore.edit { it.remove(KEY_V2EX_API_V2_TOKEN) } }
            }
            return existing
        }
        if (legacy.isEmpty()) return null
        runCatching {
            target.putSecret(SiteId.V2EX, MultiSitePreferencesStore.SECRET_KEY_API_V2_TOKEN, legacy)
            dataStore.edit { it.remove(KEY_V2EX_API_V2_TOKEN) }
        }
        return legacy
    }

    /** Removes the legacy plaintext Token key without touching anything else. */
    suspend fun clearLegacyApiV2Token() {
        dataStore.edit { it.remove(KEY_V2EX_API_V2_TOKEN) }
    }

    suspend fun setLastSelectTab(tab: HomeTab) {
        dataStore.edit { it[KEY_LAST_SELECT_TAB] = tab.tabKey }
    }

    suspend fun setXnaSubTab(index: Int) {
        dataStore.edit { it[KEY_XNA_SUB_TAB] = index.coerceAtLeast(0) }
    }

    suspend fun setStarSubTab(index: Int) {
        dataStore.edit { it[KEY_STAR_SUB_TAB] = index.coerceAtLeast(0) }
    }

    suspend fun setDynamicShortcutVersion(version: Int) {
        dataStore.edit { it[KEY_DYNAMIC_SHORTCUT_VERSION] = version }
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
        val KEY_LONG_PRESS_TO_THANK = booleanPreferencesKey("long_press_to_thank")
        val KEY_AUTO_CHECK_IN = booleanPreferencesKey("auto_check_in")
        val KEY_REVERSE_REPLY_ORDER = booleanPreferencesKey("reverse_reply_order")
        val KEY_USE_BUILT_IN_BROWSER = booleanPreferencesKey("use_built_in_browser")
        val KEY_SCROLL_TO_COLLAPSE_TOP_BAR = booleanPreferencesKey("scroll_to_collapse_top_bar")
        val KEY_TITLE_OVERVIEW_TWO_LINES = booleanPreferencesKey("title_overview_two_lines")
        val KEY_HIDE_REPLY_BUTTON = booleanPreferencesKey("hide_reply_button")
        val KEY_HIGHLIGHT_COMMENT_COUNT = booleanPreferencesKey("highlight_comment_count")
        val KEY_HIGHLIGHT_OP_REPLY = booleanPreferencesKey("highlight_op_reply")
        val KEY_DISABLE_LIST_ANIMATION = booleanPreferencesKey("disable_list_animation")
        val KEY_IMGUR_CLIENT_ID = stringPreferencesKey("imgur_client_id")
        val KEY_DEFAULT_HOME_TAB = stringPreferencesKey("default_home_tab")

        val KEY_PROXY_ENABLED = booleanPreferencesKey("proxy_enabled")
        val KEY_PROXY_TYPE = stringPreferencesKey("proxy_type")
        val KEY_PROXY_HOST = stringPreferencesKey("proxy_host")
        val KEY_PROXY_PORT = intPreferencesKey("proxy_port")
        val KEY_MIRROR_ORIGIN = stringPreferencesKey("mirror_origin")
        val KEY_DOH_URL = stringPreferencesKey("doh_url")
        val KEY_V2EX_API_V2_TOKEN = stringPreferencesKey("v2ex_api_v2_token")

        val KEY_LAST_SELECT_TAB = stringPreferencesKey("last_select_tab")
        val KEY_XNA_SUB_TAB = intPreferencesKey("xna_sub_tab")
        val KEY_STAR_SUB_TAB = intPreferencesKey("star_sub_tab")
        val KEY_DYNAMIC_SHORTCUT_VERSION = intPreferencesKey("dynamic_shortcut_version")
    }
}
