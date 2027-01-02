package me.ghui.v2er.v4.core.network

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import me.ghui.v2er.v4.core.forum.SiteId
import java.security.InvalidAlgorithmParameterException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Thrown when the platform crypto backend is temporarily unavailable (for example the Android
 * Keystore cannot be opened). Callers must keep existing ciphertext untouched and retry after a
 * short cooldown instead of falling back to plaintext or deleting stored secrets.
 */
class EncryptedStorageUnavailableException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Raised by [SiteCookieCipher] when a ciphertext cannot be authenticated with the referenced key.
 */
internal class SiteCiphertextCorruptedException(
    val keyVersion: Int?,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * Raised by [SiteCookieCipher] when the Keystore key referenced by a ciphertext does not exist.
 */
internal class SiteKeyMissingException(
    val keyVersion: Int,
    message: String,
) : Exception(message)

/**
 * Fail-closed AES-256-GCM crypto backend. Implementations must either return a ciphertext or
 * throw; they must never return `null` or plaintext as a fallback.
 */
internal interface SiteCookieCipher {
    fun encrypt(plaintext: String): String

    fun decrypt(payload: String): String

    /** Rotates the active Keystore alias to a fresh key version after permanent corruption. */
    fun rotateKey()
}

/**
 * AES/GCM cipher backed by an Android Keystore key that never leaves the Keystore.
 *
 * Ciphertext payloads are prefixed with the key version (`"<version>:<iv>:<ciphertext>"`) so
 * existing entries encrypted with an older version remain readable after a key rotation.
 */
internal class AndroidKeystoreSiteCookieCipher(
    internal val aliasPrefix: String = DEFAULT_KEY_ALIAS_PREFIX,
) : SiteCookieCipher {

    private val keyLock = Any()
    private val keyCache = ConcurrentHashMap<Int, SecretKey>()

    @Volatile
    private var activeKeyVersion: Int = 0

    private val legacyKeyAlias: String? =
        if (aliasPrefix == DEFAULT_KEY_ALIAS_PREFIX) LEGACY_KEY_ALIAS else null

    private val versionedAliasRegex = Regex("^${Regex.escape(aliasPrefix)}_v(\\d+)$")

    override fun encrypt(plaintext: String): String {
        return try {
            synchronized(keyLock) {
                val version = resolveActiveKeyVersionLocked()
                val key = getOrCreateKeyLocked(version)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val iv = Base64.getEncoder().encodeToString(cipher.iv)
                val encrypted = Base64.getEncoder()
                    .encodeToString(cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8)))
                "$version:$iv:$encrypted"
            }
        } catch (unavailable: EncryptedStorageUnavailableException) {
            throw unavailable
        } catch (error: Exception) {
            throw EncryptedStorageUnavailableException("Unable to encrypt secure payload", error)
        }
    }

    override fun decrypt(payload: String): String {
        return synchronized(keyLock) {
            val parsed = parsePayload(payload)
                ?: throw SiteCiphertextCorruptedException(null, "Malformed secure payload")
            val candidateVersions = parsed.keyVersion?.let { listOf(it) } ?: knownKeyVersionsLocked()
            if (candidateVersions.isEmpty()) {
                throw SiteKeyMissingException(parsed.keyVersion ?: 0, "Keystore key is missing")
            }
            var lastCorruption: SiteCiphertextCorruptedException? = null
            for (version in candidateVersions) {
                val key = existingKeyLocked(version)
                if (key == null) {
                    if (parsed.keyVersion != null) {
                        throw SiteKeyMissingException(version, "Keystore key v$version is missing")
                    }
                    continue
                }
                try {
                    val cipher = Cipher.getInstance(TRANSFORMATION)
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, parsed.iv))
                    return@synchronized String(cipher.doFinal(parsed.encrypted), Charsets.UTF_8)
                } catch (invalidated: KeyPermanentlyInvalidatedException) {
                    keyCache.remove(version)
                    throw SiteCiphertextCorruptedException(
                        version,
                        "Keystore key permanently invalidated",
                        invalidated,
                    )
                } catch (authFailure: AEADBadTagException) {
                    lastCorruption = SiteCiphertextCorruptedException(
                        version,
                        "Ciphertext authentication failed",
                        authFailure,
                    )
                } catch (paddingFailure: BadPaddingException) {
                    lastCorruption = SiteCiphertextCorruptedException(
                        version,
                        "Ciphertext padding failed",
                        paddingFailure,
                    )
                } catch (illegalArgument: IllegalArgumentException) {
                    throw SiteCiphertextCorruptedException(
                        version,
                        "Malformed ciphertext parameters",
                        illegalArgument,
                    )
                } catch (invalidParam: InvalidAlgorithmParameterException) {
                    throw SiteCiphertextCorruptedException(
                        version,
                        "Invalid GCM parameters",
                        invalidParam,
                    )
                } catch (invalidKey: InvalidKeyException) {
                    throw SiteCiphertextCorruptedException(
                        version,
                        "Invalid keystore key",
                        invalidKey,
                    )
                } catch (unavailable: EncryptedStorageUnavailableException) {
                    throw unavailable
                } catch (error: Exception) {
                    throw EncryptedStorageUnavailableException("Unable to decrypt secure payload", error)
                }
            }
            lastCorruption?.let { throw it }
            throw SiteKeyMissingException(parsed.keyVersion ?: 0, "Keystore key is missing")
        }
    }

    override fun rotateKey() {
        try {
            synchronized(keyLock) {
                val next = maxOf(activeKeyVersion, knownKeyVersionsLocked().maxOrNull() ?: 0) + 1
                val newKey = generateKeyLocked(aliasForVersion(next))
                keyCache[next] = newKey
                activeKeyVersion = next
            }
        } catch (unavailable: EncryptedStorageUnavailableException) {
            throw unavailable
        } catch (error: Exception) {
            throw EncryptedStorageUnavailableException("Unable to rotate secure storage key", error)
        }
    }

    private fun resolveActiveKeyVersionLocked(): Int {
        val active = activeKeyVersion
        if (active > 0 && keyCache.containsKey(active)) {
            return active
        }
        val keyStore = loadKeyStore()
        if (active > 0) {
            val alias = resolveAliasForKeyStore(keyStore, active)
            if (alias != null) {
                (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let {
                    keyCache[active] = it
                }
                return active
            }
        }
        val known = knownKeyVersions(keyStore)
        if (known.isNotEmpty()) {
            val max = known.maxOrNull()!!
            val alias = resolveAliasForKeyStore(keyStore, max)
            if (alias != null) {
                (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let {
                    keyCache[max] = it
                }
            }
            activeKeyVersion = max
            return max
        }
        val created = 1
        keyCache[created] = generateKeyLocked(aliasForVersion(created))
        activeKeyVersion = created
        return created
    }

    private fun getOrCreateKeyLocked(version: Int): SecretKey {
        keyCache[version]?.let { return it }
        val keyStore = loadKeyStore()
        val existingAlias = resolveAliasForKeyStore(keyStore, version)
        val alias = existingAlias ?: aliasForVersion(version)
        val key = (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey
            ?: generateKeyLocked(alias)
        keyCache[version] = key
        return key
    }

    private fun existingKeyLocked(version: Int): SecretKey? {
        keyCache[version]?.let { return it }
        return try {
            val keyStore = loadKeyStore()
            val alias = resolveAliasForKeyStore(keyStore, version) ?: return null
            val key = (keyStore.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.secretKey
            if (key != null) {
                keyCache[version] = key
            }
            key
        } catch (invalidated: KeyPermanentlyInvalidatedException) {
            keyCache.remove(version)
            throw SiteCiphertextCorruptedException(
                version,
                "Keystore key permanently invalidated",
                invalidated,
            )
        } catch (unavailable: EncryptedStorageUnavailableException) {
            throw unavailable
        } catch (error: Exception) {
            throw EncryptedStorageUnavailableException("Unable to read keystore key", error)
        }
    }

    private fun knownKeyVersionsLocked(): List<Int> = knownKeyVersions(loadKeyStore()).sortedDescending()

    private fun knownKeyVersions(keyStore: KeyStore): List<Int> {
        val versions = sortedMapOf<Int, String>()
        val aliases = keyStore.aliases()
        while (aliases.hasMoreElements()) {
            val alias = aliases.nextElement()
            val match = versionedAliasRegex.matchEntire(alias) ?: continue
            val version = match.groupValues[1].toIntOrNull() ?: continue
            if (version > 0) {
                versions[version] = alias
            }
        }
        val legacyAlias = legacyKeyAlias
        if (legacyAlias != null && keyStore.containsAlias(legacyAlias) && !versions.containsKey(1)) {
            versions[1] = legacyAlias
        }
        return versions.keys.toList()
    }

    private fun resolveAliasForKeyStore(keyStore: KeyStore, version: Int): String? {
        val versioned = aliasForVersion(version)
        if (keyStore.containsAlias(versioned)) return versioned
        val legacyAlias = legacyKeyAlias
        if (version == 1 && legacyAlias != null && keyStore.containsAlias(legacyAlias)) {
            return legacyAlias
        }
        return null
    }

    private fun loadKeyStore(): KeyStore = try {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    } catch (error: Exception) {
        throw EncryptedStorageUnavailableException("Android Keystore is unavailable", error)
    }

    private fun generateKeyLocked(alias: String): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE_BITS)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    private fun aliasForVersion(version: Int): String = "${aliasPrefix}_v$version"

    private data class ParsedPayload(
        val keyVersion: Int?,
        val iv: ByteArray,
        val encrypted: ByteArray,
    )

    private fun parsePayload(payload: String): ParsedPayload? {
        val parts = payload.split(':')
        return try {
            val parsed = when (parts.size) {
                3 -> {
                    val version = parts[0].removePrefix("v").toIntOrNull()
                        ?.takeIf { it > 0 }
                        ?: return null
                    ParsedPayload(
                        keyVersion = version,
                        iv = Base64.getDecoder().decode(parts[1]),
                        encrypted = Base64.getDecoder().decode(parts[2]),
                    )
                }
                2 -> ParsedPayload(
                    keyVersion = null,
                    iv = Base64.getDecoder().decode(parts[0]),
                    encrypted = Base64.getDecoder().decode(parts[1]),
                )
                else -> return null
            }
            if (parsed.iv.isEmpty() || parsed.encrypted.size < GCM_TAG_BITS / 8) {
                return null
            }
            parsed
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val LEGACY_KEY_ALIAS = "v4_site_cookie_key"
        const val DEFAULT_KEY_ALIAS_PREFIX = "v4_site_cookie_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SIZE_BITS = 256
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * Shared fail-closed guard used by encrypted cookie/secret storage: enforces the transient-failure
 * cooldown, detects permanent corruption (AEAD failure, invalidated/missing key), rotates the
 * Keystore alias and exposes the `requiresReauth` state to upper layers.
 */
internal class SiteCryptoGuard(
    private val cipher: SiteCookieCipher,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private var lastUnavailableAt: Long = Long.MIN_VALUE
    private val keyMissingFailures = HashMap<String, HashMap<Int, Int>>()

    @Volatile
    var requiresReauth: Boolean = false
        private set

    @Volatile
    var onRequiresReauthChanged: ((Boolean) -> Unit)? = null

    fun encrypt(plaintext: String): String {
        ensureNotCoolingDown()
        return try {
            synchronized(lock) { cipher.encrypt(plaintext) }
        } catch (unavailable: EncryptedStorageUnavailableException) {
            markUnavailable()
            throw unavailable
        } catch (error: Exception) {
            markUnavailable()
            throw EncryptedStorageUnavailableException("Secure storage encryption failed", error)
        }
    }

    /**
     * Decrypts [payload], returning `null` when the ciphertext is permanently unreadable or the
     * referenced key is missing. Transient storage failures are propagated as
     * [EncryptedStorageUnavailableException].
     */
    fun decrypt(payload: String, scopeKey: String = DEFAULT_SCOPE): String? {
        ensureNotCoolingDown()
        return try {
            val plaintext = synchronized(lock) { cipher.decrypt(payload) }
            synchronized(lock) { keyMissingFailures.remove(scopeKey) }
            plaintext
        } catch (unavailable: EncryptedStorageUnavailableException) {
            markUnavailable()
            throw unavailable
        } catch (missing: SiteKeyMissingException) {
            handleKeyMissing(scopeKey, missing.keyVersion)
            null
        } catch (corrupted: SiteCiphertextCorruptedException) {
            reportPermanentCorruption(scopeKey)
            null
        } catch (error: Exception) {
            markUnavailable()
            throw EncryptedStorageUnavailableException("Secure storage decryption failed", error)
        }
    }

    fun hasPendingKeyMissing(scopeKey: String = DEFAULT_SCOPE): Boolean = synchronized(lock) {
        keyMissingFailures[scopeKey]?.values?.any { it in 1 until MAX_KEY_MISSING_FAILURES } == true
    }

    fun reportPermanentCorruption(scopeKey: String? = null) {
        var notify: ((Boolean) -> Unit)? = null
        synchronized(lock) {
            runCatching { cipher.rotateKey() }
            if (scopeKey == null) {
                keyMissingFailures.clear()
            } else {
                keyMissingFailures.remove(scopeKey)
            }
            if (!requiresReauth) {
                requiresReauth = true
                notify = onRequiresReauthChanged
            }
        }
        notify?.invoke(true)
    }

    fun resetRequiresReauth() {
        var notify: ((Boolean) -> Unit)? = null
        synchronized(lock) {
            if (requiresReauth) {
                requiresReauth = false
                notify = onRequiresReauthChanged
            }
        }
        notify?.invoke(false)
    }

    fun resetFailures(scopeKey: String? = null) {
        synchronized(lock) {
            if (scopeKey == null) {
                keyMissingFailures.clear()
            } else {
                keyMissingFailures.remove(scopeKey)
            }
        }
    }

    private fun handleKeyMissing(scopeKey: String, keyVersion: Int) {
        val shouldRotate = synchronized(lock) {
            val siteFailures = keyMissingFailures.getOrPut(scopeKey) { HashMap() }
            val failures = (siteFailures[keyVersion] ?: 0) + 1
            siteFailures[keyVersion] = failures
            failures >= MAX_KEY_MISSING_FAILURES
        }
        if (shouldRotate) {
            reportPermanentCorruption(scopeKey)
        }
    }

    private fun ensureNotCoolingDown() {
        val now = clock()
        synchronized(lock) {
            val last = lastUnavailableAt
            if (last == Long.MIN_VALUE) return
            val elapsed = now - last
            if (elapsed >= UNAVAILABLE_COOLDOWN_MS) {
                lastUnavailableAt = Long.MIN_VALUE
                return
            }
            if (elapsed < 0L) {
                // 时钟回拨时重锚到当前时间，避免长期 DoS。
                lastUnavailableAt = now
            }
        }
        throw EncryptedStorageUnavailableException(
            "Secure storage temporarily unavailable; retry after cooldown",
        )
    }

    private fun markUnavailable() {
        synchronized(lock) { lastUnavailableAt = clock() }
    }

    companion object {
        const val UNAVAILABLE_COOLDOWN_MS = 1_000L
        const val MAX_KEY_MISSING_FAILURES = 3
        private const val DEFAULT_SCOPE = "__default__"
    }
}

/**
 * [SiteCookiePersistence] that stores a whole site's cookie list as a single AES-256-GCM encrypted
 * JSON array blob (`enc:v2:`). Legacy `enc:v1:` per-cookie ciphertexts and historic plaintext
 * entries remain readable and are upgraded to a v2 single blob on the next [save].
 *
 * Writes are fail-closed: when encryption is unavailable [save] throws
 * [EncryptedStorageUnavailableException] and leaves the previous ciphertext untouched. Permanent
 * decryption failures rotate the Keystore alias and set [requiresReauth] without deleting or
 * overwriting the stored blob until the caller explicitly saves again.
 */
class EncryptedSiteCookiePersistence internal constructor(
    private val preferences: SharedPreferences,
    private val cipher: SiteCookieCipher,
    private val clock: () -> Long = System::currentTimeMillis,
) : SiteCookiePersistence {

    private val guard = SiteCryptoGuard(cipher, clock)

    constructor(preferences: SharedPreferences) : this(
        preferences,
        AndroidKeystoreSiteCookieCipher(),
    )

    /** True when a permanently unreadable blob forced a key rotation and the user must re-auth. */
    override val requiresReauth: Boolean
        get() = guard.requiresReauth

    override var onRequiresReauthChanged: ((Boolean) -> Unit)?
        get() = guard.onRequiresReauthChanged
        set(value) {
            guard.onRequiresReauthChanged = value
        }

    override fun clearRequiresReauth() {
        guard.resetRequiresReauth()
    }

    override fun hasPendingKeyMissingFailure(siteId: SiteId): Boolean =
        guard.hasPendingKeyMissing(siteId.value)

    override fun load(siteId: SiteId): List<String> {
        val stored = preferences.getStringSet(key(siteId), emptySet())?.toList().orEmpty()
        if (stored.isEmpty()) return emptyList()
        if (stored.size == 1 && stored[0].startsWith(ENCRYPTED_PREFIX)) {
            val payload = stored[0].removePrefix(ENCRYPTED_PREFIX)
            val plaintext = guard.decrypt(payload, siteId.value) ?: return emptyList()
            return decodeJsonArray(plaintext, siteId)
        }
        val result = ArrayList<String>()
        for (entry in stored) {
            when {
                entry.startsWith(ENCRYPTED_PREFIX) -> {
                    val plaintext = guard.decrypt(entry.removePrefix(ENCRYPTED_PREFIX), siteId.value)
                        ?: continue
                    result.addAll(decodeJsonArray(plaintext, siteId))
                }
                entry.startsWith(LEGACY_ENCRYPTED_V1_PREFIX) -> {
                    val plaintext = guard.decrypt(
                        entry.removePrefix(LEGACY_ENCRYPTED_V1_PREFIX),
                        siteId.value,
                    ) ?: continue
                    result.add(plaintext)
                }
                else -> {
                    // 兼容旧版明文记录（仅读取，下一次 save 统一升级为 enc:v2）。
                    result.add(entry)
                }
            }
        }
        return result
    }

    override fun save(siteId: SiteId, cookies: List<String>) {
        if (cookies.isEmpty()) {
            preferences.edit().remove(key(siteId)).apply()
            guard.resetFailures(siteId.value)
            return
        }
        val json = Json.encodeToString(ListSerializer(String.serializer()), cookies)
        val encrypted = guard.encrypt(json)
        val encoded = LinkedHashSet<String>().apply {
            add("$ENCRYPTED_PREFIX$encrypted")
        }
        preferences.edit().putStringSet(key(siteId), encoded).apply()
        guard.resetFailures(siteId.value)
    }

    override fun clear(siteId: SiteId) {
        preferences.edit().remove(key(siteId)).apply()
        guard.resetFailures(siteId.value)
    }

    private fun decodeJsonArray(plaintext: String, siteId: SiteId): List<String> =
        runCatching {
            Json.decodeFromString(ListSerializer(String.serializer()), plaintext)
        }.getOrNull() ?: run {
            guard.reportPermanentCorruption(siteId.value)
            emptyList()
        }

    private fun key(siteId: SiteId): String = "${siteId.value}:cookies"

    companion object {
        const val ENCRYPTED_PREFIX = "enc:v2:"
        const val LEGACY_ENCRYPTED_V1_PREFIX = "enc:v1:"
    }
}
