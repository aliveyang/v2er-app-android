package me.ghui.v2er.v3.core.data.repository

import kotlinx.coroutines.flow.Flow
import me.ghui.v2er.v3.core.data.preferences.HistoryDataStore
import me.ghui.v2er.v3.core.model.SoV2exSearchResult
import me.ghui.v2er.v3.core.network.thirdparty.SoV2exService
import javax.inject.Inject
import javax.inject.Singleton

interface SearchRepository {
    val searchHistory: Flow<List<String>>

    suspend fun search(query: String, from: Int = 0, sort: String = "sumup"): SoV2exSearchResult
    suspend fun addHistory(query: String)
    suspend fun removeHistory(query: String)
    suspend fun clearHistory()
}

@Singleton
class DefaultSearchRepository @Inject constructor(
    private val soV2exService: SoV2exService,
    private val historyDataStore: HistoryDataStore,
) : SearchRepository {

    override val searchHistory: Flow<List<String>> = historyDataStore.searchHistory

    override suspend fun search(query: String, from: Int, sort: String): SoV2exSearchResult =
        soV2exService.search(keyword = query, from = from, sort = sort)

    override suspend fun addHistory(query: String) = historyDataStore.addSearchQuery(query)

    override suspend fun removeHistory(query: String) = historyDataStore.removeSearchQuery(query)

    override suspend fun clearHistory() = historyDataStore.clearSearchHistory()
}
