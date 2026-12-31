package me.ghui.v2er.v4.core.network

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import me.ghui.v2er.v4.core.forum.SiteId

/**
 * Fail-closed encrypted key/value storage scoped by [SiteId], used for sensitive per-site settings
 * such as API tokens. Values are stored as a single AES-256-GCM encrypted JSON object blob.
 *
 * Plaintext fallback is never performed: [putSecret] throws [EncryptedStorageUnavailableException]
 * when encryption fails and leaves the existing encrypted blob untouched.
 */
class SiteSecretStore internal constructor(
    private val preferences: SharedPreferences,
    private val cipher: SiteCookieCipher,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    constructor(preferences: SharedPreferences) : this(
        preferences,
        AndroidKeystoreSiteCookieCipher(aliasPrefix = KEY_ALIAS_PREFIX),
    )

    private val guard = SiteCryptoGuard(cipher, clock)
    private val ioLock = Any()
    private val revisionFlow = MutableStateFlow(0L)

    /** Monotonic revision bumped on every secret mutation; shared by preference observers. */
    val revision: StateFlow<Long> = revisionFlow.asStateFlow()

    val requiresReauth: Boolean
        get() = guard.requiresReauth

    var onRequiresReauthChanged: ((Boolean) -> Unit)?
        get() = guard.onRequiresReauthChanged
        set(value) {
            guard.onRequiresReauthChanged = value
        }

    fun clearRequiresReauth() {
        guard.resetRequiresReauth()
    }

    fun getSecret(siteId: SiteId, key: String): String? = synchronized(ioLock) {
        readSecrets(siteId, failClosedOnKeyMissing = false)[key]
    }

    fun putSecret(siteId: SiteId, key: String, value: String) {
        synchronized(ioLock) {
            val updated = readSecrets(siteId, failClosedOnKeyMissing = true).toMutableMap()
            updated[key] = value
            writeSecrets(siteId, updated)
            revisionFlow.value += 1L
        }
    }

    /**
     * Atomically stores [value] only when [key] is currently absent (or blank) for [siteId].
     * Used by read-time legacy token migration so it never clobbers a concurrently saved secret.
     */
    fun putSecretIfAbsent(siteId: SiteId, key: String, value: String): Boolean {
        synchronized(ioLock) {
            val current = readSecrets(siteId, failClosedOnKeyMissing = true)
            if (!current[key].isNullOrBlank()) return false
            val updated = current.toMutableMap()
            updated[key] = value
            writeSecrets(siteId, updated)
            revisionFlow.value += 1L
            return true
        }
    }

    fun removeSecret(siteId: SiteId, key: String) {
        synchronized(ioLock) {
            val current = readSecrets(siteId, failClosedOnKeyMissing = true)
            if (current.containsKey(key)) {
                val updated = current.toMutableMap()
                updated.remove(key)
                if (updated.isEmpty()) {
                    preferences.edit().remove(preferenceKey(siteId)).apply()
                } else {
                    writeSecrets(siteId, updated)
                }
            }
            revisionFlow.value += 1L
        }
    }

    fun clearSite(siteId: SiteId) {
        synchronized(ioLock) {
            preferences.edit().remove(preferenceKey(siteId)).apply()
            guard.resetFailures(siteId.value)
            revisionFlow.value += 1L
        }
    }

    private fun writeSecrets(siteId: SiteId, secrets: Map<String, String>) {
        val json = Json.encodeToString(SERIALIZER, secrets)
        val encrypted = guard.encrypt(json)
        preferences.edit()
            .putString(preferenceKey(siteId), "$ENCRYPTED_PREFIX$encrypted")
            .apply()
        guard.resetFailures(siteId.value)
    }

    private fun readSecrets(siteId: SiteId, failClosedOnKeyMissing: Boolean): Map<String, String> {
        val stored = preferences.getString(preferenceKey(siteId), null) ?: return emptyMap()
        if (!stored.startsWith(ENCRYPTED_PREFIX)) {
            // Never consume plaintext secrets; only fail-closed encrypted blobs are valid.
            return emptyMap()
        }
        val plaintext = guard.decrypt(stored.removePrefix(ENCRYPTED_PREFIX), siteId.value)
        if (plaintext == null) {
            if (failClosedOnKeyMissing && guard.hasPendingKeyMissing(siteId.value)) {
                throw EncryptedStorageUnavailableException(
                    "Secure secret key temporarily missing; refusing to overwrite existing secrets",
                )
            }
            return emptyMap()
        }
        return runCatching {
            Json.decodeFromString(SERIALIZER, plaintext)
        }.getOrNull() ?: run {
            guard.reportPermanentCorruption(siteId.value)
            emptyMap()
        }
    }

    private fun preferenceKey(siteId: SiteId): String = "${siteId.value}:secrets"

    companion object {
        const val ENCRYPTED_PREFIX = "enc:v2:"
        internal const val KEY_ALIAS_PREFIX = "v4_site_secret_key"
        private val SERIALIZER = MapSerializer(String.serializer(), String.serializer())
    }
}
