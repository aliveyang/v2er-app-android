package me.ghui.v2er.v4.core.network

import android.content.SharedPreferences
import me.ghui.v2er.v4.core.forum.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class EncryptedSiteCookiePersistenceTest {

    @Test
    fun singleBlobV2_roundTripsCookies_andNeverStoresPlaintext() {
        val preferences = FakeSharedPreferences()
        val cipher = RecordingCipher()
        val persistence = EncryptedSiteCookiePersistence(preferences, cipher)
        val cookies = listOf(
            "A2=session-token; path=/; domain=www.v2ex.com",
            "_t=discourse-token; path=/; domain=linux.do",
        )

        persistence.save(SiteId.V2EX, cookies)

        val stored = preferences.rawCookieSet(SiteId.V2EX)
        assertEquals(1, stored.size)
        assertTrue(stored.single().startsWith(EncryptedSiteCookiePersistence.ENCRYPTED_PREFIX))
        assertFalse(stored.single().contains("session-token"))
        assertFalse(stored.single().contains("discourse-token"))
        assertEquals(1, cipher.encryptCalls)
        assertEquals(cookies, persistence.load(SiteId.V2EX))

        persistence.clear(SiteId.V2EX)
        assertTrue(preferences.rawCookieSet(SiteId.V2EX).isEmpty())
        assertTrue(persistence.load(SiteId.V2EX).isEmpty())
    }

    @Test
    fun legacyV1AndPlaintextRemainReadable_andNextSaveUpgradesToV2SingleBlob() {
        val preferences = FakeSharedPreferences()
        val cipher = RecordingCipher()
        val legacyPlain = "A2=plain; path=/; domain=www.v2ex.com"
        val legacyV1Plain = "_t=v1-token; path=/; domain=linux.do"
        val v1Payload = cipher.encrypt(legacyV1Plain)
        preferences.edit()
            .putStringSet(
                "${SiteId.V2EX.value}:cookies",
                setOf("enc:v1:$v1Payload", legacyPlain),
            )
            .apply()
        val persistence = EncryptedSiteCookiePersistence(preferences, cipher)

        assertEquals(listOf(legacyV1Plain, legacyPlain), persistence.load(SiteId.V2EX))

        persistence.save(SiteId.V2EX, listOf(legacyPlain, "_t=upgraded"))

        val stored = preferences.rawCookieSet(SiteId.V2EX)
        assertEquals(1, stored.size)
        assertTrue(stored.single().startsWith("enc:v2:"))
        assertFalse(stored.single().contains("upgraded"))
        assertEquals(listOf(legacyPlain, "_t=upgraded"), persistence.load(SiteId.V2EX))
    }

    @Test
    fun transientEncryptionFailure_throwsAndKeepsPreviousCiphertext_withOneSecondCooldown() {
        var now = 1_000L
        val preferences = FakeSharedPreferences()
        val cipher = RecordingCipher()
        val persistence = EncryptedSiteCookiePersistence(preferences, cipher) { now }
        persistence.save(SiteId.V2EX, listOf("A2=original"))
        val originalStored = preferences.rawCookieSet(SiteId.V2EX)
        assertTrue(originalStored.single().startsWith("enc:v2:"))

        cipher.failEncrypt = EncryptedStorageUnavailableException("keystore temporarily down")
        val firstError = runCatching {
            persistence.save(SiteId.V2EX, listOf("A2=replacement"))
        }.exceptionOrNull()
        assertTrue(firstError is EncryptedStorageUnavailableException)
        assertEquals(originalStored, preferences.rawCookieSet(SiteId.V2EX))
        assertEquals(2, cipher.encryptCalls)

        // Within the 1s cooldown window the cipher must not be retried and nothing is overwritten.
        cipher.failEncrypt = null
        val cooldownError = runCatching {
            persistence.save(SiteId.V2EX, listOf("A2=replacement"))
        }.exceptionOrNull()
        assertTrue(cooldownError is EncryptedStorageUnavailableException)
        assertEquals(2, cipher.encryptCalls)
        assertEquals(originalStored, preferences.rawCookieSet(SiteId.V2EX))

        now += SiteCryptoGuard.UNAVAILABLE_COOLDOWN_MS + 1
        persistence.save(SiteId.V2EX, listOf("A2=replacement"))
        assertEquals(3, cipher.encryptCalls)
        assertEquals(listOf("A2=replacement"), persistence.load(SiteId.V2EX))
    }

    @Test
    fun transientDecryptionFailure_throwsAndKeepsCiphertext() {
        var now = 5_000L
        val preferences = FakeSharedPreferences()
        val cipher = RecordingCipher()
        val persistence = EncryptedSiteCookiePersistence(preferences, cipher) { now }
        persistence.save(SiteId.V2EX, listOf("A2=keep-me"))
        val originalStored = preferences.rawCookieSet(SiteId.V2EX)

        cipher.failDecrypt = EncryptedStorageUnavailableException("keystore temporarily down")
        val error = runCatching { persistence.load(SiteId.V2EX) }.exceptionOrNull()
        assertTrue(error is EncryptedStorageUnavailableException)
        assertEquals(originalStored, preferences.rawCookieSet(SiteId.V2EX))
        val decryptCallsAfterFailure = cipher.decryptCalls

        val cooldownError = runCatching { persistence.load(SiteId.V2EX) }.exceptionOrNull()
        assertTrue(cooldownError is EncryptedStorageUnavailableException)
        assertEquals(decryptCallsAfterFailure, cipher.decryptCalls)

        now += SiteCryptoGuard.UNAVAILABLE_COOLDOWN_MS + 1
        cipher.failDecrypt = null
        assertEquals(listOf("A2=keep-me"), persistence.load(SiteId.V2EX))
    }

    @Test
    fun permanentCorruption_rotatesKey_setsRequiresReauth_andLeavesBlobUntilNextSave() {
        val preferences = FakeSharedPreferences()
        val cipher = RecordingCipher()
        val persistence = EncryptedSiteCookiePersistence(preferences, cipher)
        val events = mutableListOf<Boolean>()
        persistence.onRequiresReauthChanged = { events += it }
        persistence.save(SiteId.V2EX, listOf("A2=before-corruption"))
        val originalStored = preferences.rawCookieSet(SiteId.V2EX)

        cipher.failDecrypt = SiteCiphertextCorruptedException(1, "AEAD bad tag")
        assertTrue(persistence.load(SiteId.V2EX).isEmpty())

        assertTrue(persistence.requiresReauth)
        assertEquals(listOf(true), events)
        assertEquals(1, cipher.rotateCalls)
        // The original corrupted file must not be cleared or overwritten automatically.
        assertEquals(originalStored, preferences.rawCookieSet(SiteId.V2EX))

        cipher.failDecrypt = null
        persistence.save(SiteId.V2EX, listOf("A2=after-reauth"))
        assertEquals(2, cipher.encryptCalls)
        val upgraded = preferences.rawCookieSet(SiteId.V2EX)
        assertTrue(upgraded.single().startsWith("enc:v2:"))
        assertEquals(listOf("A2=after-reauth"), persistence.load(SiteId.V2EX))
        assertTrue(cipher.lastEncryptedPayloadVersion > 1)

        persistence.clearRequiresReauth()
        assertFalse(persistence.requiresReauth)
        assertEquals(listOf(true, false), events)
    }

    @Test
    fun keyMissingRotatesOnlyAfterThreeConsecutiveFailures() {
        val preferences = FakeSharedPreferences()
        val cipher = RecordingCipher()
        val persistence = EncryptedSiteCookiePersistence(preferences, cipher)
        persistence.save(SiteId.V2EX, listOf("A2=token"))
        val originalStored = preferences.rawCookieSet(SiteId.V2EX)

        cipher.failDecrypt = SiteKeyMissingException(1, "key not found")
        assertTrue(persistence.load(SiteId.V2EX).isEmpty())
        assertFalse(persistence.requiresReauth)
        assertEquals(0, cipher.rotateCalls)

        assertTrue(persistence.load(SiteId.V2EX).isEmpty())
        assertFalse(persistence.requiresReauth)
        assertEquals(0, cipher.rotateCalls)

        assertTrue(persistence.load(SiteId.V2EX).isEmpty())
        assertTrue(persistence.requiresReauth)
        assertEquals(1, cipher.rotateCalls)
        assertEquals(originalStored, preferences.rawCookieSet(SiteId.V2EX))
    }

    @Test
    fun siteSecretStore_roundTripsPerSiteSecrets_andNeverStoresPlaintext() {
        val preferences = FakeSharedPreferences()
        val cipher = RecordingCipher()
        val store = SiteSecretStore(preferences, cipher)

        store.putSecret(SiteId.V2EX, "apiV2Token", "api-token-value")
        store.putSecret(SiteId.LINUX_DO, "apiV2Token", "linuxdo-token")

        val raw = preferences.getString("${SiteId.V2EX.value}:secrets", null)
        assertNotNull(raw)
        assertTrue(raw!!.startsWith(SiteSecretStore.ENCRYPTED_PREFIX))
        assertFalse(raw.contains("api-token-value"))

        assertEquals("api-token-value", store.getSecret(SiteId.V2EX, "apiV2Token"))
        assertEquals("linuxdo-token", store.getSecret(SiteId.LINUX_DO, "apiV2Token"))
        assertNull(store.getSecret(SiteId.V2EX, "missing"))

        store.removeSecret(SiteId.V2EX, "apiV2Token")
        assertNull(store.getSecret(SiteId.V2EX, "apiV2Token"))
        assertTrue(preferences.getString("${SiteId.V2EX.value}:secrets", null) == null)
        assertEquals("linuxdo-token", store.getSecret(SiteId.LINUX_DO, "apiV2Token"))

        store.clearSite(SiteId.LINUX_DO)
        assertNull(store.getSecret(SiteId.LINUX_DO, "apiV2Token"))
    }

    @Test
    fun siteSecretStore_isFailClosedWhenEncryptionUnavailable() {
        val preferences = FakeSharedPreferences()
        val cipher = RecordingCipher()
        val store = SiteSecretStore(preferences, cipher)
        store.putSecret(SiteId.V2EX, "apiV2Token", "original-token")
        val originalRaw = preferences.getString("${SiteId.V2EX.value}:secrets", null)

        cipher.failEncrypt = EncryptedStorageUnavailableException("down")
        val error = runCatching {
            store.putSecret(SiteId.V2EX, "apiV2Token", "replacement-token")
        }.exceptionOrNull()
        assertTrue(error is EncryptedStorageUnavailableException)
        assertEquals(originalRaw, preferences.getString("${SiteId.V2EX.value}:secrets", null))

        cipher.failEncrypt = null
        // Still inside cooldown: no plaintext and no new write.
        val cooldownError = runCatching {
            store.putSecret(SiteId.V2EX, "apiV2Token", "replacement-token")
        }.exceptionOrNull()
        assertTrue(cooldownError is EncryptedStorageUnavailableException)
        assertEquals(originalRaw, preferences.getString("${SiteId.V2EX.value}:secrets", null))
    }

    @Test
    fun siteSecretStore_permanentCorruption_setsRequiresReauth() {
        val preferences = FakeSharedPreferences()
        val cipher = RecordingCipher()
        val store = SiteSecretStore(preferences, cipher)
        store.putSecret(SiteId.V2EX, "apiV2Token", "token")
        val originalRaw = preferences.getString("${SiteId.V2EX.value}:secrets", null)

        cipher.failDecrypt = SiteCiphertextCorruptedException(1, "key permanently invalidated")
        assertNull(store.getSecret(SiteId.V2EX, "apiV2Token"))
        assertTrue(store.requiresReauth)
        assertEquals(1, cipher.rotateCalls)
        assertEquals(originalRaw, preferences.getString("${SiteId.V2EX.value}:secrets", null))
    }

    @Test
    fun siteSecretStore_revisionBumpsOnEveryMutation() {
        val store = SiteSecretStore(FakeSharedPreferences(), RecordingCipher())
        assertEquals(0L, store.revision.value)

        store.putSecret(SiteId.V2EX, "k1", "v1")
        assertEquals(1L, store.revision.value)
        store.putSecret(SiteId.V2EX, "k2", "v2")
        assertEquals(2L, store.revision.value)
        store.removeSecret(SiteId.V2EX, "k1")
        assertEquals(3L, store.revision.value)
        store.removeSecret(SiteId.V2EX, "missing")
        assertEquals(4L, store.revision.value)
        store.clearSite(SiteId.V2EX)
        assertEquals(5L, store.revision.value)
    }

    @Test
    fun siteSecretStore_concurrentPutSecret_neverLosesUpdates() {
        val preferences = FakeSharedPreferences()
        val cipher = RecordingCipher().apply { encryptDelayMs = 25L }
        val store = SiteSecretStore(preferences, cipher)
        val threads = 8
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val executor = Executors.newFixedThreadPool(threads)
        try {
            repeat(threads) { index ->
                executor.execute {
                    start.await()
                    try {
                        store.putSecret(SiteId.V2EX, "k$index", "v$index")
                    } finally {
                        done.countDown()
                    }
                }
            }
            start.countDown()
            assertTrue(done.await(10, TimeUnit.SECONDS))
            for (index in 0 until threads) {
                assertEquals("v$index", store.getSecret(SiteId.V2EX, "k$index"))
            }
            assertEquals(threads.toLong(), store.revision.value)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun siteCookieStore_exposesRequiresReauthFromEncryptedPersistence() {
        val preferences = FakeSharedPreferences()
        val cipher = RecordingCipher()
        val persistence = EncryptedSiteCookiePersistence(preferences, cipher)
        val store = SiteCookieStore(persistence = persistence)
        val events = mutableListOf<Boolean>()
        store.onRequiresReauthChanged = { events += it }
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        persistence.save(SiteId.V2EX, listOf("A2=session-token; path=/"))

        cipher.failDecrypt = SiteCiphertextCorruptedException(1, "AEAD bad tag")
        assertNull(store.getCookieHeader(SiteId.V2EX, "https://www.v2ex.com/"))

        assertTrue(store.requiresReauth)
        assertEquals(listOf(true), events)
        store.clearRequiresReauth()
        assertFalse(store.requiresReauth)
        assertEquals(listOf(true, false), events)
    }

    @Test
    fun androidKeystoreCipher_usesConfigurableAliasPrefix() {
        assertEquals(
            AndroidKeystoreSiteCookieCipher.DEFAULT_KEY_ALIAS_PREFIX,
            AndroidKeystoreSiteCookieCipher().aliasPrefix,
        )
        assertEquals(
            SiteSecretStore.KEY_ALIAS_PREFIX,
            AndroidKeystoreSiteCookieCipher(SiteSecretStore.KEY_ALIAS_PREFIX).aliasPrefix,
        )
        assertTrue(SiteSecretStore.KEY_ALIAS_PREFIX != AndroidKeystoreSiteCookieCipher.DEFAULT_KEY_ALIAS_PREFIX)
    }

    private class RecordingCipher : SiteCookieCipher {
        var encryptCalls = 0
        var decryptCalls = 0
        var rotateCalls = 0
        var lastEncryptedPayloadVersion = 0
        var failEncrypt: Throwable? = null
        var failDecrypt: Throwable? = null
        var encryptDelayMs = 0L
        private var keyVersion = 1

        override fun encrypt(plaintext: String): String {
            encryptCalls += 1
            failEncrypt?.let { throw it }
            if (encryptDelayMs > 0L) {
                Thread.sleep(encryptDelayMs)
            }
            lastEncryptedPayloadVersion = keyVersion
            val encoded = Base64.getEncoder().encodeToString(plaintext.toByteArray(Charsets.UTF_8))
            return "$keyVersion:$encoded"
        }

        override fun decrypt(payload: String): String {
            decryptCalls += 1
            failDecrypt?.let { throw it }
            val separator = payload.indexOf(':')
            if (separator <= 0 || separator >= payload.length - 1) {
                throw SiteCiphertextCorruptedException(null, "malformed payload")
            }
            val version = payload.substring(0, separator).toIntOrNull()
            return try {
                String(Base64.getDecoder().decode(payload.substring(separator + 1)), Charsets.UTF_8)
            } catch (error: IllegalArgumentException) {
                throw SiteCiphertextCorruptedException(version, "invalid base64", error)
            }
        }

        override fun rotateKey() {
            rotateCalls += 1
            keyVersion += 1
        }
    }

    private class FakeSharedPreferences : SharedPreferences {
        private val values = LinkedHashMap<String, Any?>()

        fun rawCookieSet(siteId: SiteId): Set<String> =
            getStringSet("${siteId.value}:cookies", mutableSetOf()).orEmpty()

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

        override fun edit(): SharedPreferences.Editor = Editor()

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        private inner class Editor : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearRequested = false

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
                clearRequested = true
                pending.clear()
                removals.clear()
                return this
            }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearRequested) values.clear()
                removals.forEach { values.remove(it) }
                for ((key, value) in pending) {
                    if (value == null) values.remove(key) else values[key] = value
                }
            }
        }
    }
}
