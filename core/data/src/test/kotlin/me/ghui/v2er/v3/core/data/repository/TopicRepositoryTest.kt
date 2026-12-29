package me.ghui.v2er.v3.core.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.data.cache.CacheEpochManager
import me.ghui.v2er.v3.core.data.cache.DiskSnapshotCache
import me.ghui.v2er.v3.core.data.cache.FeedMemoryCache
import me.ghui.v2er.v3.core.data.cache.TopicMemoryCache
import me.ghui.v2er.v3.core.data.preferences.HistoryDataStore
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import java.io.File
import java.nio.file.Files
import me.ghui.v2er.v3.core.network.client.NetworkConfigProvider
import me.ghui.v2er.v3.core.network.v2ex.V2exHtmlService
import me.ghui.v2er.v3.core.network.v2ex.V2exJsonService
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TopicRepositoryTest {

    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = OkHttpClient.Builder().build()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun sampleTopicHtml(topicId: String, title: String): String = """
        <html>
          <head><meta property="og:url" content="https://www.v2ex.com/t/$topicId" /></head>
          <body>
            <div id="Wrapper">
              <div class="box">
                <div class="header">
                  <h1>$title</h1>
                  <small class="gray"><a href="/member/alice">alice</a> · 1 小时前</small>
                  <a href="/go/android">Android</a>
                </div>
                <div class="topic_content">Hello World</div>
                <input type="hidden" name="once" value="99887" />
              </div>
            </div>
          </body>
        </html>
    """.trimIndent()

    @Test
    fun fetchTopic_cachesTopic_andMutationsInvalidateOnlyTargetTopic() = runTest {
        val baseUrl = server.url("/").toString().trimEnd('/')
        val configProvider = NetworkConfigProvider { NetworkExitConfig() }
        val htmlService = V2exHtmlService(client = client, baseUrl = baseUrl, loginBaseUrl = baseUrl)
        val jsonService = V2exJsonService(
            client = client,
            json = json,
            configProvider = configProvider,
            baseUrl = baseUrl,
        )
        val epochManager = CacheEpochManager()
        val topicCache = TopicMemoryCache(epochManager)
        val feedCache = FeedMemoryCache(epochManager)
        val tempDir = Files.createTempDirectory("topic_repo_test").toFile()
        val diskCache = DiskSnapshotCache(tempDir, json)
        val historyStore = HistoryDataStore(
            dataStore = PreferenceDataStoreFactory.create(produceFile = { File(tempDir, "history.preferences_pb") }),
            json = json,
        )
        val repository = DefaultTopicRepository(
            htmlService = htmlService,
            jsonService = jsonService,
            topicMemoryCache = topicCache,
            feedMemoryCache = feedCache,
            diskSnapshotCache = diskCache,
            historyDataStore = historyStore,
            cacheEpochManager = epochManager,
        )

        // Fetch two topics -> both cached
        server.enqueue(MockResponse().setBody(sampleTopicHtml("1001", "Topic One")))
        server.enqueue(MockResponse().setBody(sampleTopicHtml("1002", "Topic Two")))

        val fetched1 = repository.fetchTopic("1001", page = 1)
        val fetched2 = repository.fetchTopic("1002", page = 1)

        assertEquals("Topic One", fetched1.detail.title)
        assertEquals("Topic Two", fetched2.detail.title)
        assertNotNull(repository.getCachedTopic("1001", 1))
        assertNotNull(repository.getCachedTopic("1002", 1))

        // Star topic 1001 -> invalidates 1001, keeps 1002
        server.enqueue(MockResponse().setBody(sampleTopicHtml("1001", "Topic One Starred")))
        repository.starTopic("1001", once = "99887")
        assertNull(repository.getCachedTopic("1001", 1))
        assertNotNull(repository.getCachedTopic("1002", 1))

        // Re-cache 1001, then thankTopic -> invalidates 1001
        server.enqueue(MockResponse().setBody(sampleTopicHtml("1001", "Topic One")))
        repository.fetchTopic("1001", page = 1)
        assertNotNull(repository.getCachedTopic("1001", 1))

        server.enqueue(MockResponse().setBody("""{"success":true}"""))
        server.enqueue(MockResponse().setBody("""<a href="/balance">100</a>"""))
        val thankResult = repository.thankTopic("1001", once = "99887")
        assertTrue(thankResult.success)
        assertNull(repository.getCachedTopic("1001", 1))
        assertNotNull(repository.getCachedTopic("1002", 1))

        // Re-cache 1001, then voteTopic -> invalidates 1001
        server.enqueue(MockResponse().setBody(sampleTopicHtml("1001", "Topic One")))
        repository.fetchTopic("1001", page = 1)
        assertNotNull(repository.getCachedTopic("1001", 1))

        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        val voted = repository.voteTopic("1001", "$baseUrl/up/topic/1001?t=abc")
        assertTrue(voted)
        assertNull(repository.getCachedTopic("1001", 1))
    }

    @Test
    fun fetchTopic_prefersHtmlForActionState_andFallsBackToApiV2OnError() = runTest {
        val baseUrl = server.url("/").toString().trimEnd('/')
        val configProvider = NetworkConfigProvider {
            NetworkExitConfig(v2exApiV2Token = "test-bearer-token")
        }
        val htmlService = V2exHtmlService(client = client, baseUrl = baseUrl, loginBaseUrl = baseUrl)
        val jsonService = V2exJsonService(
            client = client,
            json = json,
            configProvider = configProvider,
            baseUrl = baseUrl,
        )
        val epochManager = CacheEpochManager()
        val topicCache = TopicMemoryCache(epochManager)
        val feedCache = FeedMemoryCache(epochManager)
        val tempDir = Files.createTempDirectory("topic_repo_test").toFile()
        val diskCache = DiskSnapshotCache(tempDir, json)
        val historyStore = HistoryDataStore(
            dataStore = PreferenceDataStoreFactory.create(produceFile = { File(tempDir, "history.preferences_pb") }),
            json = json,
        )
        val repository = DefaultTopicRepository(
            htmlService = htmlService,
            jsonService = jsonService,
            topicMemoryCache = topicCache,
            feedMemoryCache = feedCache,
            diskSnapshotCache = diskCache,
            historyDataStore = historyStore,
            cacheEpochManager = epochManager,
        )

        // 1. HTML succeeds first (preserving once/action metadata)
        server.enqueue(MockResponse().setBody(sampleTopicHtml("2002", "HTML Primary Topic")))

        val htmlPage = repository.fetchTopic("2002", page = 1)
        assertEquals("HTML Primary Topic", htmlPage.detail.title)
        assertNotNull(repository.getCachedTopic("2002", 1))

        // 2. HTML fails with 500 -> falls back to API v2 when token is configured
        server.enqueue(MockResponse().setResponseCode(500).setBody("Internal Server Error"))
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "success": true,
                  "result": {
                    "id": 2001,
                    "title": "API v2 Fallback Topic",
                    "content_rendered": "<p>From V2</p>",
                    "replies": 1,
                    "member": {"id": 1, "username": "bob", "avatar": ""},
                    "node": {"id": 2, "name": "android", "title": "Android"}
                  }
                }
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "success": true,
                  "result": [
                    {"id": 9001, "content_rendered": "<p>Nice</p>", "created": 1700000000, "member": {"id": 3, "username": "carol", "avatar": ""}}
                  ]
                }
                """.trimIndent(),
            ),
        )

        val v2Page = repository.fetchTopic("2001", page = 1)
        assertEquals("API v2 Fallback Topic", v2Page.detail.title)
        assertEquals(1, v2Page.replies.size)
        assertNotNull(repository.getCachedTopic("2001", 1))
    }
}
