package me.ghui.v2er.v3.feature.editor

import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.ghui.v2er.v3.core.data.preferences.TopicDraft
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.data.repository.EditorRepository
import me.ghui.v2er.v3.core.data.repository.ImgurRepository
import me.ghui.v2er.v3.core.data.repository.NodeRepository
import me.ghui.v2er.v3.core.model.AppendTopicPage
import me.ghui.v2er.v3.core.model.AuthResult
import me.ghui.v2er.v3.core.model.CreateTopicPage
import me.ghui.v2er.v3.core.model.DailyCheckInInfo
import me.ghui.v2er.v3.core.model.ImgurUploadItem
import me.ghui.v2er.v3.core.model.LoginParam
import me.ghui.v2er.v3.core.model.NodeDetail
import me.ghui.v2er.v3.core.model.NodeOption
import me.ghui.v2er.v3.core.model.NodeTopicPage
import me.ghui.v2er.v3.core.model.TopicDetail
import me.ghui.v2er.v3.core.model.TopicPage
import me.ghui.v2er.v3.core.model.UserSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CreateTopicViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var editorRepo: FakeEditorRepo
    private lateinit var nodeRepo: FakeNodeRepo
    private lateinit var imgurRepo: FakeImgurRepo
    private lateinit var authRepo: FakeAuthRepo

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        editorRepo = FakeEditorRepo()
        nodeRepo = FakeNodeRepo()
        imgurRepo = FakeImgurRepo()
        authRepo = FakeAuthRepo()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `initializes page, restores draft, and applies initialNodeName`() = runTest {
        editorRepo.savedDraft.value = TopicDraft(
            title = "Draft Title",
            content = "Draft Body",
            nodeName = "share",
        )
        nodeRepo.nodes = listOf(
            NodeOption(id = "android", text = "Android", topicsCount = 100),
            NodeOption(id = "share", text = "分享发现", topicsCount = 200),
        )
        editorRepo.createPage = CreateTopicPage(
            once = "create_once_1",
            hotNodeIds = listOf("android"),
        )

        val vm = createViewModel()
        vm.initialize(initialNodeName = "android")
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals("Draft Title", state.title)
        assertEquals("Draft Body", state.content)
        assertEquals("android", state.selectedNodeName)
        assertEquals("Android", state.selectedNodeTitle)
        assertEquals("create_once_1", state.once)
        assertEquals(1, state.hotNodes.size)
        assertTrue(state.canSubmit)
    }

    @Test
    fun `shows banned state and blocks submission when banned`() = runTest {
        editorRepo.createPage = CreateTopicPage(
            once = "once_1",
            isBanned = true,
            bannedMessage = "新注册账号暂不可发帖",
        )

        val vm = createViewModel()
        vm.initialize()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.isBanned)
        assertFalse(state.canSubmit)

        vm.events.test {
            vm.submitTopic()
            val event = awaitItem() as CreateTopicUiEvent.ShowSnackbar
            assertEquals("新注册账号暂不可发帖", event.message)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(0, editorRepo.createCallCount)
    }

    @Test
    fun `node search filters nodes and draft auto-saves on edit`() = runTest {
        nodeRepo.nodes = listOf(
            NodeOption(id = "android", text = "Android"),
            NodeOption(id = "kotlin", text = "Kotlin"),
            NodeOption(id = "apple", text = "Apple"),
        )
        val vm = createViewModel()
        vm.initialize()
        advanceUntilIdle()

        vm.updateNodeSearchQuery("kot")
        assertEquals(listOf("kotlin"), vm.uiState.value.filteredNodes.map { it.id })

        vm.selectNode(NodeOption(id = "kotlin", text = "Kotlin"))
        vm.updateTitle("Hello Kotlin")
        vm.updateContent("Compose is great")
        advanceTimeBy(400)
        advanceUntilIdle()

        assertEquals("Hello Kotlin", editorRepo.savedDraft.value.title)
        assertEquals("Compose is great", editorRepo.savedDraft.value.content)
        assertEquals("kotlin", editorRepo.savedDraft.value.nodeName)
    }

    @Test
    fun `submitting topic clears draft and emits TopicCreated`() = runTest {
        editorRepo.createPage = CreateTopicPage(once = "once_valid")
        editorRepo.createdTopicId = "987654"
        nodeRepo.nodes = listOf(NodeOption(id = "android", text = "Android"))

        val vm = createViewModel()
        vm.initialize(initialNodeName = "android")
        advanceUntilIdle()

        vm.updateTitle("My New Topic")
        vm.updateContent("Topic body")
        advanceTimeBy(400)
        advanceUntilIdle()

        vm.events.test {
            vm.submitTopic()
            advanceUntilIdle()
            val event = awaitItem()
            assertEquals(CreateTopicUiEvent.TopicCreated("987654"), event)
            cancelAndIgnoreRemainingEvents()
        }

        assertEquals(1, editorRepo.createCallCount)
        assertTrue(editorRepo.savedDraft.value.isEmpty)
    }

    @Test
    fun `uploading image appends link to content`() = runTest {
        val vm = createViewModel()
        vm.initialize()
        advanceUntilIdle()

        vm.uploadImage(byteArrayOf(1, 2, 3), "pic.png", "image/png")
        advanceUntilIdle()

        assertTrue(vm.uiState.value.content.contains("https://i.imgur.com/editor.png"))
    }

    private fun createViewModel(): CreateTopicViewModel = CreateTopicViewModel(
        editorRepository = editorRepo,
        nodeRepository = nodeRepo,
        imgurRepository = imgurRepo,
        authRepository = authRepo,
    )
}

private class FakeEditorRepo : EditorRepository {
    val savedDraft = MutableStateFlow(TopicDraft())
    override val topicDraft: Flow<TopicDraft> = savedDraft
    var createPage = CreateTopicPage(once = "once_default")
    var createdTopicId = "1001"
    var createCallCount = 0

    override suspend fun getCreateTopicPage(): CreateTopicPage = createPage

    override suspend fun createTopic(
        title: String,
        content: String,
        nodeName: String,
        once: String,
    ): TopicPage {
        createCallCount++
        return TopicPage(detail = TopicDetail(id = createdTopicId, title = title, nodeName = nodeName))
    }

    override suspend fun getAppendTopicPage(topicId: String): AppendTopicPage = AppendTopicPage(once = "once")
    override suspend fun appendTopic(topicId: String, content: String, once: String): TopicPage =
        TopicPage(detail = TopicDetail(id = topicId, title = "t"))
    override fun getReplyDraft(topicId: String): Flow<String> = flowOf("")
    override suspend fun saveReplyDraft(topicId: String, content: String) = Unit
    override suspend fun clearReplyDraft(topicId: String) = Unit
    override suspend fun saveTopicDraft(title: String, content: String, nodeName: String) {
        savedDraft.value = TopicDraft(title = title, content = content, nodeName = nodeName)
    }
    override suspend fun clearTopicDraft() {
        savedDraft.value = TopicDraft()
    }
}

private class FakeNodeRepo : NodeRepository {
    var nodes: List<NodeOption> = emptyList()
    override suspend fun getNodeDetail(nodeName: String, forceRefresh: Boolean): NodeDetail = NodeDetail(name = nodeName)
    override suspend fun getNodeTopics(nodeName: String, page: Int, forceRefresh: Boolean): NodeTopicPage = NodeTopicPage(nodeName = nodeName)
    override suspend fun getAllNodes(forceRefresh: Boolean): List<NodeOption> = nodes
    override suspend fun starNode(url: String, referer: String): Boolean = true
    override suspend fun ignoreNode(nodeId: String, once: String, nodeName: String): NodeTopicPage =
        NodeTopicPage(nodeName = nodeName)
    override suspend fun unignoreNode(nodeId: String, once: String, nodeName: String): NodeTopicPage =
        NodeTopicPage(nodeName = nodeName)
}

private class FakeImgurRepo : ImgurRepository {
    override val uploadHistory: Flow<List<ImgurUploadItem>> = flowOf(emptyList())
    override suspend fun uploadImage(bytes: ByteArray, fileName: String, mimeType: String): ImgurUploadItem =
        ImgurUploadItem(id = "img2", link = "https://i.imgur.com/editor.png")
    override suspend fun deleteUploadItem(id: String) = Unit
    override suspend fun clearHistory() = Unit
}

private class FakeAuthRepo : AuthRepository {
    override val session: Flow<UserSession?> = MutableStateFlow(UserSession(username = "tester", isLoggedIn = true))
    override fun captchaImageUrl(once: String): String = ""
    override suspend fun getLoginParam(): LoginParam = LoginParam("u", "p", "o")
    override suspend fun signIn(loginParam: LoginParam, username: String, password: String, captcha: String): AuthResult =
        AuthResult.Success()
    override suspend fun submitTwoFactor(once: String, code: String): AuthResult = AuthResult.Success()
    override suspend fun completeGoogleSignIn(): UserSession = UserSession(username = "tester")
    override suspend fun refreshDailyCheckIn(): DailyCheckInInfo = DailyCheckInInfo()
    override suspend fun redeemDailyCheckIn(once: String): DailyCheckInInfo = DailyCheckInInfo()
    override suspend fun logout() = Unit
}
