package me.ghui.v2er.v3.core.data.repository

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import me.ghui.v2er.v3.core.data.cache.CacheEpochManager
import me.ghui.v2er.v3.core.model.UserProfile
import me.ghui.v2er.v3.core.model.suspendRunCatching
import me.ghui.v2er.v3.core.network.v2ex.V2exHtmlService
import me.ghui.v2er.v3.core.network.v2ex.V2exJsonService
import javax.inject.Inject
import javax.inject.Singleton

interface MemberRepository {
    suspend fun getUserProfile(username: String, forceRefresh: Boolean = false): UserProfile
    suspend fun followUser(url: String, referer: String = ""): UserProfile
    suspend fun blockUser(url: String, referer: String = ""): Boolean
}

@Singleton
class DefaultMemberRepository @Inject constructor(
    private val htmlService: V2exHtmlService,
    private val jsonService: V2exJsonService,
    private val cacheEpochManager: CacheEpochManager,
) : MemberRepository {

    private data class CachedProfile(
        val profile: UserProfile,
        val cachedAtMs: Long = System.currentTimeMillis(),
    )

    private val lock = Any()
    private var cachedEpoch: Long = cacheEpochManager.currentEpoch()
    private val profileCache = object : LinkedHashMap<String, CachedProfile>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedProfile>?): Boolean =
            size > MAX_CACHED_PROFILES
    }

    override suspend fun getUserProfile(username: String, forceRefresh: Boolean): UserProfile {
        val key = username.trim().lowercase()
        if (!forceRefresh && key.isNotEmpty()) {
            synchronized(lock) {
                ensureEpochLocked()
                profileCache[key]
                    ?.takeIf { System.currentTimeMillis() - it.cachedAtMs <= PROFILE_TTL_MS }
                    ?.let { return it.profile }
            }
        }

        val epoch = cacheEpochManager.currentEpoch()
        val merged = coroutineScope {
            val htmlDeferred = async { htmlService.fetchUserProfile(username) }
            val jsonDeferred = async {
                suspendRunCatching { jsonService.fetchMemberJson(username) }.getOrNull()
            }
            val htmlProfile = htmlDeferred.await()
            val jsonProfile = jsonDeferred.await()
            if (jsonProfile != null) {
                htmlProfile.copy(
                    avatar = htmlProfile.avatar.ifBlank { jsonProfile.avatar },
                    userId = htmlProfile.userId.ifBlank { jsonProfile.userId },
                    website = htmlProfile.website.ifBlank { jsonProfile.website },
                    twitter = htmlProfile.twitter.ifBlank { jsonProfile.twitter },
                    github = htmlProfile.github.ifBlank { jsonProfile.github },
                    location = htmlProfile.location.ifBlank { jsonProfile.location },
                    tagline = htmlProfile.tagline.ifBlank { jsonProfile.tagline },
                    bio = htmlProfile.bio.ifBlank { jsonProfile.bio },
                    createdEpochSeconds = if (htmlProfile.createdEpochSeconds > 0L) {
                        htmlProfile.createdEpochSeconds
                    } else {
                        jsonProfile.createdEpochSeconds
                    },
                )
            } else {
                htmlProfile
            }
        }

        if (key.isNotEmpty() && epoch == cacheEpochManager.currentEpoch()) {
            synchronized(lock) {
                ensureEpochLocked()
                profileCache[key] = CachedProfile(merged)
            }
        }
        return merged
    }

    override suspend fun followUser(url: String, referer: String): UserProfile {
        val username = extractUsernameFromReferer(referer)
        val result = htmlService.followUser(username = username, followPathOrUrl = url)
        invalidateProfile(username)
        return result
    }

    override suspend fun blockUser(url: String, referer: String): Boolean {
        val username = extractUsernameFromReferer(referer)
        val ok = htmlService.blockUser(blockPathOrUrl = url)
        invalidateProfile(username)
        return ok
    }

    private fun invalidateProfile(username: String) {
        val key = username.trim().lowercase()
        if (key.isEmpty()) return
        synchronized(lock) {
            profileCache.remove(key)
        }
    }

    private fun ensureEpochLocked() {
        val current = cacheEpochManager.currentEpoch()
        if (cachedEpoch != current) {
            profileCache.clear()
            cachedEpoch = current
        }
    }

    private fun extractUsernameFromReferer(referer: String): String {
        val marker = "/member/"
        val idx = referer.indexOf(marker)
        if (idx < 0) return ""
        return referer.substring(idx + marker.length)
            .substringBefore('?')
            .substringBefore('#')
            .substringBefore('/')
            .trim()
    }

    private companion object {
        const val MAX_CACHED_PROFILES = 30
        const val PROFILE_TTL_MS = 3 * 60_000L
    }
}
