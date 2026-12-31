package me.ghui.v2er.v4.core.data

import android.content.SharedPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.data.preferences.InMemoryPreferencesDataStore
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
import me.ghui.v2er.v4.core.forum.ResolvedSiteLink
import me.ghui.v2er.v4.core.forum.SiteDescriptor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import me.ghui.v2er.v4.core.forum.TopicSource
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.InMemorySiteCookiePersistence
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteSecretStore
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import me.ghui.v2er.v4.core.network.SiteWebViewBridge
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey

class SiteSessionAndPreferencesPropertyTest {

    private class NoOpWebView : SiteWebViewBridge {
        override fun getCookie(url: String): String? = null
        override fun setCookie(url: String, cookieHeader: String) = Unit
        override fun flush() = Unit
    }

    @Test
    fun refreshAccount_concurrentWithLogout_neverResurrectsLoggedOutAccount() = runTest {
        val sessionGen = SiteSessionGeneration()
        val cookieStore = SiteCookieStore(InMemorySiteCookiePersistence(), NoOpWebView(), sessionGen)
        val prefs = MultiSitePreferencesStore(InMemoryPreferencesDataStore())
        val alice = UserAccount(SiteId.V2EX, "u1", "alice")
        prefs.saveAccount(alice)

        val fetchStarted = CompletableDeferred<Unit>()
        val releaseFetch = CompletableDeferred<UserAccount?>()
        val v2ex = stubSite(
            siteId = SiteId.V2EX,
            fetchAccount = {
                fetchStarted.complete(Unit)
                releaseFetch.await()
            },
            onLogout = { cookieStore.clearSite(SiteId.V2EX) },
        )
        val coordinator = SiteSessionCoordinator(
            siteRegistry = InMemorySiteRegistry(listOf(v2ex)),
            preferencesStore = prefs,
            cookieStore = cookieStore,
            sessionGeneration = sessionGen,
        )

        // CE-5.1: start refreshAccount, suspend in network fetch, run logout, then release stale fetch.
        val refreshDeferred = async { coordinator.refreshAccount(SiteId.V2EX) }
        fetchStarted.await()
        coordinator.logout(SiteId.V2EX)
        assertNull(prefs.observeAccount(SiteId.V2EX).first())

        releaseFetch.complete(alice)
        assertNull(refreshDeferred.await())
        assertNull("Logged-out account must NOT resurrect after late refreshAccount", prefs.observeAccount(SiteId.V2EX).first())
    }

    @Test
    fun logout_whenSiteAuthLogoutThrows_stillClearsCookieStoreAndAccount() = runTest {
        val sessionGen = SiteSessionGeneration()
        val cookieStore = SiteCookieStore(InMemorySiteCookiePersistence(), NoOpWebView(), sessionGen)
        cookieStore.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        val url = "https://www.v2ex.com/".toHttpUrl()
        cookieStore.cookieJarFor(SiteId.V2EX).saveFromResponse(
            url,
            listOf(Cookie.Builder().name("A2").value("secret").hostOnlyDomain("www.v2ex.com").path("/").secure().httpOnly().build()),
        )
        val prefs = MultiSitePreferencesStore(InMemoryPreferencesDataStore())
        prefs.saveAccount(UserAccount(SiteId.V2EX, "u1", "alice"))

        // CE-5.2: site.auth.logout() throws a non-cancellation error; cookies MUST still be cleared!
        val throwingSite = stubSite(
            siteId = SiteId.V2EX,
            fetchAccount = { null },
            onLogout = { throw IllegalStateException("network failure during remote logout") },
        )
        val coordinator = SiteSessionCoordinator(
            siteRegistry = InMemorySiteRegistry(listOf(throwingSite)),
            preferencesStore = prefs,
            cookieStore = cookieStore,
            sessionGeneration = sessionGen,
        )

        coordinator.logout(SiteId.V2EX)

        assertNull("Cookies must be cleared even if site.auth.logout() throws", cookieStore.getCookieHeader(SiteId.V2EX, url.toString()))
        assertNull(prefs.observeAccount(SiteId.V2EX).first())
    }

    @Test
    fun legacyTokenMigration_doesNotClobberConcurrentUpdateSiteConfig() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val secretStore = testSecretStore(SimplePrefs())
        val store = MultiSitePreferencesStore(dataStore, json, secretStore)

        // Seed legacy plaintext token in DataStore.
        val key = stringPreferencesKey("${SiteId.V2EX.value}:site_config")
        dataStore.edit { prefs ->
            prefs[key] = json.encodeToString(SiteConfig(proxyHost = "old.proxy", apiV2Token = "legacy-token"))
        }

        // CE-5.3: Run observation/migration concurrently with updateSiteConfig.
        val updated = SiteConfig(proxyHost = "new.proxy", apiV2Token = "fresh-token")
        val observerJob = launch { store.observeSiteConfig(SiteId.V2EX).first() }
        store.updateSiteConfig(SiteId.V2EX, updated)
        observerJob.join()

        val finalConfig = store.observeSiteConfig(SiteId.V2EX).first()
        assertEquals("new.proxy", finalConfig.proxyHost)
        assertEquals("fresh-token", finalConfig.apiV2Token)
        // DataStore must no longer hold any plaintext token.
        val rawStored = dataStore.data.first()[key].orEmpty()
        assertTrue(!rawStored.contains("legacy-token") && !rawStored.contains("fresh-token"))
    }

    private fun testSecretStore(preferences: SharedPreferences): SiteSecretStore {
        val cipherInterface = Class.forName("me.ghui.v2er.v4.core.network.SiteCookieCipher")
        val cipher = java.lang.reflect.Proxy.newProxyInstance(
            cipherInterface.classLoader,
            arrayOf(cipherInterface),
        ) { _, method, args ->
            when (method.name) {
                "encrypt" -> "1:iv:" + java.util.Base64.getEncoder()
                    .encodeToString((args[0] as String).toByteArray(Charsets.UTF_8))
                "decrypt" -> String(
                    java.util.Base64.getDecoder().decode((args[0] as String).removePrefix("1:iv:")),
                    Charsets.UTF_8,
                )
                "rotateKey" -> null
                else -> error("Unexpected cipher call: ${method.name}")
            }
        }
        val ctor = SiteSecretStore::class.java.declaredConstructors.single { it.parameterCount == 3 }
        ctor.isAccessible = true
        val clock: () -> Long = { System.currentTimeMillis() }
        return ctor.newInstance(preferences, cipher, clock) as SiteSecretStore
    }

    private fun stubSite(
        siteId: SiteId,
        fetchAccount: suspend () -> UserAccount?,
        onLogout: suspend () -> Unit,
    ): ForumSite = object : ForumSite {
        override val descriptor = SiteDescriptor(siteId, siteId.value, "https://www.v2ex.com", "test")
        override val feed = object : FeedSource {
            override suspend fun getTabs(): List<FeedTab> = emptyList()
            override suspend fun getFeed(tabId: String, cursor: PageCursor, forceRefresh: Boolean): PagedResult<TopicCard> = PagedResult(emptyList())
        }
        override val topic = object : TopicSource {
            override suspend fun getTopicDetail(topicId: String, initialFloor: Int?): TopicDetailPage = throw UnsupportedOperationException()
            override suspend fun getMorePosts(topicId: String, cursor: PageCursor): PagedResult<PostItem> = PagedResult(emptyList())
            override suspend fun reply(draft: ReplyDraft): PostItem = throw UnsupportedOperationException()
            override suspend fun setBookmarked(topicId: String, bookmarked: Boolean) = ActionFeedback(true)
            override suspend fun likeTopic(topicId: String) = ActionFeedback(true)
            override suspend fun likePost(topicId: String, postId: String) = ActionFeedback(true)
        }
        override val boards = object : BoardSource {
            override suspend fun getBoardGroups(forceRefresh: Boolean): List<BoardGroup> = emptyList()
            override suspend fun getBoardTopics(boardId: String, cursor: PageCursor, forceRefresh: Boolean): PagedResult<TopicCard> = PagedResult(emptyList())
        }
        override val auth = object : AuthSource {
            override val loginWebUrl = "https://www.v2ex.com/signin"
            override suspend fun fetchCurrentAccount(): UserAccount? = fetchAccount()
            override suspend fun logout() = onLogout()
        }
        override fun resolveUrl(url: String): ResolvedSiteLink? = null
    }

    private class SimplePrefs : SharedPreferences {
        private val map = LinkedHashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = synchronized(map) { HashMap(map) }
        override fun getString(key: String?, defValue: String?): String? = synchronized(map) { map[key] as? String ?: defValue }
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = defValue
        override fun getLong(key: String?, defValue: Long): Long = defValue
        override fun getFloat(key: String?, defValue: Float): Float = defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = defValue
        override fun contains(key: String?): Boolean = synchronized(map) { map.containsKey(key) }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val updates = LinkedHashMap<String, Any?>()
            private val removals = LinkedHashSet<String>()
            override fun putString(key: String?, value: String?) = apply { if (key != null) updates[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = this
            override fun putInt(key: String?, value: Int) = this
            override fun putLong(key: String?, value: Long) = this
            override fun putFloat(key: String?, value: Float) = this
            override fun putBoolean(key: String?, value: Boolean) = this
            override fun remove(key: String?) = apply { if (key != null) removals += key }
            override fun clear() = this
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                synchronized(map) {
                    removals.forEach { map.remove(it) }
                    updates.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
                }
            }
        }
    }
}
