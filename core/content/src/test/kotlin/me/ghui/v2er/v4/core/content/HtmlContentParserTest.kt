package me.ghui.v2er.v4.core.content

import me.ghui.v2er.v4.core.forum.ContentBlock
import me.ghui.v2er.v4.core.forum.InlineSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlContentParserTest {

    // ------------------------------------------------------------------
    // 基础与空输入
    // ------------------------------------------------------------------

    @Test
    fun `blank html yields empty blocks`() {
        assertTrue(HtmlContentParser.parse("").isEmpty())
        assertTrue(HtmlContentParser.parse("   \n  ").isEmpty())
    }

    @Test
    fun `scripts styles and meta noise are stripped`() {
        val html = """
            <p>safe text</p>
            <script>alert('xss')</script>
            <style>.hidden { display: none; }</style>
            <div class="meta">1920×1080 123 KB</div>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)
        assertEquals(1, blocks.size)
        val paragraph = blocks.single() as ContentBlock.Paragraph
        assertEquals(listOf<InlineSpan>(InlineSpan.Text("safe text")), paragraph.spans)
        assertFalse(blocks.toString().contains("alert"))
        assertFalse(blocks.toString().contains("1920×1080"))
    }

    // ------------------------------------------------------------------
    // V2EX 典型正文
    // ------------------------------------------------------------------

    @Test
    fun `parses v2ex topic content with inline styles links mention image code and list`() {
        val html = """
            <div class="topic_content">
              <div class="markdown_body">
                <p>Hello <strong>bold</strong> and <em>italic</em> <a href="/member/alice">@alice</a>
                   see <a href="https://v2ex.com/t/1">topic</a></p>
                <p><img src="//i.v2ex.co/abc.png" alt="pic" width="800" height="600"></p>
                <pre><code class="language-python">print("hi")</code></pre>
                <ul>
                  <li>one</li>
                  <li>two
                    <ul><li>nested</li></ul>
                  </li>
                </ul>
                <blockquote>quoted text</blockquote>
              </div>
            </div>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html, baseUrl = "https://v2ex.com/t/123")

        // 段落：样式、mention、链接
        val paragraph = blocks[0] as ContentBlock.Paragraph
        val bold = paragraph.spans.firstOrNull { it is InlineSpan.Text && it.bold }
        assertEquals(InlineSpan.Text("bold", bold = true), bold)
        val italic = paragraph.spans.firstOrNull { it is InlineSpan.Text && it.italic }
        assertEquals(InlineSpan.Text("italic", italic = true), italic)
        val mention = paragraph.spans.filterIsInstance<InlineSpan.Mention>().single()
        assertEquals("alice", mention.username)
        assertEquals("@alice", mention.displayText)
        val link = paragraph.spans.filterIsInstance<InlineSpan.Link>().single()
        assertEquals("topic", link.text)
        assertEquals("https://v2ex.com/t/1", link.url)

        // 图片：协议相对地址补全 + 尺寸
        val image = blocks[1] as ContentBlock.Image
        assertEquals("https://i.v2ex.co/abc.png", image.url)
        assertEquals("pic", image.alt)
        assertEquals(800, image.width)
        assertEquals(600, image.height)

        // 代码块
        val code = blocks[2] as ContentBlock.CodeBlock
        assertEquals("print(\"hi\")", code.code)
        assertEquals("python", code.language)

        // 列表与嵌套列表
        val list = blocks[3] as ContentBlock.BulletList
        assertEquals(2, list.items.size)
        assertEquals(
            listOf<InlineSpan>(InlineSpan.Text("one")),
            (list.items[0].single() as ContentBlock.Paragraph).spans,
        )
        val secondItem = list.items[1]
        assertTrue(secondItem.any { it is ContentBlock.Paragraph })
        val nested = secondItem.filterIsInstance<ContentBlock.BulletList>().single()
        assertEquals(
            listOf<InlineSpan>(InlineSpan.Text("nested")),
            (nested.items.single().single() as ContentBlock.Paragraph).spans,
        )

        // 引用
        val quote = blocks[4] as ContentBlock.Quote
        assertNull(quote.author)
        assertNull(quote.floor)
        val quotedParagraph = quote.blocks.single() as ContentBlock.Paragraph
        assertEquals(listOf<InlineSpan>(InlineSpan.Text("quoted text")), quotedParagraph.spans)
    }

    @Test
    fun `parses headings inline formatting code deletion and divider`() {
        val html = """
            <h1>大标题</h1>
            <h3>小标题</h3>
            <p><code>x = 1</code> <del>old</del> <b>new</b> <em>em</em></p>
            <hr>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)

        val h1 = blocks[0] as ContentBlock.Heading
        assertEquals(1, h1.level)
        assertEquals(listOf<InlineSpan>(InlineSpan.Text("大标题")), h1.spans)

        val h3 = blocks[1] as ContentBlock.Heading
        assertEquals(3, h3.level)
        assertEquals(listOf<InlineSpan>(InlineSpan.Text("小标题")), h3.spans)

        val paragraph = blocks[2] as ContentBlock.Paragraph
        assertEquals(InlineSpan.Code("x = 1"), paragraph.spans[0])
        assertTrue(paragraph.spans.any { it is InlineSpan.Text && it.strikethrough && it.text == "old" })
        assertTrue(paragraph.spans.any { it is InlineSpan.Text && it.bold && it.text == "new" })
        assertTrue(paragraph.spans.any { it is InlineSpan.Text && it.italic && it.text == "em" })

        assertEquals(ContentBlock.Divider, blocks[3])
    }

    @Test
    fun `parses ordered list start attribute`() {
        val blocks = HtmlContentParser.parse(
            """<ol start="5"><li>five</li><li>six</li></ol>""",
        )
        val list = blocks.single() as ContentBlock.OrderedList
        assertEquals(5, list.start)
        assertEquals(2, list.items.size)
    }

    @Test
    fun `top level text with br becomes paragraph with newline`() {
        val blocks = HtmlContentParser.parse("line1<br>line2")
        val paragraph = blocks.single() as ContentBlock.Paragraph
        assertEquals(listOf<InlineSpan>(InlineSpan.Text("line1\nline2")), paragraph.spans)
    }

    @Test
    fun `plain text mentions are parsed but emails are not`() {
        val mentions = HtmlContentParser.parse("<p>联系 @alice 谢谢</p>")
            .single() as ContentBlock.Paragraph
        val mention = mentions.spans.filterIsInstance<InlineSpan.Mention>().single()
        assertEquals("alice", mention.username)
        assertEquals("@alice", mention.displayText)
        assertEquals("联系 ", (mentions.spans.first() as InlineSpan.Text).text)
        assertEquals(" 谢谢", (mentions.spans.last() as InlineSpan.Text).text)

        val email = HtmlContentParser.parse("<p>mail alice@example.com</p>")
            .single() as ContentBlock.Paragraph
        assertTrue(email.spans.filterIsInstance<InlineSpan.Mention>().isEmpty())
        assertEquals(listOf<InlineSpan>(InlineSpan.Text("mail alice@example.com")), email.spans)
    }

    // ------------------------------------------------------------------
    // Discourse Cooked HTML
    // ------------------------------------------------------------------

    @Test
    fun `parses discourse quote with author and floor`() {
        val html = """
            <aside class="quote" data-username="bob" data-post="3" data-topic="99">
              <div class="title">
                <img class="avatar" src="/user_avatar/example/bob/48.png">
                <a href="/u/bob">bob</a>: 引用内容
              </div>
              <blockquote>
                <p>原始内容</p>
                <aside class="quote" data-username="carol" data-post="2">
                  <div class="title">carol:</div>
                  <blockquote><p>嵌套引用</p></blockquote>
                </aside>
              </blockquote>
            </aside>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html, baseUrl = "https://linux.do/t/topic/1")
        val quote = blocks.single() as ContentBlock.Quote
        assertEquals("bob", quote.author)
        assertEquals(3, quote.floor)
        assertEquals(2, quote.blocks.size)

        val first = quote.blocks[0] as ContentBlock.Paragraph
        assertEquals(listOf<InlineSpan>(InlineSpan.Text("原始内容")), first.spans)

        val nested = quote.blocks[1] as ContentBlock.Quote
        assertEquals("carol", nested.author)
        assertEquals(2, nested.floor)
        assertEquals(
            listOf<InlineSpan>(InlineSpan.Text("嵌套引用")),
            (nested.blocks.single() as ContentBlock.Paragraph).spans,
        )
        // 头像不应被解析为图片块
        assertTrue(HtmlContentParser.extractImageUrls(blocks).isEmpty())
    }

    @Test
    fun `parses discourse quote author from title when data username missing`() {
        val html = """
            <aside class="quote" data-post="7">
              <div class="title"><a href="/u/dave">dave</a>: 原话</div>
              <blockquote><p>原话内容</p></blockquote>
            </aside>
        """.trimIndent()

        val quote = HtmlContentParser.parse(html).single() as ContentBlock.Quote
        assertEquals("dave", quote.author)
        assertEquals(7, quote.floor)
    }

    @Test
    fun `parses discourse details as collapsible`() {
        val html = """
            <details>
              <summary>展开更多</summary>
              <p>折叠内容</p>
              <ul><li>条目</li></ul>
            </details>
            <details open><summary>默认展开</summary><p>可见</p></details>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)
        assertEquals(2, blocks.size)

        val collapsed = blocks[0] as ContentBlock.Collapsible
        assertEquals("展开更多", collapsed.summary)
        assertFalse(collapsed.initiallyExpanded)
        assertEquals(2, collapsed.blocks.size)
        assertEquals(
            listOf<InlineSpan>(InlineSpan.Text("折叠内容")),
            (collapsed.blocks[0] as ContentBlock.Paragraph).spans,
        )
        assertTrue(collapsed.blocks[1] is ContentBlock.BulletList)

        val expanded = blocks[1] as ContentBlock.Collapsible
        assertEquals("默认展开", expanded.summary)
        assertTrue(expanded.initiallyExpanded)
    }

    @Test
    fun `parses discourse onebox as link card`() {
        val html = """
            <aside class="onebox allowlistedgeneric" data-onebox-src="https://example.com/post">
              <header class="source">
                <img class="site-icon" src="https://example.com/favicon.ico" width="32" height="32">
                <a href="https://example.com/post" target="_blank">Example</a>
              </header>
              <article class="onebox-body">
                <div class="aspect-image"><img src="https://example.com/thumb.jpg" class="thumbnail"></div>
                <h3><a href="https://example.com/post">示例标题</a></h3>
                <p>这是描述</p>
              </article>
            </aside>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)
        val card = blocks.single() as ContentBlock.LinkCard
        assertEquals("示例标题", card.title)
        assertEquals("https://example.com/post", card.url)
        assertEquals("这是描述", card.description)
        assertEquals("https://example.com/thumb.jpg", card.thumbnailUrl)
        // site-icon 不应作为独立图片块出现
        assertTrue(HtmlContentParser.extractImageUrls(blocks).isEmpty())
    }

    @Test
    fun `parses discourse lightbox image and filters meta badge and emoji`() {
        val html = """
            <p><a class="lightbox" href="https://cdn.example.com/full.png">
              <img src="https://cdn.example.com/small.png" alt="截图" width="690" height="388">
              <span class="meta">1920×1080 123 KB</span>
            </a></p>
            <p>你好 <img class="emoji" alt=":smile:" title=":smile:" src="https://cdn.example.com/smile.png"> 😀</p>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)

        val image = blocks[0] as ContentBlock.Image
        assertEquals("https://cdn.example.com/small.png", image.url)
        assertEquals("截图", image.alt)
        assertEquals(690, image.width)
        assertEquals(388, image.height)

        val paragraph = blocks[1] as ContentBlock.Paragraph
        val emoji = paragraph.spans.filterIsInstance<InlineSpan.Emoji>().single()
        assertEquals("smile", emoji.shortcode)
        assertEquals("https://cdn.example.com/smile.png", emoji.imageUrl)
        assertNull(emoji.unicode)
        assertEquals("你好 ", (paragraph.spans.first() as InlineSpan.Text).text)

        val allText = blocks.toString()
        assertFalse(allText.contains("1920×1080"))
        assertFalse(allText.contains("123 KB"))
    }

    @Test
    fun `parses discourse code block language and table`() {
        val html = """
            <pre><code class="lang-kotlin">fun main() {
                println("hi")
            }</code></pre>
            <div class="md-table">
              <table>
                <thead><tr><th>名称</th><th>值</th></tr></thead>
                <tbody>
                  <tr><td>a</td><td>1</td></tr>
                  <tr><td>b</td><td>2</td></tr>
                </tbody>
              </table>
            </div>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)
        assertEquals(2, blocks.size)

        val code = blocks[0] as ContentBlock.CodeBlock
        assertEquals("kotlin", code.language)
        assertEquals("fun main() {\n    println(\"hi\")\n}", code.code)

        val table = blocks[1] as ContentBlock.Table
        assertEquals(listOf("名称", "值"), table.headers)
        assertEquals(listOf(listOf("a", "1"), listOf("b", "2")), table.rows)
    }

    // ------------------------------------------------------------------
    // URL 处理
    // ------------------------------------------------------------------

    @Test
    fun `resolves relative and protocol relative urls against base url`() {
        val html = """
            <p><img src="/uploads/a.png"></p>
            <p><a href="thread/2">link</a></p>
            <p><img src="//cdn.example.com/x.jpg"></p>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html, baseUrl = "https://linux.do/t/topic/123/45")

        assertEquals("https://linux.do/uploads/a.png", (blocks[0] as ContentBlock.Image).url)
        val link = (blocks[1] as ContentBlock.Paragraph).spans
            .filterIsInstance<InlineSpan.Link>().single()
        assertEquals("https://linux.do/t/topic/123/thread/2", link.url)
        assertEquals("https://cdn.example.com/x.jpg", (blocks[2] as ContentBlock.Image).url)

        // 无 baseUrl 时协议相对地址默认补 https
        val noBase = HtmlContentParser.parse("""<img src="//cdn.example.com/y.jpg">""")
        assertEquals("https://cdn.example.com/y.jpg", (noBase.single() as ContentBlock.Image).url)
    }

    // ------------------------------------------------------------------
    // extractImageUrls
    // ------------------------------------------------------------------

    @Test
    fun `extract image urls recursively deduplicates and preserves order`() {
        val html = """
            <blockquote><p><img src="https://a.com/1.png"></p></blockquote>
            <details>
              <summary>more</summary>
              <p><img src="https://a.com/2.png"></p>
              <p><img src="https://a.com/1.png"></p>
            </details>
            <ul><li><img src="https://a.com/3.png"></li></ul>
            <ol><li><img src="https://a.com/2.png"></li></ol>
            <p><img src="https://a.com/4.png"></p>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)
        val urls = HtmlContentParser.extractImageUrls(blocks)
        assertEquals(
            listOf(
                "https://a.com/1.png",
                "https://a.com/2.png",
                "https://a.com/3.png",
                "https://a.com/4.png",
            ),
            urls,
        )
    }

    @Test
    fun `container level inline formatting stays in a single paragraph`() {
        val html = """
            <div>Hello <strong>world</strong> <em>soft</em> <del>gone</del> <code>k</code>!</div>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)
        val paragraph = blocks.single() as ContentBlock.Paragraph

        assertTrue(paragraph.spans.any { it is InlineSpan.Text && it.bold && it.text == "world" })
        assertTrue(paragraph.spans.any { it is InlineSpan.Text && it.italic && it.text == "soft" })
        assertTrue(paragraph.spans.any { it is InlineSpan.Text && it.strikethrough && it.text == "gone" })
        assertTrue(paragraph.spans.any { it == InlineSpan.Code("k") })
        val plainText = paragraph.spans.filterIsInstance<InlineSpan.Text>().joinToString("") { it.text }
        assertTrue(plainText.contains("Hello "))
        assertTrue(plainText.contains("!"))
    }

    @Test
    fun `ordered list keeps empty items to preserve numbering`() {
        val blocks = HtmlContentParser.parse("""<ol><li></li><li>b</li></ol>""")
        val list = blocks.single() as ContentBlock.OrderedList
        assertEquals(2, list.items.size)
        assertTrue(list.items[0].isEmpty())
        assertEquals(
            listOf<InlineSpan>(InlineSpan.Text("b")),
            (list.items[1].single() as ContentBlock.Paragraph).spans,
        )
    }

    @Test
    fun `list items preserve inline formatting`() {
        val blocks = HtmlContentParser.parse("""<ul><li>item <b>bold</b></li></ul>""")
        val list = blocks.single() as ContentBlock.BulletList
        val paragraph = list.items.single().single() as ContentBlock.Paragraph
        assertTrue(paragraph.spans.any { it is InlineSpan.Text && it.bold && it.text == "bold" })
    }

    // ------------------------------------------------------------------
    // 安全 scheme 过滤
    // ------------------------------------------------------------------

    @Test
    fun `dangerous link schemes degrade to plain text`() {
        val html = """
            <p><a href="javascript:alert(1)">js</a></p>
            <p><a href="file:///etc/passwd">file</a></p>
            <p><a href="content://com.example/secret">content</a></p>
            <p><a href="intent:#Intent;end">intent</a></p>
            <p><a href="data:text/html,hello">data</a></p>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)
        assertEquals(5, blocks.size)
        blocks.forEach { block ->
            val paragraph = block as ContentBlock.Paragraph
            assertTrue(paragraph.spans.filterIsInstance<InlineSpan.Link>().isEmpty())
            assertTrue(
                paragraph.spans.filterIsInstance<InlineSpan.Text>().joinToString("") { it.text }.isNotBlank(),
            )
        }
        val allText = blocks.toString()
        assertFalse(allText.contains("javascript:"))
        assertFalse(allText.contains("file://"))
        assertFalse(allText.contains("content://"))
        assertFalse(allText.contains("intent:"))
        assertFalse(allText.contains("data:text"))
    }

    @Test
    fun `dangerous image and embed schemes are dropped`() {
        val html = """
            <p><img src="javascript:alert(1)" alt="js"></p>
            <p><img src="file:///etc/passwd" alt="file"></p>
            <p><img src="content://com.example/secret" alt="content"></p>
            <iframe src="javascript:alert(1)">embed</iframe>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html, baseUrl = "https://example.com/t/1")
        assertTrue(blocks.none { it is ContentBlock.Image })
        assertTrue(blocks.none { it is ContentBlock.HtmlFallback })
        assertTrue(HtmlContentParser.extractImageUrls(blocks).isEmpty())
    }

    @Test
    fun `allowed link schemes and relative urls are preserved while v2er internal scheme is blocked`() {
        val html = """
            <p><a href="mailto:user@example.com">mail</a></p>
            <p><a href="v2er://topic/1">deep</a></p>
            <p><a href="https://example.com/a">web</a></p>
            <p><a href="/t/2">rel</a></p>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html, baseUrl = "https://v2ex.com/t/1")
        val urls = blocks.flatMap {
            (it as ContentBlock.Paragraph).spans.filterIsInstance<InlineSpan.Link>()
        }.map { it.url }
        assertEquals(
            listOf(
                "mailto:user@example.com",
                "https://example.com/a",
                "https://v2ex.com/t/2",
            ),
            urls,
        )
    }

    @Test
    fun `onebox with dangerous url is not rendered as link card`() {
        val html = """
            <aside class="onebox" data-onebox-src="javascript:alert(1)">
              <header class="source"><a href="javascript:alert(1)">危险链接</a></header>
              <article class="onebox-body">
                <h3><a href="javascript:alert(1)">标题</a></h3>
                <p>描述</p>
              </article>
            </aside>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html, baseUrl = "https://linux.do/t/1")
        assertTrue(blocks.none { it is ContentBlock.LinkCard })
        assertTrue(blocks.isNotEmpty())
        assertFalse(blocks.toString().contains("javascript:"))
    }

    @Test
    fun `valid onebox url is still rendered as link card`() {
        val html = """
            <aside class="onebox" data-onebox-src="https://example.com/post">
              <header class="source"><a href="https://example.com/post">Example</a></header>
              <article class="onebox-body"><h3><a href="https://example.com/post">标题</a></h3><p>描述</p></article>
            </aside>
        """.trimIndent()

        val card = HtmlContentParser.parse(html).single() as ContentBlock.LinkCard
        assertEquals("https://example.com/post", card.url)
        assertEquals("标题", card.title)
    }

    // ------------------------------------------------------------------
    // Emoji 与图文混排
    // ------------------------------------------------------------------

    @Test
    fun `container level emoji image stays inline in single paragraph`() {
        val html = """
            <div>你好 <img class="emoji" alt=":smile:" title=":smile:" src="https://cdn.example.com/smile.png"> 世界</div>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)
        val paragraph = blocks.single() as ContentBlock.Paragraph
        assertEquals(
            listOf(
                InlineSpan.Text("你好 "),
                InlineSpan.Emoji(
                    shortcode = "smile",
                    imageUrl = "https://cdn.example.com/smile.png",
                    unicode = null,
                ),
                InlineSpan.Text(" 世界"),
            ),
            paragraph.spans,
        )
    }

    @Test
    fun `top level emoji image is kept inline without separate paragraph`() {
        val blocks = HtmlContentParser.parse(
            """<img class="emoji" alt=":smile:" src="https://cdn.example.com/smile.png">""",
        )
        val paragraph = blocks.single() as ContentBlock.Paragraph
        val emoji = paragraph.spans.filterIsInstance<InlineSpan.Emoji>().single()
        assertEquals("smile", emoji.shortcode)
    }

    @Test
    fun `inline anchor with text and non emoji image is split without dropping image`() {
        val html = """
            <p><a href="https://example.com/page">说明文字 <img src="https://cdn.example.com/x.png" alt="x"></a></p>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html, baseUrl = "https://example.com/t/1")
        assertEquals(2, blocks.size)

        val paragraph = blocks[0] as ContentBlock.Paragraph
        val link = paragraph.spans.filterIsInstance<InlineSpan.Link>().single()
        assertEquals("说明文字", link.text)
        assertEquals("https://example.com/page", link.url)

        val image = blocks[1] as ContentBlock.Image
        assertEquals("https://cdn.example.com/x.png", image.url)
        assertEquals("x", image.alt)
    }

    @Test
    fun `inline span with text and non emoji image preserves both in order`() {
        val html = """
            <div>前缀 <span>中间 <img src="https://cdn.example.com/mid.png"> 后缀</span> 结尾</div>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)
        assertEquals(3, blocks.size)

        val before = blocks[0] as ContentBlock.Paragraph
        assertEquals(
            "前缀 中间",
            before.spans.filterIsInstance<InlineSpan.Text>().joinToString("") { it.text },
        )

        val image = blocks[1] as ContentBlock.Image
        assertEquals("https://cdn.example.com/mid.png", image.url)

        val after = blocks[2] as ContentBlock.Paragraph
        assertEquals(
            "后缀 结尾",
            after.spans.filterIsInstance<InlineSpan.Text>().joinToString("") { it.text },
        )
    }

    @Test
    fun `inline anchor with dangerous href splits text and image without link`() {
        val html = """
            <p><a href="javascript:alert(1)">说明 <img src="https://cdn.example.com/x.png"></a></p>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)
        val paragraph = blocks[0] as ContentBlock.Paragraph
        assertTrue(paragraph.spans.filterIsInstance<InlineSpan.Link>().isEmpty())
        assertEquals("说明", paragraph.spans.filterIsInstance<InlineSpan.Text>().joinToString("") { it.text })
        assertEquals("https://cdn.example.com/x.png", (blocks[1] as ContentBlock.Image).url)
    }

    @Test
    fun `custom emoji alt text is not misclassified as unicode`() {
        val html = """
            <p>a <img class="emoji" alt="doge" src="https://cdn.example.com/doge.png"> b</p>
            <p>c <img class="emoji" alt="滑稽" src="https://cdn.example.com/hua.png"> d</p>
            <p>e <img class="emoji" alt="😀" src="https://cdn.example.com/u.png"> f</p>
            <p>g <img class="emoji" alt="😀"> h</p>
        """.trimIndent()

        val emojis = HtmlContentParser.parse(html)
            .flatMap { (it as ContentBlock.Paragraph).spans.filterIsInstance<InlineSpan.Emoji>() }
        assertEquals(4, emojis.size)

        assertEquals("doge", emojis[0].shortcode)
        assertEquals("https://cdn.example.com/doge.png", emojis[0].imageUrl)
        assertNull(emojis[0].unicode)

        assertEquals("滑稽", emojis[1].shortcode)
        assertEquals("https://cdn.example.com/hua.png", emojis[1].imageUrl)
        assertNull(emojis[1].unicode)

        assertEquals("😀", emojis[2].unicode)
        assertEquals("https://cdn.example.com/u.png", emojis[2].imageUrl)

        assertNull(emojis[3].imageUrl)
        assertEquals("😀", emojis[3].unicode)
    }

    @Test
    fun `small explicit inline image is treated as emoji while linked large and unlinked images stay blocks`() {
        val html = """
            <p>前 <img src="https://cdn.example.com/small.png" alt=":tiny:" width="24" height="24"> 后</p>
            <p><a class="lightbox" href="https://cdn.example.com/full.png"><img src="https://cdn.example.com/thumb.png" width="32" height="32"></a></p>
            <p><img src="https://cdn.example.com/large.png" width="690" height="388"></p>
            <p><img src="https://cdn.example.com/unknown.png" alt="unknown"></p>
            <p><img src="https://cdn.example.com/zero.png" width="0" height="24"></p>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)

        val first = blocks[0] as ContentBlock.Paragraph
        val emoji = first.spans.filterIsInstance<InlineSpan.Emoji>().single()
        assertEquals("https://cdn.example.com/small.png", emoji.imageUrl)
        assertNull(emoji.unicode)
        assertEquals("tiny", emoji.shortcode)

        val linked = blocks[1] as ContentBlock.Image
        assertEquals("https://cdn.example.com/thumb.png", linked.url)

        val large = blocks[2] as ContentBlock.Image
        assertEquals(690, large.width)
        assertEquals(388, large.height)

        val unknown = blocks[3] as ContentBlock.Image
        assertNull(unknown.width)

        val zero = blocks[4] as ContentBlock.Image
        assertEquals(0, zero.width)
    }

    // ------------------------------------------------------------------
    // 健壮性边界
    // ------------------------------------------------------------------

    @Test
    fun `code block preserves br as newline`() {
        val blocks = HtmlContentParser.parse(
            """<pre>line1<br>line2<br>line3</pre><pre><code>a<br>b</code></pre>""",
        )
        assertEquals(2, blocks.size)
        assertEquals("line1\nline2\nline3", (blocks[0] as ContentBlock.CodeBlock).code)
        assertEquals("a\nb", (blocks[1] as ContentBlock.CodeBlock).code)
    }

    @Test
    fun `empty blockquote is filtered out`() {
        val html = """
            <blockquote></blockquote>
            <blockquote>   </blockquote>
            <blockquote><p> </p></blockquote>
            <blockquote><p>有效引用</p></blockquote>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)
        val quote = blocks.single() as ContentBlock.Quote
        assertEquals(
            listOf<InlineSpan>(InlineSpan.Text("有效引用")),
            (quote.blocks.single() as ContentBlock.Paragraph).spans,
        )
    }

    @Test
    fun `deeply nested html is depth limited without stack overflow`() {
        val depth = 200
        val html = buildString {
            repeat(depth) { append("<div>") }
            append("深层文本")
            repeat(depth) { append("</div>") }
        }

        val blocks = HtmlContentParser.parse(html)
        assertTrue(blocks.isEmpty())
    }

    // ------------------------------------------------------------------
    // Review 回归项
    // ------------------------------------------------------------------

    @Test
    fun `anchor containing emoji preserves emoji instead of replacing it with url`() {
        val html = """
            <p><a href="https://example.com">hi <img class="emoji" alt=":smile:" src="https://cdn.example.com/s.png"></a></p>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)
        val paragraph = blocks.single() as ContentBlock.Paragraph
        val link = paragraph.spans.filterIsInstance<InlineSpan.Link>().single()
        assertEquals("hi", link.text)
        assertEquals("https://example.com", link.url)
        val emoji = paragraph.spans.filterIsInstance<InlineSpan.Emoji>().single()
        assertEquals("https://cdn.example.com/s.png", emoji.imageUrl)
    }

    @Test
    fun `mention anchor with non emoji image keeps both mention and image`() {
        val html = """
            <p><a href="/member/alice">alice <img src="https://cdn.example.com/big.png" width="400" height="300"></a></p>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html, baseUrl = "https://v2ex.com/t/1")
        assertEquals(2, blocks.size)
        val mention = (blocks[0] as ContentBlock.Paragraph).spans
            .filterIsInstance<InlineSpan.Mention>().single()
        assertEquals("alice", mention.username)
        assertEquals("https://cdn.example.com/big.png", (blocks[1] as ContentBlock.Image).url)
    }

    @Test
    fun `decorative small avatar image is not treated as emoji`() {
        val html = """
            <p>hi <img class="avatar" src="https://cdn.example.com/a.png" width="24" height="24"> there</p>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)
        val paragraph = blocks.single() as ContentBlock.Paragraph
        assertTrue(paragraph.spans.none { it is InlineSpan.Emoji })
    }

    @Test
    fun `container with pure image list or quote preserves block structure`() {
        val html = """
            <div><blockquote><p><img src="https://cdn.example.com/q.png" width="400" height="300"></p></blockquote></div>
            <div><ul>
              <li><img src="https://cdn.example.com/1.png" width="400" height="300"></li>
              <li><img src="https://cdn.example.com/2.png" width="400" height="300"></li>
            </ul></div>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)
        assertEquals(2, blocks.size)

        val quote = blocks[0] as ContentBlock.Quote
        assertEquals("https://cdn.example.com/q.png", (quote.blocks.single() as ContentBlock.Image).url)

        val list = blocks[1] as ContentBlock.BulletList
        assertEquals(2, list.items.size)
        assertEquals(
            "https://cdn.example.com/1.png",
            (list.items[0].single() as ContentBlock.Image).url,
        )
        assertEquals(
            "https://cdn.example.com/2.png",
            (list.items[1].single() as ContentBlock.Image).url,
        )
    }

    @Test
    fun `invalid image and iframe schemes do not split surrounding paragraph`() {
        val imageBlocks = HtmlContentParser.parse(
            """<span>left</span><img src="javascript:alert(1)"><span>right</span>""",
        )
        val imageParagraph = imageBlocks.single() as ContentBlock.Paragraph
        val imageText = imageParagraph.spans.filterIsInstance<InlineSpan.Text>().joinToString("") { it.text }
        assertTrue(imageText.contains("left"))
        assertTrue(imageText.contains("right"))

        val iframeBlocks = HtmlContentParser.parse(
            """<span>a</span><iframe src="javascript:alert(1)">x</iframe><span>b</span>""",
        )
        val iframeParagraph = iframeBlocks.single() as ContentBlock.Paragraph
        val iframeText = iframeParagraph.spans.filterIsInstance<InlineSpan.Text>().joinToString("") { it.text }
        assertTrue(iframeText.contains("a"))
        assertTrue(iframeText.contains("b"))
    }

    @Test
    fun `small image wrapped by block inside anchor is still an image block`() {
        val html = """
            <a href="https://example.com/full"><div><img src="https://cdn.example.com/s.png" width="24" height="24"></div></a>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html)
        val image = blocks.single() as ContentBlock.Image
        assertEquals("https://cdn.example.com/s.png", image.url)
    }
}
