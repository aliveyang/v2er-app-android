package me.ghui.v2er.v3.core.data.cache

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tracks a monotonically increasing cache epoch to prevent stale in-memory cache bleed
 * across login/logout transitions or network-exit configuration changes.
 */
@Singleton
class CacheEpochManager @Inject constructor() {

    private val _epoch = MutableStateFlow(0L)
    val epoch: StateFlow<Long> = _epoch.asStateFlow()

    fun currentEpoch(): Long = _epoch.value

    fun advance(): Long = _epoch.updateAndGet { it + 1L }
}
