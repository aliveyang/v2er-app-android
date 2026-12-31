package me.ghui.v2er.v4.core.network

import android.content.SharedPreferences
import me.ghui.v2er.v4.core.forum.SiteId
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import kotlin.random.Random

class EncryptedCookiePersistencePropertyTest {

    @Test
    fun firstKeyMissingFailure_doesNotMarkSiteHydratedOrAllowOverwritingOriginalCiphertext() {
        val prefs = MapSharedPreferences()
        val cipher = ControllableCipher()
        val persistence = EncryptedSiteCookiePersistence(prefs, cipher)
        val store1 = SiteCookieStore(persistence, NoOpWebView())
        store1.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        val url = "https://www.v2ex.com/".toHttpUrl()
        store1.cookieJarFor(SiteId.V2EX).saveFromResponse(
            url,
            listOf(
                Cookie.Builder()
                    .name("A2")
                    .value("precious-session")
                    .hostOnlyDomain("www.v2ex.com")
                    .path("/")
                    .secure()
                    .httpOnly()
                    .build(),
            ),
        )
        val originalCiphertext = prefs.getStringSet("${SiteId.V2EX.value}:cookies", mutableSetOf())!!.toSet()

        // Simulate restart with 1st transient KeyMissing failure.
        val store2 = SiteCookieStore(persistence, NoOpWebView())
        store2.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        cipher.failDecrypt = SiteKeyMissingException(1, "transient keystore miss")

        // Strike 1: load returns empty, NOT yet rotated, and anonymous save must NOT clobber ciphertext!
        assertTrue(store2.cookieJarFor(SiteId.V2EX).loadForRequest(url).isEmpty())
        assertFalse(persistence.requiresReauth)
        assertEquals(0, cipher.rotateCalls)

        store2.cookieJarFor(SiteId.V2EX).saveFromResponse(
            url,
            listOf(Cookie.Builder().name("anon").value("1").hostOnlyDomain("www.v2ex.com").path("/").secure().build()),
        )
        assertEquals(
            "Strike 1 key-missing must NOT overwrite original ciphertext",
            originalCiphertext,
            prefs.getStringSet("${SiteId.V2EX.value}:cookies", mutableSetOf()),
        )

        // When keystore recovers before strike 3, original session is still intact and recoverable!
        cipher.failDecrypt = null
        val recoveredHeader = store2.getCookieHeader(SiteId.V2EX, url.toString())
        assertNotNull(recoveredHeader)
        assertTrue("Expected original A2 session recovered, got $recoveredHeader", recoveredHeader!!.contains("A2=precious-session"))
    }

    @Test
    fun siteSecretStore_firstKeyMissingFailure_refusesOverwriteOfExistingToken() {
        val prefs = MapSharedPreferences()
        val cipher = ControllableCipher()
        val store = SiteSecretStore(prefs, cipher)
        store.putSecret(SiteId.V2EX, "apiV2Token", "real-api-token")
        val originalRaw = prefs.getString("${SiteId.V2EX.value}:secrets", null)

        cipher.failDecrypt = SiteKeyMissingException(1, "transient miss")
        val error = runCatching {
            store.putSecret(SiteId.V2EX, "otherKey", "otherVal")
        }.exceptionOrNull()
        assertTrue("putSecret must fail-closed on pending key-missing", error is EncryptedStorageUnavailableException)
        assertEquals(originalRaw, prefs.getString("${SiteId.V2EX.value}:secrets", null))

        cipher.failDecrypt = null
        assertEquals("real-api-token", store.getSecret(SiteId.V2EX, "apiV2Token"))
    }

    @Test
    fun keyMissingCounters_areIsolatedPerSite_andClockRollbackNeverCausesLongDoS() {
        var now = 0L
        val prefs = MapSharedPreferences()
        val cipher = ControllableCipher()
        val persistence = EncryptedSiteCookiePersistence(prefs, cipher) { now }

        persistence.save(SiteId.V2EX, listOf("A2=v2ex"))
        persistence.save(SiteId.LINUX_DO, listOf("_t=linux"))

        // Site A fails twice, interleaved with Site B succeeding and clearing -> Site A hits 3 on its 3rd miss.
        cipher.failDecrypt = SiteKeyMissingException(1, "missing")
        assertTrue(persistence.load(SiteId.V2EX).isEmpty())
        assertFalse(persistence.requiresReauth)

        cipher.failDecrypt = null
        assertEquals(listOf("_t=linux"), persistence.load(SiteId.LINUX_DO))
        persistence.clear(SiteId.LINUX_DO)

        cipher.failDecrypt = SiteKeyMissingException(1, "missing")
        assertTrue(persistence.load(SiteId.V2EX).isEmpty())
        assertFalse(persistence.requiresReauth)
        assertEquals(0, cipher.rotateCalls)

        assertTrue(persistence.load(SiteId.V2EX).isEmpty())
        assertTrue("V2EX 3rd miss must trigger rotation despite LINUX_DO success/clear", persistence.requiresReauth)
        assertEquals(1, cipher.rotateCalls)

        // Cooldown at clock == 0L must still engage, and backward clock jump must NOT DoS for hours.
        cipher.failDecrypt = null
        cipher.failEncrypt = EncryptedStorageUnavailableException("down")
        assertTrue(runCatching { persistence.save(SiteId.V2EX, listOf("A2=x")) }.exceptionOrNull() is EncryptedStorageUnavailableException)
        cipher.failEncrypt = null
        // Still at now == 0L -> must be cooling down!
        assertTrue(runCatching { persistence.save(SiteId.V2EX, listOf("A2=x")) }.exceptionOrNull() is EncryptedStorageUnavailableException)
        // Jump clock backwards by 1 hour, then advance by cooldown + 1ms -> must recover cleanly.
        now = -3_600_000L
        assertTrue(runCatching { persistence.save(SiteId.V2EX, listOf("A2=x")) }.exceptionOrNull() is EncryptedStorageUnavailableException)
        now += SiteCryptoGuard.UNAVAILABLE_COOLDOWN_MS + 1L
        persistence.save(SiteId.V2EX, listOf("A2=recovered"))
        assertEquals(listOf("A2=recovered"), persistence.load(SiteId.V2EX))
    }

    @Test
    fun randomizedFaultAndClockModel_maintainsFailClosedAndNoPlaintextLeaks() {
        val seeds = listOf(1L, 42L, 2026L, 0xCAFEBABEL)
        val sites = listOf(SiteId.V2EX, SiteId.LINUX_DO)

        for (seed in seeds) {
            val rng = Random(seed)
            var now = rng.nextLong(0L, 50_000L)
            val prefs = MapSharedPreferences()
            val cipher = ControllableCipher()
            val persistence = EncryptedSiteCookiePersistence(prefs, cipher) { now }
            val secrets = mutableSetOf<String>()

            repeat(150) { step ->
                val site = sites[rng.nextInt(sites.size)]
                when (rng.nextInt(6)) {
                    0 -> {
                        val token = "SECRET_${seed}_${step}_${rng.nextInt(10000)}"
                        secrets += token
                        cipher.failEncrypt = if (rng.nextInt(4) == 0) {
                            EncryptedStorageUnavailableException("transient")
                        } else {
                            null
                        }
                        val before = prefs.getStringSet("${site.value}:cookies", null)?.toSet()
                        val res = runCatching { persistence.save(site, listOf("A2=$token")) }
                        if (res.isFailure) {
                            assertTrue(res.exceptionOrNull() is EncryptedStorageUnavailableException)
                            assertEquals(before, prefs.getStringSet("${site.value}:cookies", null)?.toSet())
                        }
                    }

                    1 -> {
                        cipher.failDecrypt = when (rng.nextInt(5)) {
                            0 -> EncryptedStorageUnavailableException("transient")
                            1 -> SiteKeyMissingException(1, "missing")
                            2 -> SiteCiphertextCorruptedException(1, "corrupt")
                            else -> null
                        }
                        runCatching { persistence.load(site) }
                    }

                    2 -> {
                        persistence.clear(site)
                    }

                    3 -> {
                        // Random clock jump including backward jumps.
                        now += rng.nextLong(-10_000L, 5_000L)
                    }

                    4 -> {
                        now += SiteCryptoGuard.UNAVAILABLE_COOLDOWN_MS + 10L
                        cipher.failEncrypt = null
                        cipher.failDecrypt = null
                    }

                    5 -> {
                        persistence.clearRequiresReauth()
                    }
                }

                // Invariant: SharedPreferences must NEVER contain any plaintext secret.
                for (raw in prefs.allRawStrings()) {
                    for (secret in secrets) {
                        assertFalse("Plaintext leaked at seed=$seed step=$step", raw.contains(secret))
                    }
                }
            }
        }
    }

    private class NoOpWebView : SiteWebViewBridge {
        override fun getCookie(url: String): String? = null
        override fun setCookie(url: String, cookieHeader: String) = Unit
        override fun flush() = Unit
    }

    private class ControllableCipher : SiteCookieCipher {
        var version = 1
        var rotateCalls = 0
        var failEncrypt: Throwable? = null
        var failDecrypt: Throwable? = null

        override fun encrypt(plaintext: String): String {
            failEncrypt?.let { throw it }
            val iv = Base64.getEncoder().encodeToString("123456789012".toByteArray())
            val body = Base64.getEncoder().encodeToString(plaintext.toByteArray(Charsets.UTF_8))
            return "$version:$iv:$body"
        }

        override fun decrypt(payload: String): String {
            failDecrypt?.let { throw it }
            val parts = payload.split(':')
            if (parts.size != 3) throw SiteCiphertextCorruptedException(null, "bad format")
            val ver = parts[0].toIntOrNull()
            if (ver == null || ver <= 0) throw SiteCiphertextCorruptedException(ver, "non-positive version")
            return String(Base64.getDecoder().decode(parts[2]), Charsets.UTF_8)
        }

        override fun rotateKey() {
            rotateCalls += 1
            version += 1
        }
    }

    private class MapSharedPreferences : SharedPreferences {
        private val map = LinkedHashMap<String, Any?>()

        fun allRawStrings(): List<String> = synchronized(map) {
            map.values.flatMap { value ->
                when (value) {
                    is String -> listOf(value)
                    is Set<*> -> value.filterIsInstance<String>()
                    else -> emptyList()
                }
            }
        }

        override fun getAll(): MutableMap<String, *> = synchronized(map) { HashMap(map) }
        override fun getString(key: String?, defValue: String?): String? = synchronized(map) { map[key] as? String ?: defValue }
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = synchronized(map) {
            (map[key] as? Set<String>)?.toMutableSet() ?: defValues
        }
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
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) updates[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) updates[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int) = this
            override fun putLong(key: String?, value: Long) = this
            override fun putFloat(key: String?, value: Float) = this
            override fun putBoolean(key: String?, value: Boolean) = this
            override fun remove(key: String?) = apply { if (key != null) removals += key }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                synchronized(map) {
                    if (clearAll) map.clear()
                    removals.forEach { map.remove(it) }
                    updates.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
                }
            }
        }
    }
}
