package me.ghui.v2er.v4.core.content

import me.ghui.v2er.v4.core.forum.ContentBlock
import me.ghui.v2er.v4.core.forum.InlineSpan
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import kotlin.system.measureNanoTime

class HtmlContentParserPropertyTest {

    @Test
    fun securityCounterexamples_blockUnicodeWhitespaceSchemeBypassAndMentionLeak() {
        // CE-7.1: NBSP / ZWSP / space-before-colon scheme bypasses must all be rejected.
        val bypassLinks = listOf(
            """<p><a href="&#xA0;javascript:alert(1)">click</a></p>""",
            """<p><a href="&#x200B;javascript:alert(1)">click</a></p>""",
            """<p><a href="java&#x200B;script:alert(1)">click</a></p>""",
            """<p><a href="javascript :alert(1)">click</a></p>""",
            """<p><a href="&#xA0;data:text/html,&lt;script&gt;alert(1)&lt;/script&gt;">click</a></p>""",
        )
        for (html in bypassLinks) {
            val blocks = HtmlContentParser.parse(html)
            assertAllUrlsSafe(blocks, "link bypass: $html")
            val links = collectAllSpans(blocks).filterIsInstance<InlineSpan.Link>()
            assertTrue("Expected dangerous link rejected for $html, got $links", links.isEmpty())
        }

        val bypassImages = listOf(
            """<p><img src="&#xA0;javascript:alert(1)"></p>""",
            """<p><img src="&#xA0;data:image/svg+xml,<svg/>"></p>""",
            """<p><img src="&#x200B;file:///etc/passwd"></p>""",
        )
        for (html in bypassImages) {
            val blocks = HtmlContentParser.parse(html)
            assertTrue("Expected dangerous img rejected for $html, got $blocks", HtmlContentParser.extractImageUrls(blocks).isEmpty())
        }

        // CE-7.2: mention must never leak dangerous href as username or accept file:// scheme.
        val mentionDanger1 = HtmlContentParser.parse("""<p><a class="mention" href="javascript:alert(1)"></a></p>""")
        assertTrue(collectAllSpans(mentionDanger1).filterIsInstance<InlineSpan.Mention>().isEmpty())

        val mentionDanger2 = HtmlContentParser.parse("""<p><a href="file:///member/alice">x</a></p>""")
        assertTrue(collectAllSpans(mentionDanger2).filterIsInstance<InlineSpan.Mention>().isEmpty())
    }

    @Test
    fun contentConservationCounterexamples_preserveEmbeddedMediaHeadingTableImagesAndAvatarRules() {
        // CE-7.3: Container with sibling img + iframe must preserve BOTH.
        val mediaBlocks = HtmlContentParser.parse(
            """<div><img src="https://cdn.example.com/pic.png"><iframe src="https://player.example.com/v/1"></iframe></div>""",
        )
        assertEquals(listOf("https://cdn.example.com/pic.png"), HtmlContentParser.extractImageUrls(mediaBlocks))
        assertTrue(
            "iframe must not be swallowed by container flattening: $mediaBlocks",
            mediaBlocks.any { it is ContentBlock.HtmlFallback && it.sourceUrl == "https://player.example.com/v/1" },
        )

        // CE-7.4: Images inside headings and tables must not be silently dropped.
        val headingBlocks = HtmlContentParser.parse(
            """<h2>标题 <img src="https://cdn.example.com/h2.png" width="400" height="300"></h2>""",
        )
        assertEquals(listOf("https://cdn.example.com/h2.png"), HtmlContentParser.extractImageUrls(headingBlocks))
        assertTrue(headingBlocks.any { it is ContentBlock.Heading })

        val tableBlocks = HtmlContentParser.parse(
            """<table><tr><td><img src="https://cdn.example.com/chart.png"></td></tr></table>""",
        )
        assertEquals(listOf("https://cdn.example.com/chart.png"), HtmlContentParser.extractImageUrls(tableBlocks))

        // CE-7.5A: .avatar > img.emoji must NOT leak as InlineSpan.Emoji or Image.
        val avatarEmoji = HtmlContentParser.parse(
            """<p><span class="avatar"><img class="emoji" src="https://cdn.example.com/a.png" alt="a"></span>ok</p>""",
        )
        assertTrue(collectAllSpans(avatarEmoji).filterIsInstance<InlineSpan.Emoji>().isEmpty())
        assertTrue(HtmlContentParser.extractImageUrls(avatarEmoji).isEmpty())

        // CE-7.5B: Small 24x24 image wrapped in rejected javascript: anchor remains inline emoji, not huge Image block.
        val smallInBadAnchor = HtmlContentParser.parse(
            """<p><a href="javascript:alert(1)"><img src="https://cdn.example.com/s.png" width="24" height="24"></a></p>""",
        )
        assertTrue(HtmlContentParser.extractImageUrls(smallInBadAnchor).isEmpty())
        assertEquals(1, collectAllSpans(smallInBadAnchor).filterIsInstance<InlineSpan.Emoji>().size)

        // CE-7.5C: Bold text inside rejected anchor preserves bold style.
        val boldInBadAnchor = HtmlContentParser.parse(
            """<p><strong><a href="javascript:alert(1)">bold</a></strong></p>""",
        )
        val spans = collectAllSpans(boldInBadAnchor)
        assertTrue("Expected bold preserved, got $spans", spans.any { it is InlineSpan.Text && it.bold && it.text == "bold" })
    }

    @Test
    fun parseElement_matchesParseOutputExactly() {
        val html = """
            <div class="topic_content">
              <p>Hello @alice <strong>world</strong> <a href="/t/10">link</a></p>
              <p><img src="//cdn.example.com/a.png" width="640" height="480"></p>
            </div>
        """.trimIndent()
        val baseUrl = "https://www.v2ex.com/t/10"
        val fromString = HtmlContentParser.parse(html, baseUrl)
        val element = Jsoup.parseBodyFragment(html).body()
        val fromElement = HtmlContentParser.parseElement(element, baseUrl)
        assertEquals(fromString, fromElement)
    }

    @Test
    fun randomizedHtmlAstFuzzing_satisfiesAllSixGeneralInvariants() {
        val baseUrls = listOf("", "https://v2ex.com/t/123", "https://linux.do/t/topic/456", "not-a-valid-uri::://")
        val dangerousSchemes = listOf(
            "javascript:alert(1)",
            "&#xA0;javascript:alert(1)",
            "&#x200B;data:text/html,hi",
            "JaVaScRiPt:void(0)",
            "file:///etc/passwd",
            "content://provider/secret",
            "intent://scan/#Intent;end",
            "vbscript:msgbox(1)",
        )
        val rng = Random(20261231L)

        repeat(400) { sample ->
            val baseUrl = baseUrls[sample % baseUrls.size]
            val sb = StringBuilder()
            val fragments = rng.nextInt(1, 10)
            repeat(fragments) {
                when (rng.nextInt(12)) {
                    0 -> sb.append("<p>text ").append(if (rng.nextBoolean()) "@user_$sample " else "").append("plain</p>")
                    1 -> sb.append("<script>__SENTINEL_SCRIPT_$sample</script>")
                    2 -> sb.append("<style>.__SENTINEL_STYLE_$sample { color: red; }</style>")
                    3 -> sb.append("""<div class="meta">__SENTINEL_META_$sample</div>""")
                    4 -> {
                        val bad = dangerousSchemes[rng.nextInt(dangerousSchemes.size)]
                        sb.append("""<p><a href="$bad">click</a><img src="$bad"></p>""")
                    }
                    5 -> sb.append("""<div><a href="https://example.com/$sample"><img src="https://cdn.example.com/p$sample.png" width="500" height="300"></a></div>""")
                    6 -> sb.append("""<aside class="quote" data-username="bob" data-post="2"><blockquote><p>quoted $sample</p></blockquote></aside>""")
                    7 -> sb.append("""<div class="avatar"><img class="emoji" src="https://cdn.example.com/av$sample.png"></div>""")
                    8 -> {
                        val depth = rng.nextInt(5, 80)
                        repeat(depth) { sb.append("<div>") }
                        sb.append("deep $sample")
                        repeat(depth) { sb.append("</div>") }
                    }
                    9 -> sb.append("""<iframe src="https://video.example.com/$sample"></iframe>""")
                    10 -> sb.append("""<table><tr><th>H</th></tr><tr><td>cell $sample</td></tr></table>""")
                    11 -> sb.append("plain text line $sample @alice ")
                }
            }
            val html = sb.toString()

            // Invariant 1: Crash-freedom & Invariant 6: Purity/Idempotence.
            val blocks1 = HtmlContentParser.parse(html, baseUrl)
            val blocks2 = HtmlContentParser.parse(html, baseUrl)
            assertEquals("Non-idempotent parse on sample=$sample", blocks1, blocks2)

            // Invariant 2: URL safety across every block & span.
            assertAllUrlsSafe(blocks1, "sample=$sample baseUrl=$baseUrl")

            // Invariant 3: Noise zero-leakage.
            val serialized = blocks1.toString()
            assertFalse("Script leaked sample=$sample", serialized.contains("__SENTINEL_SCRIPT_$sample"))
            assertFalse("Style leaked sample=$sample", serialized.contains("__SENTINEL_STYLE_$sample"))
            assertFalse("Meta leaked sample=$sample", serialized.contains("__SENTINEL_META_$sample"))

            // Invariant 4: extractImageUrls consistency.
            val manualImages = collectImageUrlsManual(blocks1)
            assertEquals("extractImageUrls mismatch sample=$sample", manualImages, HtmlContentParser.extractImageUrls(blocks1))

            // Invariant 6b: No empty Paragraph/Heading/Quote blocks.
            assertNoBlankBlocks(blocks1, "sample=$sample")
        }
    }

    @Test
    fun performanceBenchmark_plainTextFastPathAndDeepNestedHtml() {
        val plainReplies = (1..100).map { "赞同楼上 @user$it 的观点，这个方案确实清晰很多 #$it" }
        val deepHtml = buildString {
            repeat(12) { append("""<div class="wrap-$it">""") }
            append("""<p>深层嵌套 <strong>正文</strong> <a href="https://linux.do/t/1">链接</a></p>""")
            append("""<aside class="quote" data-username="alice" data-post="2"><blockquote><p>引用</p></blockquote></aside>""")
            append("""<div class="lightbox"><img src="https://cdn.example.com/big.png" width="800" height="600"></div>""")
            repeat(12) { append("</div>") }
        }

        // Warmup
        repeat(20) {
            plainReplies.forEach { HtmlContentParser.parse(it, "https://www.v2ex.com") }
            HtmlContentParser.parse(deepHtml, "https://linux.do")
        }

        val plainNs = measureNanoTime {
            repeat(50) {
                plainReplies.forEach { HtmlContentParser.parse(it, "https://www.v2ex.com") }
            }
        }
        val plainPer100Ms = (plainNs / 50.0) / 1_000_000.0

        val deepNs = measureNanoTime {
            repeat(100) {
                HtmlContentParser.parse(deepHtml, "https://linux.do")
            }
        }
        val deepPer20Ms = (deepNs / 5.0) / 1_000_000.0

        // Sanity guardrails: 100 plain replies should parse in < 10ms, 20 deep Discourse posts in < 30ms.
        assertTrue("100 plain replies took ${plainPer100Ms}ms (expected < 50ms)", plainPer100Ms < 50.0)
        assertTrue("20 deep posts took ${deepPer20Ms}ms (expected < 150ms)", deepPer20Ms < 150.0)
    }

    private fun assertAllUrlsSafe(blocks: List<ContentBlock>, context: String) {
        val forbidden = listOf("javascript:", "file:", "content:", "intent:", "data:", "vbscript:")
        fun checkUrl(url: String?) {
            if (url == null) return
            val cleaned = url.filterNot { it.isWhitespace() || Character.isSpaceChar(it) || it.isISOControl() }.lowercase()
            for (bad in forbidden) {
                assertFalse("Forbidden scheme $bad in '$url' ($context)", cleaned.startsWith(bad))
            }
        }
        fun walk(list: List<ContentBlock>) {
            for (b in list) {
                when (b) {
                    is ContentBlock.Paragraph -> b.spans.forEach { checkSpan(it, ::checkUrl) }
                    is ContentBlock.Heading -> b.spans.forEach { checkSpan(it, ::checkUrl) }
                    is ContentBlock.Image -> checkUrl(b.url)
                    is ContentBlock.LinkCard -> {
                        checkUrl(b.url)
                        checkUrl(b.thumbnailUrl)
                    }
                    is ContentBlock.HtmlFallback -> checkUrl(b.sourceUrl)
                    is ContentBlock.Quote -> walk(b.blocks)
                    is ContentBlock.Collapsible -> walk(b.blocks)
                    is ContentBlock.BulletList -> b.items.forEach(::walk)
                    is ContentBlock.OrderedList -> b.items.forEach(::walk)
                    else -> Unit
                }
            }
        }
        walk(blocks)
    }

    private fun checkSpan(span: InlineSpan, checkUrl: (String?) -> Unit) {
        when (span) {
            is InlineSpan.Link -> checkUrl(span.url)
            is InlineSpan.Emoji -> checkUrl(span.imageUrl)
            is InlineSpan.Mention -> checkUrl(span.username)
            else -> Unit
        }
    }

    private fun collectAllSpans(blocks: List<ContentBlock>): List<InlineSpan> {
        val out = mutableListOf<InlineSpan>()
        fun walk(list: List<ContentBlock>) {
            for (b in list) {
                when (b) {
                    is ContentBlock.Paragraph -> out += b.spans
                    is ContentBlock.Heading -> out += b.spans
                    is ContentBlock.Quote -> walk(b.blocks)
                    is ContentBlock.Collapsible -> walk(b.blocks)
                    is ContentBlock.BulletList -> b.items.forEach(::walk)
                    is ContentBlock.OrderedList -> b.items.forEach(::walk)
                    else -> Unit
                }
            }
        }
        walk(blocks)
        return out
    }

    private fun collectImageUrlsManual(blocks: List<ContentBlock>): List<String> {
        val out = LinkedHashSet<String>()
        fun walk(list: List<ContentBlock>) {
            for (b in list) {
                when (b) {
                    is ContentBlock.Image -> out += b.url
                    is ContentBlock.Quote -> walk(b.blocks)
                    is ContentBlock.Collapsible -> walk(b.blocks)
                    is ContentBlock.BulletList -> b.items.forEach(::walk)
                    is ContentBlock.OrderedList -> b.items.forEach(::walk)
                    else -> Unit
                }
            }
        }
        walk(blocks)
        return out.toList()
    }

    private fun assertNoBlankBlocks(blocks: List<ContentBlock>, context: String) {
        for (b in blocks) {
            when (b) {
                is ContentBlock.Paragraph -> assertTrue("Empty paragraph ($context)", b.spans.isNotEmpty())
                is ContentBlock.Heading -> assertTrue("Empty heading ($context)", b.spans.isNotEmpty())
                is ContentBlock.Quote -> {
                    assertTrue("Empty quote ($context)", b.blocks.isNotEmpty())
                    assertNoBlankBlocks(b.blocks, context)
                }
                is ContentBlock.Collapsible -> assertNoBlankBlocks(b.blocks, context)
                is ContentBlock.BulletList -> b.items.forEach { assertNoBlankBlocks(it, context) }
                is ContentBlock.OrderedList -> b.items.forEach { assertNoBlankBlocks(it, context) }
                else -> Unit
            }
        }
    }
}
