package me.ghui.v2er.v3.core.data.repository

import kotlinx.coroutines.flow.Flow
import me.ghui.v2er.v3.core.data.cache.TopicMemoryCache
import me.ghui.v2er.v3.core.data.preferences.DraftDataStore
import me.ghui.v2er.v3.core.data.preferences.TopicDraft
import me.ghui.v2er.v3.core.model.AppendTopicPage
import me.ghui.v2er.v3.core.model.CreateTopicPage
import me.ghui.v2er.v3.core.model.TopicPage
import me.ghui.v2er.v3.core.network.v2ex.V2exHtmlService
import javax.inject.Inject
import javax.inject.Singleton

interface EditorRepository {
    val topicDraft: Flow<TopicDraft>

    suspend fun getCreateTopicPage(): CreateTopicPage
    suspend fun createTopic(
        title: String,
        content: String,
        nodeName: String,
        once: String,
    ): TopicPage

    suspend fun getAppendTopicPage(topicId: String): AppendTopicPage
    suspend fun appendTopic(topicId: String, content: String, once: String): TopicPage

    fun getReplyDraft(topicId: String): Flow<String>
    suspend fun saveReplyDraft(topicId: String, content: String)
    suspend fun clearReplyDraft(topicId: String)

    suspend fun saveTopicDraft(title: String, content: String, nodeName: String)
    suspend fun clearTopicDraft()
}

@Singleton
class DefaultEditorRepository @Inject constructor(
    private val htmlService: V2exHtmlService,
    private val draftDataStore: DraftDataStore,
    private val topicMemoryCache: TopicMemoryCache,
) : EditorRepository {

    override val topicDraft: Flow<TopicDraft> = draftDataStore.topicDraft

    override suspend fun getCreateTopicPage(): CreateTopicPage = htmlService.fetchCreateTopicPage()

    override suspend fun createTopic(
        title: String,
        content: String,
        nodeName: String,
        once: String,
    ): TopicPage = htmlService.createTopic(
        title = title,
        content = content,
        nodeName = nodeName,
        once = once,
    )

    override suspend fun getAppendTopicPage(topicId: String): AppendTopicPage =
        htmlService.fetchAppendTopicPage(topicId)

    override suspend fun appendTopic(topicId: String, content: String, once: String): TopicPage {
        val result = htmlService.appendTopic(topicId = topicId, content = content, once = once)
        topicMemoryCache.invalidate(topicId)
        return result
    }

    override fun getReplyDraft(topicId: String): Flow<String> = draftDataStore.getReplyDraft(topicId)

    override suspend fun saveReplyDraft(topicId: String, content: String) =
        draftDataStore.saveReplyDraft(topicId, content)

    override suspend fun clearReplyDraft(topicId: String) = draftDataStore.clearReplyDraft(topicId)

    override suspend fun saveTopicDraft(title: String, content: String, nodeName: String) =
        draftDataStore.saveTopicDraft(title = title, content = content, nodeName = nodeName)

    override suspend fun clearTopicDraft() = draftDataStore.clearTopicDraft()
}
