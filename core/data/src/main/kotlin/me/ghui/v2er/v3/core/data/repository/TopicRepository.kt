package me.ghui.v2er.v3.core.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import me.ghui.v2er.v3.core.data.cache.CacheEpochManager
import me.ghui.v2er.v3.core.data.cache.TopicMemoryCache
import me.ghui.v2er.v3.core.model.NewsPage
import me.ghui.v2er.v3.core.model.ThankResult
import me.ghui.v2er.v3.core.model.TopicPage
import me.ghui.v2er.v3.core.network.client.ApiClient
import me.ghui.v2er.v3.core.network.client.V2exConstants
import me.ghui.v2er.v3.core.network.v2ex.V2exHtmlService
import me.ghui.v2er.v3.core.network.v2ex.V2exJsonService
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

interface TopicRepository {
    fun getCachedTopic(topicId: String, page: Int = 1): TopicPage?
    suspend fun fetchTopic(topicId: String, page: Int = 1): TopicPage

    suspend fun replyTopic(topicId: String, content: String, once: String): TopicPage
    suspend fun starTopic(topicId: String, once: String): TopicPage
    suspend fun unstarTopic(topicId: String, once: String): TopicPage
    suspend fun thankTopic(topicId: String, once: String): ThankResult
    suspend fun thankReply(topicId: String, replyId: String, once: String): ThankResult
    suspend fun ignoreTopic(topicId: String, once: String): NewsPage
    suspend fun ignoreReply(topicId: String, replyId: String, once: String): Boolean
    suspend fun fadeTopic(topicId: String, fadePathOrUrl: String): TopicPage
    suspend fun stickyTopic(topicId: String, stickyPathOrUrl: String): TopicPage
    suspend fun reportTopic(topicId: String, reportPathOrUrl: String): Boolean
    suspend fun voteTopic(topicId: String, votePathOrUrl: String): Boolean
}

@Singleton
class DefaultTopicRepository @Inject constructor(
    private val htmlService: V2exHtmlService,
    private val jsonService: V2exJsonService,
    @ApiClient private val apiClient: OkHttpClient,
    private val topicMemoryCache: TopicMemoryCache,
    private val cacheEpochManager: CacheEpochManager,
) : TopicRepository {

    override fun getCachedTopic(topicId: String, page: Int): TopicPage? =
        topicMemoryCache.get(topicId, page.coerceAtLeast(1))

    override suspend fun fetchTopic(topicId: String, page: Int): TopicPage {
        val safePage = page.coerceAtLeast(1)
        val epoch = cacheEpochManager.currentEpoch()

        // HTML is primary for interactive topic pages because mutations require fresh `once`
        // and action URLs (`star`/`thank`/`ignore`/`report`/`append`). Fall back to API v2
        // read-only data if HTML loading fails while a Personal Access Token is configured.
        val result = try {
            htmlService.fetchTopic(topicId, safePage)
        } catch (e: CancellationException) {
            throw e
        } catch (htmlError: Exception) {
            if (jsonService.hasApiV2Token()) {
                val detail = jsonService.fetchTopicV2(topicId)
                val replies = jsonService.fetchTopicRepliesV2(topicId, safePage)
                val totalPages = maxOf(1, (detail.replyCount + 99) / 100)
                TopicPage(
                    detail = detail,
                    replies = replies,
                    currentPage = safePage,
                    totalPages = totalPages,
                )
            } else {
                throw htmlError
            }
        }

        topicMemoryCache.put(topicId, safePage, result, epoch)
        return result
    }

    override suspend fun replyTopic(topicId: String, content: String, once: String): TopicPage {
        val result = htmlService.replyTopic(topicId = topicId, content = content, once = once)
        topicMemoryCache.invalidate(topicId)
        return result
    }

    override suspend fun starTopic(topicId: String, once: String): TopicPage {
        val result = htmlService.starTopic(topicId = topicId, once = once)
        topicMemoryCache.invalidate(topicId)
        return result
    }

    override suspend fun unstarTopic(topicId: String, once: String): TopicPage {
        val result = htmlService.unstarTopic(topicId = topicId, once = once)
        topicMemoryCache.invalidate(topicId)
        return result
    }

    override suspend fun thankTopic(topicId: String, once: String): ThankResult {
        val result = htmlService.thankTopic(topicId = topicId, once = once)
        topicMemoryCache.invalidate(topicId)
        return result
    }

    override suspend fun thankReply(topicId: String, replyId: String, once: String): ThankResult {
        val result = htmlService.thankReply(replyId = replyId, once = once)
        topicMemoryCache.invalidate(topicId)
        return result
    }

    override suspend fun ignoreTopic(topicId: String, once: String): NewsPage {
        val result = htmlService.ignoreTopic(topicId = topicId, once = once)
        topicMemoryCache.invalidate(topicId)
        return result
    }

    override suspend fun ignoreReply(topicId: String, replyId: String, once: String): Boolean {
        val result = htmlService.ignoreReply(replyId = replyId, once = once)
        topicMemoryCache.invalidate(topicId)
        return result
    }

    override suspend fun fadeTopic(topicId: String, fadePathOrUrl: String): TopicPage {
        val result = htmlService.fadeTopic(fadePathOrUrl = fadePathOrUrl, topicId = topicId)
        topicMemoryCache.invalidate(topicId)
        return result
    }

    override suspend fun stickyTopic(topicId: String, stickyPathOrUrl: String): TopicPage {
        val result = htmlService.stickyTopic(stickyPathOrUrl = stickyPathOrUrl, topicId = topicId)
        topicMemoryCache.invalidate(topicId)
        return result
    }

    override suspend fun reportTopic(topicId: String, reportPathOrUrl: String): Boolean {
        val result = htmlService.reportTopic(reportPathOrUrl = reportPathOrUrl)
        topicMemoryCache.invalidate(topicId)
        return result
    }

    override suspend fun voteTopic(topicId: String, votePathOrUrl: String): Boolean {
        val resolvedUrl = resolveUrl(votePathOrUrl)
        val request = Request.Builder()
            .url(resolvedUrl)
            .get()
            .header("Referer", "${V2exConstants.BASE_URL}/t/$topicId")
            .build()
        val success = executeCall(apiClient.newCall(request)).use { it.isSuccessful }
        topicMemoryCache.invalidate(topicId)
        return success
    }

    private suspend fun executeCall(call: Call): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response)
                    } else {
                        response.close()
                    }
                }
            },
        )
    }

    private fun resolveUrl(pathOrUrl: String): String {
        val trimmed = pathOrUrl.trim()
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("/") -> "${V2exConstants.BASE_URL}$trimmed"
            else -> "${V2exConstants.BASE_URL}/$trimmed"
        }
    }
}
