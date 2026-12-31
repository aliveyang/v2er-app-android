package me.ghui.v2er.v4.core.data.cache

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import me.ghui.v2er.v4.core.forum.SiteId
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Singleton

/**
 * Tracks a monotonically increasing cache epoch per [SiteId]. Advancing one site's epoch never
 * affects another site, preventing stale cache bleed across per-site login/logout transitions.
 */
@Singleton
class MultiSiteCacheEpochManager {

    private val epochs = ConcurrentHashMap<String, MutableStateFlow<Long>>()

    fun currentEpoch(siteId: SiteId): Long = flowFor(siteId).value

    fun advance(siteId: SiteId): Long = flowFor(siteId).updateAndGet { it + 1L }

    fun advanceAll() {
        epochs.values.forEach { flow -> flow.updateAndGet { it + 1L } }
    }

    fun observeEpoch(siteId: SiteId): StateFlow<Long> = flowFor(siteId).asStateFlow()

    private fun flowFor(siteId: SiteId): MutableStateFlow<Long> =
        epochs.getOrPut(siteId.value) { MutableStateFlow(0L) }
}
