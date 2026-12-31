package me.ghui.v2er.v4.core.network

import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v4.core.forum.SiteId

/**
 * Provides the effective [NetworkExitConfig] for a specific [SiteId] (merging global defaults with
 * per-site overrides and site-specific fields).
 */
fun interface SiteNetworkConfigProvider {
    fun effectiveConfigFor(siteId: SiteId): NetworkExitConfig
}

object DefaultSiteNetworkConfigProvider : SiteNetworkConfigProvider {
    override fun effectiveConfigFor(siteId: SiteId): NetworkExitConfig = NetworkExitConfig()
}
