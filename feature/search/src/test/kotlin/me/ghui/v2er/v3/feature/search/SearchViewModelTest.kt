package me.ghui.v2er.v3.feature.search

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.ghui.v2er.v3.core.data.repository.SearchRepository
import me.ghui.v2er.v3.core.model.SoV2exHit
import me.ghui.v2er.v3.core.model.SoV2exSearchResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var searchRepo: FakeSearchRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        searchRepo = FakeSearchRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `submitSearch saves history and paginates results`() = runTest(testDispatcher) {
        searchRepo.resultsByFrom[0] = SoV2exSearchResult(
            total = 3,
            hits = listOf(
                SoV2exHit(id = "100", title = "Compose 1", member = "alice"),
                SoV2exHit(id = "101", title = "Compose 2", member = "bob"),
            ),
        )
        searchRepo.resultsByFrom[2] = SoV2exSearchResult(
            total = 3,
            hits = listOf(
                SoV2exHit(id = "101", title = "Compose 2 dup", member = "bob"),
                SoV2exHit(id = "102", title = "Compose 3", member = "carol"),
            ),
        )

        val vm = SearchViewModel(searchRepo)
        advanceUntilIdle()

        vm.submitSearch("  compose  ")
        advanceUntilIdle()

        val afterFirst = vm.uiState.value
        assertEquals("compose", afterFirst.submittedQuery)
        assertEquals(listOf("compose"), afterFirst.history)
        assertEquals(listOf("100", "101"), afterFirst.hits.map { it.id })
        assertEquals(3, afterFirst.total)
        assertTrue(afterFirst.hasMore)

        vm.loadMore()
        advanceUntilIdle()

        val afterSecond = vm.uiState.value
        assertEquals(listOf("100", "101", "102"), afterSecond.hits.map { it.id })
        assertFalse(afterSecond.hasMore)
    }

    @Test
    fun `changing sort order re-queries with new sort value`() = runTest(testDispatcher) {
        searchRepo.resultsByFrom[0] = SoV2exSearchResult(
            total = 1,
            hits = listOf(SoV2exHit(id = "1", title = "Hit")),
        )

        val vm = SearchViewModel(searchRepo)
        advanceUntilIdle()

        vm.submitSearch("android")
        advanceUntilIdle()
        assertEquals("sumup", searchRepo.lastSort)

        vm.setSortOrder(SearchSortOrder.CREATED)
        advanceUntilIdle()
        assertEquals("created", searchRepo.lastSort)
        assertEquals(SearchSortOrder.CREATED, vm.uiState.value.sortOrder)
    }

    @Test
    fun `history remove and clear update state`() = runTest(testDispatcher) {
        searchRepo.historyFlow.value = listOf("kotlin", "v2ex")

        val vm = SearchViewModel(searchRepo)
        advanceUntilIdle()
        assertEquals(listOf("kotlin", "v2ex"), vm.uiState.value.history)

        vm.removeHistory("kotlin")
        advanceUntilIdle()
        assertEquals(listOf("v2ex"), vm.uiState.value.history)

        vm.clearHistory()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.history.isEmpty())
    }

    @Test
    fun `error state and retry recovery`() = runTest(testDispatcher) {
        searchRepo.shouldThrow = true

        val vm = SearchViewModel(searchRepo)
        advanceUntilIdle()

        vm.submitSearch("network")
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.errorMessage)
        assertTrue(vm.uiState.value.hits.isEmpty())

        searchRepo.shouldThrow = false
        searchRepo.resultsByFrom[0] = SoV2exSearchResult(
            total = 1,
            hits = listOf(SoV2exHit(id = "99", title = "Recovered")),
        )

        vm.retry()
        advanceUntilIdle()
        assertNull(vm.uiState.value.errorMessage)
        assertEquals(listOf("99"), vm.uiState.value.hits.map { it.id })
    }

    private class FakeSearchRepository : SearchRepository {
        val historyFlow = MutableStateFlow<List<String>>(emptyList())
        override val searchHistory: Flow<List<String>> = historyFlow

        val resultsByFrom = mutableMapOf<Int, SoV2exSearchResult>()
        var lastSort: String = ""
        var shouldThrow: Boolean = false

        override suspend fun search(query: String, from: Int, sort: String): SoV2exSearchResult {
            lastSort = sort
            if (shouldThrow) throw IOException("network error")
            return resultsByFrom[from] ?: SoV2exSearchResult()
        }

        override suspend fun addHistory(query: String) {
            historyFlow.value = listOf(query) + historyFlow.value.filterNot { it == query }
        }

        override suspend fun removeHistory(query: String) {
            historyFlow.value = historyFlow.value.filterNot { it == query }
        }

        override suspend fun clearHistory() {
            historyFlow.value = emptyList()
        }
    }
}
