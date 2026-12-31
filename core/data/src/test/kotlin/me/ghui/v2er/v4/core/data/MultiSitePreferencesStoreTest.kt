package me.ghui.v2er.v4.core.data

import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.data.preferences.InMemoryPreferencesDataStore
import me.ghui.v2er.v3.core.data.preferences.SettingsDataStore
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ProxyType
import me.ghui.v2er.v4.core.forum.ActionFeedback
import me.ghui.v2er.v4.core.forum.AuthSource
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.BoardSource
import me.ghui.v2er.v4.core.forum.FeedSource
import me.ghui.v2er.v4.core.forum.FeedTab
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.InMemorySiteRegistry
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.PagedResult
import me.ghui.v2er.v4.core.forum.PostItem
import me.ghui.v2er.v4.core.forum.ReplyDraft
import me.ghui.v2er.v4.core.forum.SiteCapabilities
import me.ghui.v2er.v4.core.forum.SiteDescriptor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import me.ghui.v2er.v4.core.forum.TopicSource
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.EncryptedStorageUnavailableException
import me.ghui.v2er.v4.core.network.InMemorySiteCookiePersistence
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteSecretStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.Base64

@OptIn(ExperimentalCoroutinesApi::class)
class MultiSitePreferencesStoreTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun createStore(): MultiSitePreferencesStore =
        MultiSitePreferencesStore(InMemoryPreferencesDataStore(), json)

    @Test
    fun activeSiteId_defaultsToV2ex_andPersistsSwitch() = runTest {
        val store = createStore()
        assertEquals(SiteId.V2EX, store.activeSiteId.first())

        store.setActiveSiteId(SiteId.LINUX_DO)
        assertEquals(SiteId.LINUX_DO, store.activeSiteId.first())

        store.setActiveSiteId(SiteId.V2EX)
        assertEquals(SiteId.V2EX, store.activeSiteId.first())
    }

    @Test
    fun account_isIsolatedPerSite_andClearingOneSiteKeepsOther() = runTest {
        val store = createStore()
        val v2exAccount = UserAccount(
            siteId = SiteId.V2EX,
            userId = "v2ex-1",
            username = "alice",
            displayName = "Alice",
        )
        val linuxAccount = UserAccount(
            siteId = SiteId.LINUX_DO,
            userId = "linux-2",
            username = "bob",
            displayName = "Bob",
        )

        store.saveAccount(v2exAccount)
        store.saveAccount(linuxAccount)

        assertEquals(v2exAccount, store.observeAccount(SiteId.V2EX).first())
        assertEquals(linuxAccount, store.observeAccount(SiteId.LINUX_DO).first())

        store.clearAccount(SiteId.V2EX)
        assertNull(store.observeAccount(SiteId.V2EX).first())
        assertEquals(linuxAccount, store.observeAccount(SiteId.LINUX_DO).first())
    }

    @Test
    fun readTopicIds_areIsolatedPerSite_andClearOnlyTargetSite() = runTest {
        val store = createStore()

        store.markTopicRead(SiteId.V2EX, "t1")
        store.markTopicRead(SiteId.V2EX, "t2")
        store.markTopicRead(SiteId.LINUX_DO, "l1")

        assertEquals(setOf("t1", "t2"), store.observeReadTopicIds(SiteId.V2EX).first())
        assertEquals(setOf("l1"), store.observeReadTopicIds(SiteId.LINUX_DO).first())

        store.markTopicRead(SiteId.LINUX_DO, "l2")
        assertEquals(setOf("l1", "l2"), store.observeReadTopicIds(SiteId.LINUX_DO).first())
        assertEquals(setOf("t1", "t2"), store.observeReadTopicIds(SiteId.V2EX).first())

        store.clearReadHistory(SiteId.V2EX)
        assertEquals(emptySet<String>(), store.observeReadTopicIds(SiteId.V2EX).first())
        assertEquals(setOf("l1", "l2"), store.observeReadTopicIds(SiteId.LINUX_DO).first())
    }

    @Test
    fun readTopicIds_capsAt500MostRecentPerSite() = runTest {
        val store = createStore()

        for (i in 1..510) {
            store.markTopicRead(SiteId.V2EX, "topic_$i")
        }

        val ids = store.observeReadTopicIds(SiteId.V2EX).first()
        assertEquals(MultiSitePreferencesStore.MAX_READ_TOPICS, ids.size)
        assertTrue("topic_510" in ids)
        assertTrue("topic_11" in ids)
        assertFalse("topic_1" in ids)
        assertFalse("topic_10" in ids)
    }

    @Test
    fun refreshAccount_clearsAccountWhenServerReturnsNull_andRetainsOnException() = runTest {
        val store = createStore()
        val site = AccountFakeSite(SiteId.V2EX)
        val coordinator = SiteSessionCoordinator(
            siteRegistry = InMemorySiteRegistry(listOf(site)),
            preferencesStore = store,
            cookieStore = SiteCookieStore(InMemorySiteCookiePersistence()),
        )
        val account = UserAccount(
            siteId = SiteId.V2EX,
            userId = "v2ex-1",
            username = "alice",
            displayName = "Alice",
        )
        store.saveAccount(account)

        site.accountProvider = { null }
        assertNull(coordinator.refreshAccount(SiteId.V2EX))
        assertNull(store.observeAccount(SiteId.V2EX).first())

        store.saveAccount(account)
        site.accountProvider = { throw IllegalStateException("network down") }
        assertNull(coordinator.refreshAccount(SiteId.V2EX))
        assertEquals(account, store.observeAccount(SiteId.V2EX).first())
    }

    @Test
    fun siteConfig_isIsolatedPerSite_andEnforcesCapabilityScoping() = runTest {
        val store = createStore()
        val v2exConfig = SiteConfig(
            enabled = true,
            networkMode = SiteNetworkMode.CUSTOM,
            proxyEnabled = true,
            proxyType = ProxyType.SOCKS5,
            proxyHost = "127.0.0.1",
            proxyPort = 1080,
            dohUrl = "https://dns.example/dns-query",
            mirrorOrigin = "https://mirror.example.com/",
            apiV2Token = "secret-token",
        )
        store.updateSiteConfig(SiteId.V2EX, v2exConfig)

        val savedV2ex = store.observeSiteConfig(SiteId.V2EX).first()
        val savedLinuxDo = store.observeSiteConfig(SiteId.LINUX_DO).first()

        assertEquals("https://mirror.example.com", savedV2ex.mirrorOrigin)
        assertEquals("secret-token", savedV2ex.apiV2Token)
        assertEquals(SiteNetworkMode.FOLLOW_GLOBAL, savedLinuxDo.networkMode)
        assertFalse(savedLinuxDo.proxyEnabled)

        val globalConfig = NetworkExitConfig(
            proxyEnabled = true,
            proxyType = ProxyType.HTTP,
            proxyHost = "127.0.0.1",
            proxyPort = 7890,
            dohUrl = "https://global.dns/dns-query",
        )
        val effectiveV2ex = savedV2ex.toEffectiveNetworkConfig(
            globalConfig = globalConfig,
            capabilities = SiteCapabilities(supportsMirrorOrigin = true, supportsApiV2Token = true),
        )
        assertEquals(ProxyType.SOCKS5, effectiveV2ex.proxyType)
        assertEquals(1080, effectiveV2ex.proxyPort)
        assertEquals("https://mirror.example.com", effectiveV2ex.mirrorOrigin)
        assertEquals("secret-token", effectiveV2ex.v2exApiV2Token)

        val effectiveLinuxDo = savedLinuxDo.copy(
            mirrorOrigin = "https://should-be-stripped.example",
            apiV2Token = "should-be-stripped",
        ).toEffectiveNetworkConfig(
            globalConfig = globalConfig,
            capabilities = SiteCapabilities(supportsMirrorOrigin = false, supportsApiV2Token = false),
        )
        assertEquals(ProxyType.HTTP, effectiveLinuxDo.proxyType)
        assertEquals(7890, effectiveLinuxDo.proxyPort)
        assertEquals("", effectiveLinuxDo.mirrorOrigin)
        assertEquals("", effectiveLinuxDo.v2exApiV2Token)
    }

    @Test
    fun siteConfig_withSecretStore_neverWritesPlaintextToken_andFailsClosedWhenEncryptionUnavailable() =
        runTest {
            val dataStore = InMemoryPreferencesDataStore()
            val secretStore = SiteSecretStore(UnavailableCryptoSharedPreferences())
            val store = MultiSitePreferencesStore(dataStore, json, secretStore)
            val configKeyName = "${SiteId.V2EX.value}:site_config"

            // Empty token needs no crypto and stays empty in DataStore.
            store.updateSiteConfig(SiteId.V2EX, SiteConfig(apiV2Token = ""))
            val rawEmpty = dataStore.data.first().asMap()
                .entries.first { it.key.name == configKeyName }.value as String
            assertTrue(rawEmpty.contains("\"apiV2Token\":\"\""))

            // Non-empty token fails closed when encryption is unavailable; no plaintext is written.
            val error = runCatching {
                store.updateSiteConfig(SiteId.V2EX, SiteConfig(apiV2Token = "top-secret-token"))
            }.exceptionOrNull()
            assertTrue(error is EncryptedStorageUnavailableException)
            val rawAfter = dataStore.data.first().asMap()
                .entries.first { it.key.name == configKeyName }.value as String
            assertFalse(rawAfter.contains("top-secret-token"))
            assertEquals("", store.observeSiteConfig(SiteId.V2EX).first().apiV2Token)
        }

    @Test
    fun siteConfig_legacyPlaintextToken_isReturnedAndPreservedWhenMigrationFails() = runTest {
        val legacyConfig = SiteConfig(
            mirrorOrigin = "https://mirror.example.com",
            apiV2Token = "legacy-token",
        )
        val dataStore = InMemoryPreferencesDataStore(
            preferencesOf(
                stringPreferencesKey("${SiteId.V2EX.value}:site_config") to
                    json.encodeToString(legacyConfig),
            ),
        )
        val store = MultiSitePreferencesStore(
            dataStore,
            json,
            SiteSecretStore(UnavailableCryptoSharedPreferences()),
        )

        assertEquals("legacy-token", store.observeSiteConfig(SiteId.V2EX).first().apiV2Token)
        assertEquals(
            "legacy-token",
            store.observeAllSiteConfigs(listOf(SiteId.V2EX)).first()[SiteId.V2EX]?.apiV2Token,
        )
        assertEquals(
            "legacy-token",
            store.observeAllStoredSiteConfigs().first()[SiteId.V2EX]?.apiV2Token,
        )

        val raw = dataStore.data.first().asMap()
            .entries.first { it.key.name == "${SiteId.V2EX.value}:site_config" }.value as String
        assertTrue("migration failure must keep legacy token", raw.contains("legacy-token"))
    }

    @Test
    fun bottomTabs_defaultsToFirstFour_andAlwaysPreservesFeed() = runTest {
        val store = createStore()
        assertEquals(
            listOf(HomeNavTab.FEED, HomeNavTab.BOARDS, HomeNavTab.NOTIFICATIONS, HomeNavTab.BOOKMARKS),
            store.observeBottomTabs().first(),
        )

        store.setBottomTabs(listOf(HomeNavTab.PROFILE, HomeNavTab.BOOKMARKS))
        assertEquals(
            listOf(HomeNavTab.FEED, HomeNavTab.BOOKMARKS, HomeNavTab.PROFILE),
            store.observeBottomTabs().first(),
        )
    }

    @Test
    fun startupSitePolicy_persistsFixedSite() = runTest {
        val store = createStore()
        assertEquals(StartupSiteMode.LAST_ACTIVE, store.observeStartupSitePolicy().first().mode)

        store.setStartupSitePolicy(
            StartupSitePolicy(mode = StartupSiteMode.FIXED, fixedSiteId = SiteId.LINUX_DO.value),
        )
        val loaded = store.observeStartupSitePolicy().first()
        assertEquals(StartupSiteMode.FIXED, loaded.mode)
        assertEquals(SiteId.LINUX_DO, loaded.resolveFixedSiteId())
    }

    @Test
    fun siteConfig_tokenOnlyChange_reemitsObservedSiteConfigFlow() = runBlocking {
        val dataStore = ContentDeduplicatingPreferencesDataStore()
        val secretStore = workingSiteSecretStore(FakeSharedPreferences())
        val store = MultiSitePreferencesStore(dataStore, json, secretStore)
        store.updateSiteConfig(SiteId.V2EX, SiteConfig(apiV2Token = "token-1"))

        val configs = java.util.concurrent.CopyOnWriteArrayList<SiteConfig>()
        val job = launch(Dispatchers.Default) {
            store.observeSiteConfig(SiteId.V2EX)
                .take(2)
                .toList(configs)
        }
        awaitCondition { configs.isNotEmpty() }
        assertEquals(listOf("token-1"), configs.map { it.apiV2Token })

        // DataStore content is byte-identical (token lives in the secret store); the config flow must
        // still re-emit the updated secret.
        store.updateSiteConfig(SiteId.V2EX, SiteConfig(apiV2Token = "token-2"))
        awaitCondition { configs.size >= 2 }
        job.join()

        assertEquals(listOf("token-1", "token-2"), configs.take(2).map { it.apiV2Token })
    }

    @Test
    fun siteConfig_externalSecretStoreMutation_reemitsObservedConfig() = runBlocking {
        val dataStore = InMemoryPreferencesDataStore()
        val secretStore = workingSiteSecretStore(FakeSharedPreferences())
        val store = MultiSitePreferencesStore(dataStore, json, secretStore)

        val configs = java.util.concurrent.CopyOnWriteArrayList<SiteConfig>()
        val job = launch(Dispatchers.Default) {
            store.observeSiteConfig(SiteId.V2EX)
                .take(2)
                .toList(configs)
        }
        awaitCondition { configs.isNotEmpty() }
        assertEquals("", configs.first().apiV2Token)

        secretStore.putSecret(
            SiteId.V2EX,
            MultiSitePreferencesStore.SECRET_KEY_API_V2_TOKEN,
            "external-token",
        )
        awaitCondition { configs.size >= 2 }
        job.join()

        assertEquals(
            listOf("", "external-token"),
            configs.take(2).map { it.apiV2Token },
        )
    }

    @Test
    fun settingsDataStore_externalSecretStoreMutation_reemitsNetworkExitConfig() = runBlocking {
        val dataStore = InMemoryPreferencesDataStore()
        val secretStore = workingSiteSecretStore(FakeSharedPreferences())
        val settings = SettingsDataStore(dataStore, secretStore)

        val configs = java.util.concurrent.CopyOnWriteArrayList<NetworkExitConfig>()
        val job = launch(Dispatchers.Default) {
            settings.networkExitConfig
                .take(2)
                .toList(configs)
        }
        awaitCondition { configs.isNotEmpty() }
        assertEquals("", configs.first().v2exApiV2Token)

        secretStore.putSecret(
            SiteId.V2EX,
            MultiSitePreferencesStore.SECRET_KEY_API_V2_TOKEN,
            "external-token",
        )
        awaitCondition { configs.size >= 2 }
        job.join()

        assertEquals(
            listOf("", "external-token"),
            configs.take(2).map { it.v2exApiV2Token },
        )
    }

    private suspend fun awaitCondition(
        timeoutMs: Long = 5_000L,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (!condition()) {
            if (System.nanoTime() > deadline) error("Timed out waiting for condition")
            delay(5L)
        }
    }

    @Test
    fun siteConfig_plaintextEqualToSecret_isClearedFromDataStore() = runTest {
        val secretStore = workingSiteSecretStore(FakeSharedPreferences())
        secretStore.putSecret(SiteId.V2EX, MultiSitePreferencesStore.SECRET_KEY_API_V2_TOKEN, "same-token")
        val legacyConfig = SiteConfig(apiV2Token = "same-token")
        val dataStore = InMemoryPreferencesDataStore(
            preferencesOf(
                stringPreferencesKey("${SiteId.V2EX.value}:site_config") to
                    json.encodeToString(legacyConfig),
            ),
        )
        val store = MultiSitePreferencesStore(dataStore, json, secretStore)

        assertEquals(
            "same-token",
            store.observeSiteConfig(SiteId.V2EX).first().apiV2Token,
        )

        val raw = dataStore.data.first().asMap()
            .entries.first { it.key.name == "${SiteId.V2EX.value}:site_config" }.value as String
        assertFalse("legacy plaintext equal to stored secret must be cleared", raw.contains("same-token"))
    }

    private class ContentDeduplicatingPreferencesDataStore : DataStore<Preferences> {
        private val delegate = InMemoryPreferencesDataStore()
        private val state = MutableStateFlow<Preferences>(emptyPreferences())

        override val data: Flow<Preferences> = state

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences,
        ): Preferences {
            val updated = delegate.updateData(transform)
            if (state.value.asMap() != updated.asMap()) {
                state.value = updated
            }
            return updated
        }
    }

    private fun workingSiteSecretStore(preferences: SharedPreferences): SiteSecretStore {
        val cipherInterface = Class.forName("me.ghui.v2er.v4.core.network.SiteCookieCipher")
        val cipher = Proxy.newProxyInstance(
            cipherInterface.classLoader,
            arrayOf(cipherInterface),
        ) { _, method, args ->
            when (method.name) {
                "encrypt" -> Base64.getEncoder()
                    .encodeToString((args[0] as String).toByteArray(Charsets.UTF_8))
                "decrypt" -> String(
                    Base64.getDecoder().decode(args[0] as String),
                    Charsets.UTF_8,
                )
                "rotateKey" -> null
                else -> throw UnsupportedOperationException("Unexpected cipher call: ${method.name}")
            }
        }
        val constructor = SiteSecretStore::class.java.declaredConstructors
            .single { it.parameterCount == 3 }
        constructor.isAccessible = true
        val clock: () -> Long = { System.currentTimeMillis() }
        return constructor.newInstance(preferences, cipher, clock) as SiteSecretStore
    }

    private class FakeSharedPreferences : SharedPreferences {
        private val values = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)

        override fun getString(key: String, defValue: String?): String? =
            values[key] as? String ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            (values[key] as? Set<String>)?.toMutableSet() ?: defValues

        override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue

        override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue

        override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue

        override fun getBoolean(key: String, defValue: Boolean): Boolean =
            values[key] as? Boolean ?: defValue

        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()

            override fun putString(key: String, value: String?): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putStringSet(
                key: String,
                values: MutableSet<String>?,
            ): SharedPreferences.Editor {
                pending[key] = values?.toSet()
                return this
            }

            override fun putInt(key: String, value: Int): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putLong(key: String, value: Long): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putFloat(key: String, value: Float): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun remove(key: String): SharedPreferences.Editor {
                removals.add(key)
                pending.remove(key)
                return this
            }

            override fun clear(): SharedPreferences.Editor {
                removals.addAll(values.keys)
                pending.clear()
                return this
            }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                removals.forEach { values.remove(it) }
                for ((key, value) in pending) {
                    if (value == null) values.remove(key) else values[key] = value
                }
            }
        }

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
    }

    private class UnavailableCryptoSharedPreferences : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = LinkedHashMap<String, Any?>()

        override fun getString(key: String, defValue: String?): String? = defValue

        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            defValues

        override fun getInt(key: String, defValue: Int): Int = defValue

        override fun getLong(key: String, defValue: Long): Long = defValue

        override fun getFloat(key: String, defValue: Float): Float = defValue

        override fun getBoolean(key: String, defValue: Boolean): Boolean = defValue

        override fun contains(key: String): Boolean = false

        override fun edit(): SharedPreferences.Editor = error("edit should not be called")

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
    }

    private class AccountFakeSite(siteId: SiteId) : ForumSite {
        var accountProvider: suspend () -> UserAccount? = { null }

        override val descriptor: SiteDescriptor = SiteDescriptor(
            id = siteId,
            displayName = "Fake",
            baseUrl = "https://example.com",
            engineType = "fake",
        )

        override val feed: FeedSource = object : FeedSource {
            override suspend fun getTabs(): List<FeedTab> = emptyList()

            override suspend fun getFeed(
                tabId: String,
                cursor: PageCursor,
                forceRefresh: Boolean,
            ): PagedResult<TopicCard> = PagedResult(items = emptyList())
        }

        override val topic: TopicSource = object : TopicSource {
            override suspend fun getTopicDetail(
                topicId: String,
                initialFloor: Int?,
            ): TopicDetailPage = error("unused")

            override suspend fun getMorePosts(
                topicId: String,
                cursor: PageCursor,
            ): PagedResult<PostItem> = error("unused")

            override suspend fun reply(draft: ReplyDraft): PostItem = error("unused")

            override suspend fun setBookmarked(
                topicId: String,
                bookmarked: Boolean,
            ): ActionFeedback = error("unused")

            override suspend fun likeTopic(topicId: String): ActionFeedback = error("unused")

            override suspend fun likePost(
                topicId: String,
                postId: String,
            ): ActionFeedback = error("unused")
        }

        override val boards: BoardSource = object : BoardSource {
            override suspend fun getBoardGroups(forceRefresh: Boolean): List<BoardGroup> =
                emptyList()

            override suspend fun getBoardTopics(
                boardId: String,
                cursor: PageCursor,
                forceRefresh: Boolean,
            ): PagedResult<TopicCard> = PagedResult(items = emptyList())
        }

        override val auth: AuthSource = object : AuthSource {
            override val loginWebUrl: String = "https://example.com/signin"

            override suspend fun fetchCurrentAccount(): UserAccount? = accountProvider()

            override suspend fun logout() = Unit
        }
    }
}
