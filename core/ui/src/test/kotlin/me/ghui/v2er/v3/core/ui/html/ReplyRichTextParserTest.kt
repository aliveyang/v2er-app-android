package me.ghui.v2er.v3.core.ui.html

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyRichTextParserTest {

    @Test
    fun parsesMemberMentionsLinksCodeAndFormatting() {
        val html = """
            @<a href="/member/livid">livid</a> 看看 <a href="https://example.com/path">文档</a>，用 <code>./gradlew test</code> 跑一下，<strong>注意</strong> @alice
        """.trimIndent()

        val parsed = ReplyRichTextParser.parse(html)
        assertEquals(1, parsed.blocks.size)
        val block = parsed.blocks.first() as ReplyBlock.TextBlock

        val mentions = block.spans.filter { it.style is ReplySpanStyle.MemberMention }
        assertEquals(2, mentions.size)
        val lividSpan = mentions.first { (it.style as ReplySpanStyle.MemberMention).username == "livid" }
        assertEquals("@livid", block.text.substring(lividSpan.start, lividSpan.end))

        val aliceSpan = mentions.first { (it.style as ReplySpanStyle.MemberMention).username == "alice" }
        assertEquals("@alice", block.text.substring(aliceSpan.start, aliceSpan.end))

        val linkSpan = block.spans.first { it.style is ReplySpanStyle.Link }
        assertEquals("https://example.com/path", (linkSpan.style as ReplySpanStyle.Link).url)
        assertEquals("文档", block.text.substring(linkSpan.start, linkSpan.end))

        val codeSpan = block.spans.first { it.style is ReplySpanStyle.InlineCode }
        assertEquals("./gradlew test", block.text.substring(codeSpan.start, codeSpan.end))

        assertTrue(block.spans.any { it.style is ReplySpanStyle.Bold })
    }

    @Test
    fun parsesInlineImagesQuoteAndCodeBlocks() {
        val html = """
            <blockquote>引用内容 @bob</blockquote>
            <p>看图：</p>
            <a href="//i.imgur.com/abc.png"><img src="//i.imgur.com/abc.png" /></a>
            <pre><code>val x = 1</code></pre>
            <img src="https://i.imgur.com/def.jpg" />
        """.trimIndent()

        val parsed = ReplyRichTextParser.parse(html)
        assertEquals(
            listOf("https://i.imgur.com/abc.png", "https://i.imgur.com/def.jpg"),
            parsed.imageUrls,
        )

        val quote = parsed.blocks[0] as ReplyBlock.TextBlock
        assertTrue(quote.isQuote)
        assertTrue(quote.spans.any { (it.style as? ReplySpanStyle.MemberMention)?.username == "bob" })

        val img0 = parsed.blocks.filterIsInstance<ReplyBlock.ImageBlock>()[0]
        assertEquals(0, img0.index)
        assertEquals("https://i.imgur.com/abc.png", img0.url)

        val img1 = parsed.blocks.filterIsInstance<ReplyBlock.ImageBlock>()[1]
        assertEquals(1, img1.index)
        assertEquals("https://i.imgur.com/def.jpg", img1.url)

        val codeBlock = parsed.blocks.filterIsInstance<ReplyBlock.CodeBlock>().single()
        assertEquals("val x = 1", codeBlock.code)
    }
}
