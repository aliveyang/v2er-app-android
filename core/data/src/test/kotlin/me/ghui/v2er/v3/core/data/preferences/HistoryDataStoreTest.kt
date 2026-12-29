package me.ghui.v2er.v3.core.data.preferences

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.model.ImgurUploadItem
import org.junit.Assert.assertEquals
import org.junit.Test

class HistoryDataStoreTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun createHistoryDataStore(): HistoryDataStore =
        HistoryDataStore(InMemoryPreferencesDataStore(), json)

    @Test
    fun imgurUploadHistory_enforces100ItemCap_andDeduplicatesById() = runTest {
        val historyStore = createHistoryDataStore()

        // Insert 115 distinct items
        for (i in 1..115) {
            historyStore.addImgurUpload(
                ImgurUploadItem(
                    id = "img_$i",
                    link = "https://i.imgur.com/img_$i.png",
                    uploadedAtEpochSeconds = i.toLong(),
                ),
            )
        }

        val items = historyStore.imgurUploadHistory.first()
        assertEquals(HistoryDataStore.MAX_IMGUR_HISTORY, items.size)
        assertEquals("img_115", items.first().id)
        assertEquals("img_16", items.last().id)

        // Re-adding an existing item moves it to the front without exceeding 100
        historyStore.addImgurUpload(
            ImgurUploadItem(
                id = "img_50",
                link = "https://i.imgur.com/img_50.png",
                uploadedAtEpochSeconds = 999L,
            ),
        )
        val afterDedup = historyStore.imgurUploadHistory.first()
        assertEquals(100, afterDedup.size)
        assertEquals("img_50", afterDedup.first().id)
        assertEquals(1, afterDedup.count { it.id == "img_50" })

        // Deleting an item removes it
        historyStore.removeImgurUpload("img_50")
        val afterRemove = historyStore.imgurUploadHistory.first()
        assertEquals(99, afterRemove.size)
        assertEquals(0, afterRemove.count { it.id == "img_50" })

        // Clearing removes all
        historyStore.clearImgurUploadHistory()
        assertEquals(emptyList<ImgurUploadItem>(), historyStore.imgurUploadHistory.first())
    }

    @Test
    fun searchHistory_enforces30ItemCap_deduplicates_andIgnoresBlank() = runTest {
        val historyStore = createHistoryDataStore()

        historyStore.addSearchQuery("   ")
        assertEquals(emptyList<String>(), historyStore.searchHistory.first())

        for (i in 1..35) {
            historyStore.addSearchQuery("query_$i")
        }

        val items = historyStore.searchHistory.first()
        assertEquals(HistoryDataStore.MAX_SEARCH_HISTORY, items.size)
        assertEquals("query_35", items.first())
        assertEquals("query_6", items.last())

        historyStore.addSearchQuery("  query_10  ")
        val afterDedup = historyStore.searchHistory.first()
        assertEquals(30, afterDedup.size)
        assertEquals("query_10", afterDedup.first())
        assertEquals(1, afterDedup.count { it == "query_10" })
    }
}
