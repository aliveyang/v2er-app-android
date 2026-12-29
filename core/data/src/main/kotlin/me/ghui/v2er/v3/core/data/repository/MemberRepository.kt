package me.ghui.v2er.v3.core.data.repository

import me.ghui.v2er.v3.core.model.UserProfile
import me.ghui.v2er.v3.core.network.v2ex.V2exHtmlService
import me.ghui.v2er.v3.core.network.v2ex.V2exJsonService
import javax.inject.Inject
import javax.inject.Singleton

interface MemberRepository {
    suspend fun getUserProfile(username: String): UserProfile
    suspend fun followUser(url: String, referer: String = ""): UserProfile
    suspend fun blockUser(url: String, referer: String = ""): Boolean
}

@Singleton
class DefaultMemberRepository @Inject constructor(
    private val htmlService: V2exHtmlService,
    private val jsonService: V2exJsonService,
) : MemberRepository {

    override suspend fun getUserProfile(username: String): UserProfile {
        val htmlProfile = htmlService.fetchUserProfile(username)
        val jsonProfile = runCatching { jsonService.fetchMemberJson(username) }.getOrNull()
        return if (jsonProfile != null) {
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

    override suspend fun followUser(url: String, referer: String): UserProfile {
        val username = extractUsernameFromReferer(referer)
        return htmlService.followUser(username = username, followPathOrUrl = url)
    }

    override suspend fun blockUser(url: String, referer: String): Boolean =
        htmlService.blockUser(blockPathOrUrl = url)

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
}
