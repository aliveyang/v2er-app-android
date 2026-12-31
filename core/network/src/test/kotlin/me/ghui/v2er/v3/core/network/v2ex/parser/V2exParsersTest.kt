package me.ghui.v2er.v3.core.network.v2ex.parser

import me.ghui.v2er.v3.core.model.AuthResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V2exParsersTest {

    @Test
    fun feedParser_parsesNewsPageAndUnreadCount() {
        val html = """
            <html><body><div id="Wrapper">
              <input type="button" class="super special button" value="3 条未读提醒" />
              <div class="cell item">
                <table><tr>
                  <td><a href="/member/alice"><img src="//cdn.v2ex.com/avatar/1_normal.png" /></a></td>
                  <td>
                    <span class="item_title"><a href="/t/100123#reply42">Kotlin 2.1 发布体验</a></span>
                    <span class="small fade">
                      <a class="node" href="/go/kotlin">Kotlin</a>
                      &nbsp;•&nbsp; <strong><a href="/member/alice">alice</a></strong>
                      &nbsp;•&nbsp; 5 分钟前 &nbsp;•&nbsp; 最后回复来自 <strong><a href="/member/bob">bob</a></strong>
                    </span>
                  </td>
                  <td><a class="count_livid" href="/t/100123#reply42">42</a></td>
                </tr></table>
              </div>
              <a class="page_normal" href="/recent?p=2">2</a>
            </div></body></html>
        """.trimIndent()

        val page = FeedParser.parseNewsPage(html, page = 1)
        assertEquals(3, page.unreadCount)
        assertFalse(page.isTwoStepRequired)
        assertTrue(page.hasMore)
        assertEquals(1, page.items.size)

        val item = page.items.first()
        assertEquals("100123", item.id)
        assertEquals("Kotlin 2.1 发布体验", item.title)
        assertEquals("alice", item.authorName)
        assertEquals("https://cdn.v2ex.com/avatar/1_large.png", item.authorAvatar)
        assertEquals("kotlin", item.nodeName)
        assertEquals("Kotlin", item.nodeTitle)
        assertEquals(42, item.replyCount)
        assertEquals("bob", item.lastReplyAuthor)
    }

    @Test
    fun feedParser_parsesXnaAndNodeNavAndStarredNodes() {
        val xnaHtml = """
            <div id="Wrapper">
              <div class="xna-entry">
                <div class="xna-entry-avatar-container"><img class="avatar" src="//cdn.v2ex.com/a_mini.png" /></div>
                <div class="xna-entry-title"><a class="topic-link" href="https://example.com/post">Android 14 Guide</a></div>
                <span class="xna-entry-source"><a href="#">TechBlog</a></span>
                <span class="xna-source-author"><a href="#">dev</a></span>
                <span class="xna-entry-date">2 小时前</span>
              </div>
            </div>
        """.trimIndent()
        val xna = FeedParser.parseXnaPage(xnaHtml, page = 1)
        assertEquals(1, xna.items.size)
        assertFalse(xna.hasMore)
        assertEquals("Android 14 Guide", xna.items[0].title)
        assertEquals("TechBlog", xna.items[0].source)

        val planesHtml = """
            <div class="box">
              <div class="header">技术 <span class="fr">10 nodes</span></div>
              <div class="inner">
                <a class="item_node" href="/go/android">Android</a>
                <a class="item_node" href="/go/kotlin">Kotlin</a>
              </div>
            </div>
        """.trimIndent()
        val nav = FeedParser.parseNodeNav(planesHtml)
        assertEquals(1, nav.size)
        assertEquals("技术", nav[0].category)
        assertEquals(2, nav[0].nodes.size)
        assertEquals("android", nav[0].nodes[0].name)

        val starNodesHtml = """
            <div id="my-nodes">
              <a class="fav-node" href="/go/python">
                <img src="//cdn.v2ex.com/nav/python_normal.png" />
                <span class="fav-node-name">Python<span class="fade f12">1234</span></span>
              </a>
            </div>
        """.trimIndent()
        val starredNodes = FeedParser.parseStarredNodes(starNodesHtml)
        assertEquals(1, starredNodes.size)
        assertEquals("python", starredNodes[0].name)
        assertEquals("Python", starredNodes[0].title)
        assertEquals(1234, starredNodes[0].topicCount)
    }

    @Test
    fun topicParser_parsesDetailAppendicesRepliesAndActionState() {
        val html = """
            <html><head>
              <meta property="og:url" content="https://www.v2ex.com/t/999888" />
            </head><body>
            <div id="Wrapper"><div class="content">
              <div class="box">
                <div class="header">
                  <div class="fr"><a href="/member/opuser"><img class="avatar" src="//cdn.v2ex.com/op_normal.png" /></a></div>
                  <a href="/go/android">Android</a>
                  <h1>Compose Material 3 迁移笔记</h1>
                  <small class="gray">By <a href="/member/opuser">opuser</a> at 10 分钟前 · 256 次点击</small>
                  <a class="op" href="/append/topic/999888">APPEND</a>
                </div>
                <div class="cell"><div class="topic_content"><p>正文内容</p></div></div>
                <div class="subtle">
                  <span class="fade">第 1 条附言 · 5 分钟前</span>
                  <div class="topic_content">补充说明</div>
                </div>
                <div class="inner">
                  <a href="/unfavorite/topic/999888?t=abc123">取消收藏</a>
                  <div id="topic_thank">感谢已发送</div>
                  <a onclick="if (confirm('确认报告？')) { location.href = '/report/topic/999888?t=abc123'; }">报告</a>
                  <a onclick="if (confirm('下沉？')) { location.href = '/fade/topic/999888?t=abc123'; }">下沉</a>
                  <a onclick="if (confirm('置顶？')) { location.href = '/sticky/topic/999888?t=abc123'; }">置顶</a>
                </div>
              </div>
              <div class="box">
                <div class="cell"><span class="gray">2 条回复</span></div>
                <div id="r_5001" class="cell">
                  <img class="avatar" src="//cdn.v2ex.com/r1_mini.png" />
                  <strong><a class="dark" href="/member/replier1">replier1</a></strong>
                  <span class="fade small">3 分钟前</span>
                  <span class="small fade"><img src="/heart.png" /> 5</span>
                  <span class="no">1</span>
                  <div class="thank_area thanked">感谢已发送</div>
                  <div class="reply_content">写得很好！</div>
                </div>
                <div id="r_5002" class="cell">
                  <img class="avatar" src="//cdn.v2ex.com/op_normal.png" />
                  <strong><a class="dark" href="/member/opuser">opuser</a></strong>
                  <span class="fade small">1 分钟前</span>
                  <span class="no">2</span>
                  <div class="reply_content">谢谢支持</div>
                </div>
                <span class="page_current">1</span>
                <a class="page_normal" href="/t/999888?p=2">2</a>
              </div>
              <form method="post"><input type="hidden" name="once" value="77889" /></form>
            </div></div></body></html>
        """.trimIndent()

        val page = TopicParser.parseTopicPage(html)
        assertEquals("999888", page.detail.id)
        assertEquals("Compose Material 3 迁移笔记", page.detail.title)
        assertEquals("opuser", page.detail.authorName)
        assertEquals("android", page.detail.nodeName)
        assertEquals(256, page.detail.viewCount)
        assertEquals(2, page.detail.replyCount)
        assertTrue(page.detail.contentHtml.contains("正文内容"))
        assertEquals(1, page.detail.appendices.size)
        assertEquals("补充说明", page.detail.appendices[0].contentHtml)

        assertEquals("77889", page.actionState.once)
        assertEquals("abc123", page.actionState.tParam)
        assertTrue(page.actionState.isStarred)
        assertTrue(page.actionState.isThanked)
        assertTrue(page.actionState.canAppend)
        assertEquals("/unfavorite/topic/999888?t=abc123", page.actionState.unstarUrl)
        assertNull(page.actionState.starUrl)
        assertEquals("/report/topic/999888?t=abc123", page.actionState.reportUrl)
        assertEquals("/fade/topic/999888?t=abc123", page.actionState.fadeUrl)
        assertEquals("/sticky/topic/999888?t=abc123", page.actionState.stickyUrl)

        assertEquals(1, page.currentPage)
        assertEquals(2, page.totalPages)
        assertEquals(2, page.replies.size)

        val r1 = page.replies[0]
        assertEquals("5001", r1.id)
        assertEquals(1, r1.floor)
        assertEquals("replier1", r1.authorName)
        assertEquals(5, r1.thanksCount)
        assertTrue(r1.isThanked)
        assertFalse(r1.isOp)

        val r2 = page.replies[1]
        assertEquals("5002", r2.id)
        assertEquals(2, r2.floor)
        assertTrue(r2.isOp)
    }

    @Test
    fun authParser_parsesLoginParamAndThreeLoginStates() {
        val signinHtml = """
            <form method="post" action="/signin">
              <input type="text" class="sl" name="u_field_hash" autofocus="autofocus" />
              <input type="password" class="sl" name="p_field_hash" />
              <input type="text" class="sl" name="c_field_hash" placeholder="请输入验证码" />
              <input type="hidden" name="once" value="54321" />
            </form>
        """.trimIndent()
        val param = AuthParser.parseLoginParam(signinHtml)
        assertTrue(param.isValid)
        assertEquals("u_field_hash", param.usernameField)
        assertEquals("p_field_hash", param.passwordField)
        assertEquals("c_field_hash", param.captchaField)
        assertEquals("54321", param.once)
        assertTrue(param.needsCaptcha)

        val twoFactorHtml = """
            <form method="post" action="/2fa">
              <table><tr><td>你的 V2EX 账号已经开启了两步验证</td></tr></table>
              <input type="hidden" name="once" value="99112" />
            </form>
        """.trimIndent()
        val twoFactor = AuthParser.parseLoginResponse(twoFactorHtml, "https://edge.v2ex.com/2fa")
        assertTrue(twoFactor is AuthResult.TwoFactorRequired)
        assertEquals("99112", (twoFactor as AuthResult.TwoFactorRequired).once)

        val errorHtml = """
            <div class="problem">请解决以下问题然后再提交：<ul><li>验证码不正确</li></ul></div>
            $signinHtml
        """.trimIndent()
        val error = AuthParser.parseLoginResponse(errorHtml, "https://edge.v2ex.com/signin")
        assertTrue(error is AuthResult.Error)
        assertTrue((error as AuthResult.Error).message.contains("验证码不正确"))
        assertNotNull(error.loginParam)

        val successHtml = """
            <div id="Top"><a href="/member/v2user">v2user</a></div>
            <img src="//cdn.v2ex.com/avatar/v2_normal.png" />
            <div class="cell"><input type="button" onclick="location.href = '/balance';" /></div>
        """.trimIndent()
        val success = AuthParser.parseLoginResponse(successHtml, "https://www.v2ex.com/mission/daily")
        assertTrue(success is AuthResult.Success)
        assertEquals("v2user", (success as AuthResult.Success).session?.username)
    }

    @Test
    fun nodeParser_parsesTopicsAndThousandSeparatorCount() {
        val html = """
            <div id="Wrapper">
              <span class="topic-count"><strong>12,345</strong></span>
              <a href="/unfavorite/node/12?once=88110">取消收藏</a>
              <div class="box">
                <div class="cell">
                  <table><tr>
                    <td><img class="avatar" src="//cdn.v2ex.com/a_mini.png" /></td>
                    <td>
                      <span class="item_title"><a href="/t/777111#reply3">Node Topic</a></span>
                      <span class="small fade"><strong>alice</strong> • 10 分钟前</span>
                    </td>
                    <td><a class="count_livid">3</a></td>
                  </tr></table>
                </div>
              </div>
            </div>
        """.trimIndent()

        val nodePage = NodeParser.parseNodeTopicPage(html, nodeName = "python", page = 1)
        assertEquals(12345, nodePage.totalTopics)
        assertTrue(nodePage.isStarred)
        assertEquals("88110", nodePage.once)
        assertEquals(1, nodePage.items.size)
        assertEquals("777111", nodePage.items[0].id)
        assertEquals("alice", nodePage.items[0].authorName)
        assertEquals("10 分钟前", nodePage.items[0].lastReplyTime)
    }

    @Test
    fun userParser_parsesProfileAndDailyCheckIn() {
        val profileHtml = """
            <div id="Wrapper">
              <div class="box">
                <table><tr>
                  <td><img class="avatar" src="//cdn.v2ex.com/u_normal.png" /></td>
                  <td valign="top">
                    <h1>ghui</h1>
                    <span class="gray">V2EX 第 161290 号会员</span>
                    <strong class="online">ONLINE</strong>
                  </td>
                  <td>
                    <div class="fr">
                      <input type="button" value="取消特别关注" onclick="if (confirm('取消？')) { location.href = '/unfollow/161290?once=11111'; }" />
                      <input type="button" value="Block" onclick="if (confirm('屏蔽？')) { location.href = '/block/161290?t=22222'; }" />
                    </div>
                  </td>
                </tr></table>
              </div>
              <div class="box">
                <div class="cell_tabs"></div>
                <div class="cell item">
                  <span class="item_title"><a href="/t/555111">My Topic</a></span>
                  <a class="node" href="/go/v2ex">V2EX</a>
                  <strong><a href="/member/ghui">ghui</a></strong>
                  <span class="small fade">昨天</span>
                  <a class="count_livid">9</a>
                </div>
              </div>
              <div class="box">
                <div class="dock_area">
                  <span class="fade">2 小时前</span>
                  <span class="gray">回复了 <a href="/t/555222#reply1">Other Topic</a></span>
                </div>
                <div class="inner"><div class="reply_content">不错！</div></div>
              </div>
            </div>
        """.trimIndent()

        val profile = UserParser.parseUserProfile(profileHtml)
        assertEquals("ghui", profile.username)
        assertTrue(profile.isOnline)
        assertTrue(profile.isFollowed)
        assertFalse(profile.isBlocked)
        assertEquals("/unfollow/161290?once=11111", profile.followUrl)
        assertEquals("/block/161290?t=22222", profile.blockUrl)
        assertEquals(1, profile.topics.size)
        assertEquals("555111", profile.topics[0].id)
        assertEquals(1, profile.replies.size)
        assertEquals("555222", profile.replies[0].topicId)
        assertEquals("不错！", profile.replies[0].contentHtml)

        val dailyHtml = """
            <div id="Top"><a href="/member/ghui">ghui</a></div>
            <img src="//cdn.v2ex.com/avatar/1_normal.png" />
            <h1>每日登录奖励</h1>
            <div class="cell">已连续登录 42 天</div>
            <div class="cell"><input type="button" onclick="location.href = '/mission/daily/redeem?once=84830';" /></div>
        """.trimIndent()
        val daily = UserParser.parseDailyCheckIn(dailyHtml)
        assertEquals("ghui", daily.username)
        assertEquals(42, daily.consecutiveDays)
        assertFalse(daily.hasCheckedIn)
        assertEquals("84830", daily.once)
    }

    @Test
    fun topicParser_extractsRefreshedOnceFromThankJson() {
        assertEquals(
            "new-once",
            TopicParser.extractOnceFromJson("""{"success":true,"once":"new-once"}"""),
        )
        assertNull(TopicParser.extractOnceFromJson("""{"success":true}"""))
        assertNull(TopicParser.extractOnceFromJson("""{"once":""}"""))
        assertNull(TopicParser.extractOnceFromJson("<html><input name=once value=x></html>"))
    }

    @Test
    fun paginationHasMore_usesServerTotalWhenKnownAndFallbackOtherwise() {
        val itemHtml = (1..20).joinToString("\n") { idx ->
            """
            <div class="cell item">
              <span class="item_title"><a href="/t/$idx">Topic $idx</a></span>
              <strong><a href="/member/alice">alice</a></strong>
              <a class="node" href="/go/tech">技术</a>
              <a class="count_livid" href="/t/$idx">1</a>
              <span class="small fade">1 小时前</span>
            </div>
            """.trimIndent()
        }
        val starredWithSmallTotal = """
            <div id="Wrapper">
              <div class="fr f12"><strong class="gray">5</strong></div>
              $itemHtml
            </div>
        """.trimIndent()
        assertFalse(FeedParser.parseStarredTopics(starredWithSmallTotal, page = 1).hasMore)

        val followingWithSmallTotal = starredWithSmallTotal
        assertFalse(FeedParser.parseFollowingTopics(followingWithSmallTotal, page = 1).hasMore)

        val nodeItems = (1..20).joinToString("\n") { idx ->
            """
            <div class="cell">
              <table><tr><td>
                <span class="item_title"><a href="/t/$idx">Topic $idx</a></span>
              </td></tr></table>
            </div>
            """.trimIndent()
        }
        val nodeHtml = """
            <div id="Wrapper">
              <span class="topic-count"><strong>12</strong></span>
              <div class="box">$nodeItems</div>
            </div>
        """.trimIndent()
        assertFalse(NodeParser.parseNodeTopicPage(nodeHtml, nodeName = "tech", page = 1).hasMore)

        val notifItems = (1..20).joinToString("\n") { idx ->
            """<div class="cell" id="n_$idx"><a href="/member/bob"><strong>bob</strong></a></div>"""
        }
        val notifHtml = """
            <div id="Main"><div class="box">
              <div class="header"><div class="fr f12"><strong>12</strong></div></div>
              $notifItems
            </div></div>
        """.trimIndent()
        assertFalse(NotificationParser.parseNotificationPage(notifHtml, page = 1).hasMore)

        val unknownTotalHtml = """
            <div id="Wrapper">
              $itemHtml
            </div>
        """.trimIndent()
        assertTrue(FeedParser.parseStarredTopics(unknownTotalHtml, page = 1).hasMore)
        assertTrue(FeedParser.parseFollowingTopics(unknownTotalHtml, page = 1).hasMore)
    }

    @Test
    fun userParser_dailyCheckInRestrictsUsernameToTopBarOrHeader() {
        val html = """
            <div id="Wrapper">
              <div class="cell"><a href="/member/other">other</a></div>
              <div id="Top"><a href="/member/alice">alice</a></div>
              <h1>每日登录奖励</h1>
            </div>
        """.trimIndent()
        assertEquals("alice", UserParser.parseDailyCheckIn(html).username)
    }

    @Test
    fun notificationAndEditorParsers_parseExpectedFields() {
        val notifHtml = """
            <div id="Main"><div class="box">
              <div class="header"><div class="fr f12"><strong>15</strong></div></div>
              <div class="cell" id="n_3001">
                <a href="/member/bob"><img src="//cdn.v2ex.com/b_mini.png" /></a>
                <span class="fade"><a href="/member/bob"><strong>bob</strong></a> 在 <a href="/t/888999#reply5">测试帖子</a> 里回复了你</span>
                <span class="snow">1 分钟前</span>
                <div class="payload">@alice 你好</div>
              </div>
            </div></div>
        """.trimIndent()
        val notifPage = NotificationParser.parseNotificationPage(notifHtml)
        assertEquals(15, notifPage.totalCount)
        assertEquals(1, notifPage.items.size)
        assertEquals("3001", notifPage.items[0].id)
        assertEquals("bob", notifPage.items[0].senderName)
        assertEquals("888999", notifPage.items[0].topicId)
        assertEquals("@alice 你好", notifPage.items[0].contentHtml)

        val createHtml = """
            <div id="Wrapper">
              <input type="hidden" name="once" value="66778" />
              <a class="node" href="javascript:chooseNode('android')">Android</a>
              <a class="node" href="javascript:chooseNode('qna')">问与答</a>
            </div>
        """.trimIndent()
        val createPage = EditorParser.parseCreateTopicPage(createHtml)
        assertTrue(createPage.isValid)
        assertEquals("66778", createPage.once)
        assertEquals(listOf("android", "qna"), createPage.hotNodeIds)
    }
}
