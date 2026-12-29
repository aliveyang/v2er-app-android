package me.ghui.v2er.v3.core.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.model.ImgurUploadItem

class HistoryDataStore(
    private val dataStore: DataStore<Preferences>,
    private val json: Json,
) {
    val searchHistory: Flow<List<String>> = dataStore.data.map { prefs ->
        decodeSearchHistory(prefs[KEY_SEARCH_HISTORY_JSON])
    }.distinctUntilChanged()

    val imgurUploadHistory: Flow<List<ImgurUploadItem>> = dataStore.data.map { prefs ->
        decodeImgurHistory(prefs[KEY_IMGUR_HISTORY_JSON])
    }.distinctUntilChanged()

    val readTopicIds: Flow<Set<String>> = dataStore.data.map { prefs ->
        decodeReadTopicIds(prefs[KEY_READ_TOPIC_IDS_JSON]).toSet()
    }.distinctUntilChanged()

    suspend fun markTopicRead(topicId: String) {
        val trimmed = topicId.trim()
        if (trimmed.isEmpty()) return
        dataStore.edit { prefs ->
            val current = decodeReadTopicIds(prefs[KEY_READ_TOPIC_IDS_JSON])
            if (current.firstOrNull() == trimmed) return@edit
            val updated = buildList {
                add(trimmed)
                current.forEach { existing ->
                    if (existing != trimmed) add(existing)
                }
            }.take(MAX_READ_TOPICS)
            prefs[KEY_READ_TOPIC_IDS_JSON] = json.encodeToString(updated)
        }
    }

    suspend fun addSearchQuery(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        dataStore.edit { prefs ->
            val current = decodeSearchHistory(prefs[KEY_SEARCH_HISTORY_JSON])
            val updated = buildList {
                add(trimmed)
                current.forEach { existing ->
                    if (existing != trimmed) add(existing)
                }
            }.take(MAX_SEARCH_HISTORY)
            prefs[KEY_SEARCH_HISTORY_JSON] = json.encodeToString(updated)
        }
    }

    suspend fun removeSearchQuery(query: String) {
        dataStore.edit { prefs ->
            val current = decodeSearchHistory(prefs[KEY_SEARCH_HISTORY_JSON])
            val updated = current.filterNot { it == query }
            if (updated.isEmpty()) {
                prefs.remove(KEY_SEARCH_HISTORY_JSON)
            } else {
                prefs[KEY_SEARCH_HISTORY_JSON] = json.encodeToString(updated)
            }
        }
    }

    suspend fun clearSearchHistory() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_SEARCH_HISTORY_JSON)
        }
    }

    suspend fun addImgurUpload(item: ImgurUploadItem) {
        dataStore.edit { prefs ->
            val current = decodeImgurHistory(prefs[KEY_IMGUR_HISTORY_JSON])
            val updated = buildList {
                add(item)
                current.forEach { existing ->
                    if (existing.id != item.id) add(existing)
                }
            }.take(MAX_IMGUR_HISTORY)
            prefs[KEY_IMGUR_HISTORY_JSON] = json.encodeToString(updated)
        }
    }

    suspend fun removeImgurUpload(id: String) {
        dataStore.edit { prefs ->
            val current = decodeImgurHistory(prefs[KEY_IMGUR_HISTORY_JSON])
            val updated = current.filterNot { it.id == id }
            if (updated.isEmpty()) {
                prefs.remove(KEY_IMGUR_HISTORY_JSON)
            } else {
                prefs[KEY_IMGUR_HISTORY_JSON] = json.encodeToString(updated)
            }
        }
    }

    suspend fun clearImgurUploadHistory() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_IMGUR_HISTORY_JSON)
        }
    }

    private fun decodeSearchHistory(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
    }

    private fun decodeImgurHistory(raw: String?): List<ImgurUploadItem> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<ImgurUploadItem>>(raw) }.getOrDefault(emptyList())
    }

    private fun decodeReadTopicIds(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
    }

    companion object {
        const val MAX_SEARCH_HISTORY = 30
        const val MAX_IMGUR_HISTORY = 100
        const val MAX_READ_TOPICS = 500

        private val KEY_SEARCH_HISTORY_JSON = stringPreferencesKey("search_history_json")
        private val KEY_IMGUR_HISTORY_JSON = stringPreferencesKey("imgur_history_json")
        private val KEY_READ_TOPIC_IDS_JSON = stringPreferencesKey("read_topic_ids_json")
    }
}
