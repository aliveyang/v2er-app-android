package me.ghui.v2er.v4.engine.discourse

import me.ghui.v2er.v4.core.forum.ResolvedSiteLink
import me.ghui.v2er.v4.core.forum.SiteId
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

/**
 * Recognizes standard Discourse URLs for a given site:
 *
 * - `{baseUrl}/t/{slug}/{id}`
 * - `{baseUrl}/t/{slug}/{id}/{floor}`
 * - `{baseUrl}/t/topic/{id}` (and `/{floor}`)
 * - `{baseUrl}/c/{slug}/{id}` (and `/c/{id}`)
 * - `{baseUrl}/u/{username}`
 */
object DiscourseLinkResolver {

    fun resolve(url: String, siteId: SiteId, baseUrl: String): ResolvedSiteLink? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        val httpUrl = trimmed.toHttpUrlOrNull() ?: return null
        val baseHost = baseUrl.trimEnd('/').toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT) ?: return null
        val host = httpUrl.host.lowercase(Locale.ROOT)
        if (!hostMatches(host, baseHost)) return null

        val segments = httpUrl.pathSegments.filter { it.isNotEmpty() }
        if (segments.isEmpty()) return null

        return when (segments.first()) {
            "t" -> resolveTopicLink(segments, siteId)
            "c" -> resolveBoardLink(segments, siteId)
            "u", "users" -> resolveMemberLink(segments, siteId)
            else -> null
        }
    }

    private fun resolveTopicLink(segments: List<String>, siteId: SiteId): ResolvedSiteLink? {
        if (segments.size < 2) return null
        // /t/{numericSlug}/{id}/{floor}: a purely numeric slug can otherwise be mistaken for the id.
        if (segments.size >= 4 &&
            segments[1].all { it.isDigit() } &&
            segments[2].all { it.isDigit() }
        ) {
            val floor = positiveFloor(segments.getOrNull(3))
            return ResolvedSiteLink.Topic(siteId = siteId, topicId = segments[2], floor = floor)
        }
        // /t/{id} or /t/{id}/{floor}
        if (segments[1].all { it.isDigit() }) {
            val floor = positiveFloor(segments.getOrNull(2))
            return ResolvedSiteLink.Topic(siteId = siteId, topicId = segments[1], floor = floor)
        }
        // /t/topic/{id} or /t/topic/{id}/{floor}
        if (segments[1].equals("topic", ignoreCase = true) && segments.size >= 3 && segments[2].all { it.isDigit() }) {
            val floor = positiveFloor(segments.getOrNull(3))
            return ResolvedSiteLink.Topic(siteId = siteId, topicId = segments[2], floor = floor)
        }
        // /t/{slug}/{id} or /t/{slug}/{id}/{floor}
        val idSegment = segments.getOrNull(2) ?: return null
        if (!idSegment.all { it.isDigit() }) return null
        val floor = positiveFloor(segments.getOrNull(3))
        return ResolvedSiteLink.Topic(siteId = siteId, topicId = idSegment, floor = floor)
    }

    private fun positiveFloor(segment: String?): Int? =
        segment?.toIntOrNull()?.takeIf { it > 0 }

    private fun resolveBoardLink(segments: List<String>, siteId: SiteId): ResolvedSiteLink? {
        val rest = segments.drop(1)
        if (rest.isEmpty()) return null
        // /c/{slug}/{id} or /c/{slug}/{id}/{subId}: the last numeric segment identifies the board.
        val numeric = rest.lastOrNull { it.all { c -> c.isDigit() } }
        if (numeric != null) {
            return ResolvedSiteLink.Board(siteId = siteId, boardId = numeric)
        }
        // /c/{id-less-slug}: fall back to the last segment after path-traversal validation.
        val fallback = rest.lastOrNull()?.takeIf(::isValidPathSegment) ?: return null
        return ResolvedSiteLink.Board(siteId = siteId, boardId = fallback)
    }

    private fun resolveMemberLink(segments: List<String>, siteId: SiteId): ResolvedSiteLink? {
        val username = segments.getOrNull(1)?.removePrefix("@")?.takeIf(::isValidPathSegment) ?: return null
        // Ignore profile sub-pages such as /u/alice/summary; still resolve to the member.
        return ResolvedSiteLink.Member(siteId = siteId, usernameOrId = username)
    }

    internal fun isValidPathSegment(segment: String): Boolean {
        if (segment.isBlank()) return false
        if (segment == "." || segment == "..") return false
        return segment.none { ch ->
            ch == '/' || ch == '\\' || ch == '?' || ch == '#' || ch.isISOControl()
        }
    }

    private fun hostMatches(host: String, baseHost: String): Boolean {
        if (host == baseHost) return true
        if (host.removePrefix("www.") == baseHost.removePrefix("www.")) return true
        return false
    }
}
