package me.ghui.v2er.v4.core.network

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import me.ghui.v2er.v4.core.forum.SiteId
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts/decrypts cookie strings for persistence. Implementations return `null` when the
 * platform crypto backend is unavailable or a payload cannot be processed.
 */
internal interface SiteCookieCipher {
    fun encrypt(plaintext: String): String?

    fun decrypt(payload: String): String?
}

/**
 * AES/GCM cipher backed by an Android Keystore key that never leaves the Keystore.
 */
internal class AndroidKeystoreSiteCookieCipher : SiteCookieCipher {

    private val keyLock = Any()

    override fun encrypt(plaintext: String): String? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = Base64.getEncoder().encodeToString(cipher.iv)
        val encrypted = Base64.getEncoder()
            .encodeToString(cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8)))
        "$iv:$encrypted"
    }.getOrNull()

    override fun decrypt(payload: String): String? = runCatching {
        val separator = payload.indexOf(':')
        if (separator <= 0 || separator >= payload.length - 1) return@runCatching null
        val iv = Base64.getDecoder().decode(payload.substring(0, separator))
        val encrypted = Base64.getDecoder().decode(payload.substring(separator + 1))
        val key = existingKey() ?: return@runCatching null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }.getOrNull()

    private fun getOrCreateKey(): SecretKey = synchronized(keyLock) {
        val keyStore = loadKeyStore()
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
            ?: generateKey()
    }

    private fun existingKey(): SecretKey? = synchronized(keyLock) {
        val keyStore = loadKeyStore()
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
    }

    private fun loadKeyStore(): KeyStore =
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun generateKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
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

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "v4_site_cookie_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SIZE_BITS = 256
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * [SiteCookiePersistence] that encrypts each serialized cookie with AES/GCM before writing it to
 * [SharedPreferences]. Legacy plaintext entries (without [ENCRYPTED_PREFIX]) remain readable and
 * are transparently rewritten in encrypted form on the next [save]. When the Keystore is
 * unavailable or an entry cannot be decrypted, operations degrade safely instead of crashing.
 */
class EncryptedSiteCookiePersistence internal constructor(
    private val preferences: SharedPreferences,
    private val cipher: SiteCookieCipher,
) : SiteCookiePersistence {

    constructor(preferences: SharedPreferences) : this(
        preferences,
        AndroidKeystoreSiteCookieCipher(),
    )

    override fun load(siteId: SiteId): List<String> =
        preferences.getStringSet(key(siteId), emptySet())
            ?.mapNotNull { stored ->
                if (stored.startsWith(ENCRYPTED_PREFIX)) {
                    val payload = stored.removePrefix(ENCRYPTED_PREFIX)
                    runCatching { cipher.decrypt(payload) }.getOrNull()
                } else {
                    // 兼容旧版明文记录。
                    stored
                }
            }
            .orEmpty()

    override fun save(siteId: SiteId, cookies: List<String>) {
        val editor = preferences.edit()
        if (cookies.isEmpty()) {
            editor.remove(key(siteId))
        } else {
            val encoded = cookies.mapTo(LinkedHashSet()) { cookie ->
                val encrypted = runCatching { cipher.encrypt(cookie) }.getOrNull()
                if (encrypted.isNullOrBlank()) cookie else "$ENCRYPTED_PREFIX$encrypted"
            }
            editor.putStringSet(key(siteId), encoded)
        }
        editor.apply()
    }

    override fun clear(siteId: SiteId) {
        preferences.edit().remove(key(siteId)).apply()
    }

    private fun key(siteId: SiteId): String = "${siteId.value}:cookies"

    companion object {
        const val ENCRYPTED_PREFIX = "enc:v1:"
    }
}
