package me.ghui.v2er.v4.core.network

import me.ghui.v2er.v4.core.forum.SiteId
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Singleton

/**
 * Identifies the session and Cloudflare clearance generation a request was issued under. Requests
 * from a previous generation are cancelled/discarded once the site's session generation advances.
 */
data class RequestSessionTag(
    val siteId: SiteId,
    val sessionGen: Long,
    val clearanceGen: Long,
)

/**
 * Per-site dual-generation guard:
 * - [sessionGen] advances when the site's authenticated session is reset (login/logout/session
 *   switch); in-flight responses from an older generation are discarded and their cookies are not
 *   written back.
 * - [clearanceGen] advances when a fresh Cloudflare clearance is installed; 403 responses that
 *   carry an older generation are stale artifacts and can be retried silently.
 *
 * Also keeps a memory-only invalidated `cf_clearance` fingerprint set (bounded to 32 entries) and
 * an 8 second grace window after a new clearance is installed.
 */
@Singleton
class SiteSessionGeneration internal constructor(
    private val clock: () -> Long,
) {

    constructor() : this(System::currentTimeMillis)

    private val sessionGenerations = ConcurrentHashMap<String, AtomicLong>()
    private val clearanceGenerations = ConcurrentHashMap<String, AtomicLong>()
    private val freshClearanceGraceUntil = ConcurrentHashMap<String, Long>()
    private val threadRequestTag = ThreadLocal<RequestSessionTag?>()

    private val invalidatedClearanceFingerprints = object : LinkedHashMap<String, Unit>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?): Boolean =
            size > MAX_INVALIDATED_CLEARANCES
    }

    fun currentSessionGen(siteId: SiteId): Long =
        sessionGenerations.getOrPut(siteId.value) { AtomicLong(0L) }.get()

    fun advanceSessionGen(siteId: SiteId): Long =
        sessionGenerations.getOrPut(siteId.value) { AtomicLong(0L) }.incrementAndGet()

    fun currentClearanceGen(siteId: SiteId): Long =
        clearanceGenerations.getOrPut(siteId.value) { AtomicLong(0L) }.get()

    fun advanceClearanceGen(siteId: SiteId, newClearance: String? = null): Long {
        val next = clearanceGenerations.getOrPut(siteId.value) { AtomicLong(0L) }.incrementAndGet()
        if (!newClearance.isNullOrBlank()) {
            freshClearanceGraceUntil[siteId.value] = clock() + FRESH_CLEARANCE_GRACE_MS
        }
        return next
    }

    fun markClearanceChallenged(clearance: String?) {
        val fingerprint = fingerprint(clearance) ?: return
        synchronized(invalidatedClearanceFingerprints) {
            invalidatedClearanceFingerprints.remove(fingerprint)
            invalidatedClearanceFingerprints[fingerprint] = Unit
        }
    }

    fun isClearanceChallenged(clearance: String?): Boolean {
        val fingerprint = fingerprint(clearance) ?: return false
        synchronized(invalidatedClearanceFingerprints) {
            return invalidatedClearanceFingerprints.containsKey(fingerprint)
        }
    }

    fun isInFreshClearanceGrace(siteId: SiteId): Boolean {
        val until = freshClearanceGraceUntil[siteId.value] ?: return false
        val now = clock()
        if (now >= until) {
            freshClearanceGraceUntil.remove(siteId.value, until)
            return false
        }
        if (until - now > FRESH_CLEARANCE_GRACE_MS) {
            freshClearanceGraceUntil.replace(siteId.value, until, now + FRESH_CLEARANCE_GRACE_MS)
        }
        return true
    }

    fun isInFreshClearanceGrace(): Boolean {
        val now = clock()
        var active = false
        for ((key, until) in freshClearanceGraceUntil.entries) {
            if (now >= until) {
                freshClearanceGraceUntil.remove(key, until)
            } else {
                if (until - now > FRESH_CLEARANCE_GRACE_MS) {
                    freshClearanceGraceUntil.replace(key, until, now + FRESH_CLEARANCE_GRACE_MS)
                }
                active = true
            }
        }
        return active
    }

    fun currentThreadRequestTag(): RequestSessionTag? = threadRequestTag.get()

    internal fun pushThreadRequestTag(tag: RequestSessionTag): RequestSessionTag? {
        val previous = threadRequestTag.get()
        threadRequestTag.set(tag)
        return previous
    }

    internal fun restoreThreadRequestTag(previous: RequestSessionTag?) {
        if (previous == null) {
            threadRequestTag.remove()
        } else {
            threadRequestTag.set(previous)
        }
    }

    internal fun setThreadRequestTag(tag: RequestSessionTag) {
        threadRequestTag.set(tag)
    }

    internal fun clearThreadRequestTag() {
        threadRequestTag.remove()
    }

    /**
     * Returns true when the request currently executing on this thread was issued under an older
     * session generation for [siteId]. Used by the cookie jar to drop stale Set-Cookie writes.
     */
    fun isCurrentRequestStaleFor(siteId: SiteId): Boolean {
        val tag = threadRequestTag.get() ?: return false
        if (tag.siteId != siteId) return true
        return tag.sessionGen != currentSessionGen(siteId)
    }

    private fun fingerprint(clearance: String?): String? {
        val trimmed = clearance?.trim()
        if (trimmed.isNullOrEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(trimmed.toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { byte -> "%02x".format(byte) }
    }

    companion object {
        const val MAX_INVALIDATED_CLEARANCES = 32
        const val FRESH_CLEARANCE_GRACE_MS = 8_000L
    }
}
