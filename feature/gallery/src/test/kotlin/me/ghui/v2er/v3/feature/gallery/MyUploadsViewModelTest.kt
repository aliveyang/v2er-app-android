package me.ghui.v2er.v3.feature.gallery

import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.ghui.v2er.v3.core.data.repository.ImgurRepository
import me.ghui.v2er.v3.core.model.ImgurUploadItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MyUploadsViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `uiState reflects uploadHistory and supports deleteItem and clearAll`() = runTest {
        val initial = listOf(
            ImgurUploadItem(id = "1", link = "https://i.imgur.com/one.png"),
            ImgurUploadItem(id = "2", link = "https://i.imgur.com/two.jpg"),
        )
        val repo = FakeImgurRepository(initial)
        val viewModel = MyUploadsViewModel(repo)

        viewModel.uiState.test {
            // Initial empty state before subscription emits
            val first = awaitItem()
            val loaded = if (first.isLoaded) first else awaitItem()
            assertTrue(loaded.isLoaded)
            assertEquals(2, loaded.items.size)

            viewModel.deleteItem("1")
            advanceUntilIdle()
            val afterDelete = awaitItem()
            assertEquals(listOf("2"), afterDelete.items.map { it.id })

            viewModel.clearAll()
            advanceUntilIdle()
            val afterClear = awaitItem()
            assertTrue(afterClear.items.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    private class FakeImgurRepository(initial: List<ImgurUploadItem>) : ImgurRepository {
        private val history = MutableStateFlow(initial)
        override val uploadHistory: Flow<List<ImgurUploadItem>> = history

        override suspend fun uploadImage(
            bytes: ByteArray,
            fileName: String,
            mimeType: String,
        ): ImgurUploadItem {
            val item = ImgurUploadItem(id = "new", link = "https://i.imgur.com/new.png")
            history.value = listOf(item) + history.value
            return item
        }

        override suspend fun deleteUploadItem(id: String) {
            history.value = history.value.filterNot { it.id == id }
        }

        override suspend fun clearHistory() {
            history.value = emptyList()
        }
    }
}
