package me.ghui.v2er.v3.core.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class TopicDraft(
    val title: String = "",
    val content: String = "",
    val nodeName: String = "",
) {
    val isEmpty: Boolean
        get() = title.isBlank() && content.isBlank() && nodeName.isBlank()
}

class DraftDataStore(
    private val dataStore: DataStore<Preferences>,
    private val json: Json,
) {
    val topicDraft: Flow<TopicDraft> = dataStore.data.map { prefs ->
        val raw = prefs[KEY_TOPIC_DRAFT_JSON]
        if (raw.isNullOrBlank()) {
            TopicDraft()
        } else {
            runCatching { json.decodeFromString<TopicDraft>(raw) }.getOrDefault(TopicDraft())
        }
    }.distinctUntilChanged()

    fun getReplyDraft(topicId: String): Flow<String> = dataStore.data.map { prefs ->
        decodeReplyDrafts(prefs[KEY_REPLY_DRAFTS_JSON])[topicId].orEmpty()
    }.distinctUntilChanged()

    suspend fun saveReplyDraft(topicId: String, content: String) {
        if (topicId.isBlank()) return
        dataStore.edit { prefs ->
            val drafts = decodeReplyDrafts(prefs[KEY_REPLY_DRAFTS_JSON]).toMutableMap()
            if (content.isBlank()) {
                drafts.remove(topicId)
            } else {
                drafts.remove(topicId)
                drafts[topicId] = content
                while (drafts.size > MAX_REPLY_DRAFTS) {
                    val oldestKey = drafts.keys.firstOrNull() ?: break
                    drafts.remove(oldestKey)
                }
            }
            if (drafts.isEmpty()) {
                prefs.remove(KEY_REPLY_DRAFTS_JSON)
            } else {
                prefs[KEY_REPLY_DRAFTS_JSON] = json.encodeToString(drafts)
            }
        }
    }

    suspend fun clearReplyDraft(topicId: String) {
        if (topicId.isBlank()) return
        dataStore.edit { prefs ->
            val drafts = decodeReplyDrafts(prefs[KEY_REPLY_DRAFTS_JSON]).toMutableMap()
            if (drafts.remove(topicId) != null) {
                if (drafts.isEmpty()) {
                    prefs.remove(KEY_REPLY_DRAFTS_JSON)
                } else {
                    prefs[KEY_REPLY_DRAFTS_JSON] = json.encodeToString(drafts)
                }
            }
        }
    }

    suspend fun saveTopicDraft(title: String, content: String, nodeName: String) {
        saveTopicDraft(TopicDraft(title = title, content = content, nodeName = nodeName))
    }

    suspend fun saveTopicDraft(draft: TopicDraft) {
        dataStore.edit { prefs ->
            if (draft.isEmpty) {
                prefs.remove(KEY_TOPIC_DRAFT_JSON)
            } else {
                prefs[KEY_TOPIC_DRAFT_JSON] = json.encodeToString(draft)
            }
        }
    }

    suspend fun clearTopicDraft() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_TOPIC_DRAFT_JSON)
        }
    }

    private fun decodeReplyDrafts(raw: String?): LinkedHashMap<String, String> {
        if (raw.isNullOrBlank()) return LinkedHashMap()
        return runCatching {
            LinkedHashMap(json.decodeFromString<Map<String, String>>(raw))
        }.getOrDefault(LinkedHashMap())
    }

    companion object {
        const val MAX_REPLY_DRAFTS = 50
        private val KEY_REPLY_DRAFTS_JSON = stringPreferencesKey("reply_drafts_json")
        private val KEY_TOPIC_DRAFT_JSON = stringPreferencesKey("topic_draft_json")
    }
}
