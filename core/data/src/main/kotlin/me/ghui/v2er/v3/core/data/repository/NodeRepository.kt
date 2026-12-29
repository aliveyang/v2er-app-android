package me.ghui.v2er.v3.core.data.repository

import kotlinx.coroutines.CancellationException
import me.ghui.v2er.v3.core.model.NodeDetail
import me.ghui.v2er.v3.core.model.NodeOption
import me.ghui.v2er.v3.core.model.NodeTopicPage
import me.ghui.v2er.v3.core.network.v2ex.V2exHtmlService
import me.ghui.v2er.v3.core.network.v2ex.V2exJsonService
import javax.inject.Inject
import javax.inject.Singleton

interface NodeRepository {
    suspend fun getNodeDetail(nodeName: String): NodeDetail
    suspend fun getNodeTopics(nodeName: String, page: Int = 1): NodeTopicPage
    suspend fun getAllNodes(): List<NodeOption>
    suspend fun starNode(url: String, referer: String = ""): Boolean
    suspend fun ignoreNode(nodeId: String, once: String, nodeName: String = ""): NodeTopicPage
    suspend fun unignoreNode(nodeId: String, once: String, nodeName: String = ""): NodeTopicPage
}

@Singleton
class DefaultNodeRepository @Inject constructor(
    private val htmlService: V2exHtmlService,
    private val jsonService: V2exJsonService,
) : NodeRepository {

    override suspend fun getNodeDetail(nodeName: String): NodeDetail {
        if (jsonService.hasApiV2Token()) {
            try {
                return jsonService.fetchNodeV2(nodeName)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Fall back to public v1 JSON endpoint
            }
        }
        return jsonService.fetchNodeDetail(nodeName)
    }

    override suspend fun getNodeTopics(nodeName: String, page: Int): NodeTopicPage {
        val safePage = page.coerceAtLeast(1)
        // HTML is primary so node star/ignore metadata (`once`, `favoriteUrl`, `nodeId`) is present.
        return try {
            htmlService.fetchNodeTopics(nodeName, safePage)
        } catch (e: CancellationException) {
            throw e
        } catch (htmlError: Exception) {
            if (jsonService.hasApiV2Token()) {
                val items = jsonService.fetchNodeTopicsV2(nodeName, safePage)
                NodeTopicPage(
                    nodeName = nodeName,
                    items = items,
                    page = safePage,
                    hasMore = items.size >= 20,
                )
            } else {
                throw htmlError
            }
        }
    }

    override suspend fun getAllNodes(): List<NodeOption> = jsonService.fetchAllNodeOptions()

    override suspend fun starNode(url: String, referer: String): Boolean =
        htmlService.starNode(favoritePathOrUrl = url)

    override suspend fun ignoreNode(
        nodeId: String,
        once: String,
        nodeName: String,
    ): NodeTopicPage = htmlService.ignoreNode(nodeId = nodeId, once = once, nodeName = nodeName)

    override suspend fun unignoreNode(
        nodeId: String,
        once: String,
        nodeName: String,
    ): NodeTopicPage = htmlService.unignoreNode(nodeId = nodeId, once = once, nodeName = nodeName)
}
