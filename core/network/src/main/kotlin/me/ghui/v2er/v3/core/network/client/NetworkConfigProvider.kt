package me.ghui.v2er.v3.core.network.client

import me.ghui.v2er.v3.core.model.NetworkExitConfig

/**
 * Provides the current [NetworkExitConfig] to `:core:network` without creating
 * a circular dependency on `:core:data`.
 */
fun interface NetworkConfigProvider {
    fun currentConfig(): NetworkExitConfig
}

object DefaultNetworkConfigProvider : NetworkConfigProvider {
    override fun currentConfig(): NetworkExitConfig = NetworkExitConfig()
}
