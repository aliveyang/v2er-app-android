package me.ghui.v2er.v4.core.network

import android.content.SharedPreferences
import me.ghui.v2er.v4.core.forum.SiteId
import java.util.concurrent.ConcurrentHashMap

/**
 * Persistence backend for per-site cookies. Values are serialized [Cookie.toString] strings.
 */
interface SiteCookiePersistence {
    fun load(siteId: SiteId): List<String>

    fun save(siteId: SiteId, cookies: List<String>)

    fun clear(siteId: SiteId)

    val requiresReauth: Boolean
        get() = false

    var onRequiresReauthChanged: ((Boolean) -> Unit)?
        get() = null
        set(value) = Unit

    fun clearRequiresReauth() = Unit

    /**
     * Returns true when the last [load] for [siteId] encountered a recoverable/pending key-missing
     * failure (before hitting the permanent rotation threshold). Callers must NOT mark the site
     * hydrated or overwrite stored ciphertexts while true.
     */
    fun hasPendingKeyMissingFailure(siteId: SiteId): Boolean = false
}

class InMemorySiteCookiePersistence : SiteCookiePersistence {
    private val store = ConcurrentHashMap<String, List<String>>()

    override fun load(siteId: SiteId): List<String> =
        store[siteId.value].orEmpty()

    override fun save(siteId: SiteId, cookies: List<String>) {
        if (cookies.isEmpty()) {
            store.remove(siteId.value)
        } else {
            store[siteId.value] = cookies.toList()
        }
    }

    override fun clear(siteId: SiteId) {
        store.remove(siteId.value)
    }
}

class SharedPreferencesSiteCookiePersistence(
    private val preferences: SharedPreferences,
) : SiteCookiePersistence {

    override fun load(siteId: SiteId): List<String> =
        preferences.getStringSet(key(siteId), emptySet())?.toList().orEmpty()

    override fun save(siteId: SiteId, cookies: List<String>) {
        val editor = preferences.edit()
        if (cookies.isEmpty()) {
            editor.remove(key(siteId))
        } else {
            editor.putStringSet(key(siteId), cookies.toSet())
        }
        editor.apply()
    }

    override fun clear(siteId: SiteId) {
        preferences.edit().remove(key(siteId)).apply()
    }

    private fun key(siteId: SiteId): String = "${siteId.value}:cookies"
}
