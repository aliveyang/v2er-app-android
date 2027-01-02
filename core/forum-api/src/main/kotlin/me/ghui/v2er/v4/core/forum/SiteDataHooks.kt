package me.ghui.v2er.v4.core.forum

/**
 * Protocol-agnostic callbacks supplied by the upper data/cache layer so concrete site modules
 * (e.g. `:site:linuxdo`) can consume cached account/navigation snapshots without depending on
 * `:core:data`.
 */
interface SiteDataHooks {
    suspend fun cachedUsername(siteId: SiteId): String? = null
    suspend fun loadBoardGroups(siteId: SiteId): List<BoardGroup>? = null
    suspend fun saveBoardGroups(siteId: SiteId, groups: List<BoardGroup>) = Unit

    object NoOp : SiteDataHooks
}
