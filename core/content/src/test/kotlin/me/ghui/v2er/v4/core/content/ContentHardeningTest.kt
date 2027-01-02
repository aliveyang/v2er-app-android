package me.ghui.v2er.v4.core.content

import me.ghui.v2er.v4.core.forum.ContentBlock
import me.ghui.v2er.v4.core.forum.InlineSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentHardeningTest {

    @Test
    fun parseQuote_preservesOuterContentInNestedBlockquotes() {
        val html = """
            <blockquote>
              <p>外层引用正文</p>
              <blockquote><p>内层引用正文</p></blockquote>
            </blockquote>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html, baseUrl = "https://www.v2ex.com")
        assertEquals(1, blocks.size)
        val outer = blocks.first() as ContentBlock.Quote
        assertEquals(2, outer.blocks.size)
        val outerParagraph = outer.blocks[0] as ContentBlock.Paragraph
        assertEquals("外层引用正文", (outerParagraph.spans.first() as InlineSpan.Text).text)
        val innerQuote = outer.blocks[1] as ContentBlock.Quote
        val innerParagraph = innerQuote.blocks.first() as ContentBlock.Paragraph
        assertEquals("内层引用正文", (innerParagraph.spans.first() as InlineSpan.Text).text)
    }

    @Test
    fun mentionUsernameFromHref_rejectsDotDotAndMalformedUris() {
        val html = """
            <p>
              <a href="/member/..">@..</a>
              <a href="/member/alice [bad]">@alice</a>
              <a href="/member/valid_user">@valid_user</a>
            </p>
        """.trimIndent()

        val blocks = HtmlContentParser.parse(html, baseUrl = "https://www.v2ex.com")
        val paragraph = blocks.first() as ContentBlock.Paragraph
        val mentions = paragraph.spans.filterIsInstance<InlineSpan.Mention>()
        assertEquals(listOf("valid_user"), mentions.map { it.username })
    }

    @Test
    fun parseTable_capsHugeTablesToPreventOom() {
        val rows = (1..200).joinToString("") { r ->
            "<tr>" + (1..40).joinToString("") { c -> "<td>r${r}c${c}</td>" } + "</tr>"
        }
        val blocks = HtmlContentParser.parse("<table><tbody>$rows</tbody></table>", "https://linux.do")
        val table = blocks.first() as ContentBlock.Table
        assertTrue(table.rows.size <= 120)
        assertTrue(table.rows.all { it.size <= 24 })
    }

    @Test
    fun parse_capsExcessiveTopLevelBlocks() {
        val html = (1..500).joinToString("") { "<p>段落 $it</p>" }
        val blocks = HtmlContentParser.parse(html, "https://linux.do")
        assertEquals(401, blocks.size)
        assertTrue(blocks.last() is ContentBlock.HtmlFallback)
    }

    @Test
    fun rendererUrlGuards_rejectDangerousSchemes() {
        assertTrue(isSafeRenderHttpUrl("https://linux.do/uploads/1.png"))
        assertTrue(isSafeRenderHttpUrl("http://cdn.example.com/a.jpg"))
        assertFalse(isSafeRenderHttpUrl("file:///etc/passwd"))
        assertFalse(isSafeRenderHttpUrl("content://media/external/images/1"))
        assertFalse(isSafeRenderHttpUrl("javascript:alert(1)"))

        assertTrue(isSafeClickableUrl("https://v2ex.com/t/1"))
        assertTrue(isSafeClickableUrl("mailto:test@example.com"))
        assertFalse(isSafeClickableUrl("javascript:alert(1)"))
        assertFalse(isSafeClickableUrl("intent://scan/#Intent;end"))
        assertFalse(isSafeClickableUrl("file:///data/local/tmp"))
    }
}
