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

    @Test
    fun parsesExplicitSmallAndEmojiImagesInlineWithTextAndSpans() {
        val html = """
            @<a href="/member/alice">alice</a> 哈哈 <img src="https://example.com/doge.png" width="24" height="24" /> 太好笑了 <img src="https://example.com/smile.png" class="emoji" /> @bob
        """.trimIndent()

        val parsed = ReplyRichTextParser.parse(html)
        assertEquals(
            listOf("https://example.com/doge.png", "https://example.com/smile.png"),
            parsed.imageUrls,
        )
        assertEquals(1, parsed.blocks.size)
        val block = parsed.blocks.single() as ReplyBlock.TextBlock
        assertEquals(2, block.inlineImages.size)

        val first = block.inlineImages[0]
        assertEquals("https://example.com/doge.png", first.url)
        assertEquals(24, first.hintWidthPx)
        assertEquals(24, first.hintHeightPx)
        assertEquals(ReplyRichTextParser.INLINE_IMAGE_PLACEHOLDER, block.text[first.position])

        val second = block.inlineImages[1]
        assertEquals("https://example.com/smile.png", second.url)
        assertEquals(ReplyRichTextParser.INLINE_IMAGE_PLACEHOLDER, block.text[second.position])

        val mentions = block.spans.filter { it.style is ReplySpanStyle.MemberMention }
        assertEquals(2, mentions.size)
        val alice = mentions.first { (it.style as ReplySpanStyle.MemberMention).username == "alice" }
        val bob = mentions.first { (it.style as ReplySpanStyle.MemberMention).username == "bob" }
        assertEquals("@alice", block.text.substring(alice.start, alice.end))
        assertEquals("@bob", block.text.substring(bob.start, bob.end))
    }

    @Test
    fun mergesRuntimeDiscoveredSmallEmojiInlineAndKeepsLargePhotoAsBlock() {
        val html = """
            哈哈 <a href="https://i.imgur.com/doge.png"><img src="https://i.imgur.com/doge.png" class="embedded_image" /></a> 太好笑了 @bob
        """.trimIndent()

        val parsed = ReplyRichTextParser.parse(html)
        assertEquals(3, parsed.blocks.size)

        // When resolved as a 32x32 emoji -> merges inline into one TextBlock
        val mergedSmall = ReplyRichTextParser.mergeInlineSmallImages(
            blocks = parsed.blocks,
            resolvedSizes = mapOf("https://i.imgur.com/doge.png" to (32 to 32)),
        )
        assertEquals(1, mergedSmall.size)
        val textBlock = mergedSmall.single() as ReplyBlock.TextBlock
        assertEquals(1, textBlock.inlineImages.size)
        assertEquals("哈哈 ${ReplyRichTextParser.INLINE_IMAGE_PLACEHOLDER} 太好笑了 @bob", textBlock.text)
        val bob = textBlock.spans.first { (it.style as? ReplySpanStyle.MemberMention)?.username == "bob" }
        assertEquals("@bob", textBlock.text.substring(bob.start, bob.end))

        // When resolved as a large 1200x800 photo -> remains separate ImageBlock
        val mergedLarge = ReplyRichTextParser.mergeInlineSmallImages(
            blocks = parsed.blocks,
            resolvedSizes = mapOf("https://i.imgur.com/doge.png" to (1200 to 800)),
        )
        assertEquals(3, mergedLarge.size)
        assertTrue(mergedLarge[1] is ReplyBlock.ImageBlock)
    }

    @Test
    fun keepsStandaloneEmojiOnOwnLineWhenSeparatedByBr() {
        val html = """
            <a href="https://i.imgur.com/doge.png"><img src="https://i.imgur.com/doge.png" class="embedded_image" /></a><br>要不你们三个一起同居吧
        """.trimIndent()

        val parsed = ReplyRichTextParser.parse(html)
        val merged = ReplyRichTextParser.mergeInlineSmallImages(
            blocks = parsed.blocks,
            resolvedSizes = mapOf("https://i.imgur.com/doge.png" to (36 to 36)),
        )
        assertEquals(2, merged.size)
        assertTrue(merged[0] is ReplyBlock.ImageBlock)
        assertTrue(merged[1] is ReplyBlock.TextBlock)
    }

    @Test
    fun mergesConsecutiveInlineEmojisIntoSingleRow() {
        val html = """
            <img src="https://i.imgur.com/e1.png" /> <img src="https://i.imgur.com/e2.png" />
        """.trimIndent()

        val parsed = ReplyRichTextParser.parse(html)
        val merged = ReplyRichTextParser.mergeInlineSmallImages(
            blocks = parsed.blocks,
            resolvedSizes = mapOf(
                "https://i.imgur.com/e1.png" to (28 to 28),
                "https://i.imgur.com/e2.png" to (28 to 28),
            ),
        )
        assertEquals(1, merged.size)
        val textBlock = merged.single() as ReplyBlock.TextBlock
        assertEquals(2, textBlock.inlineImages.size)
        assertEquals(
            "${ReplyRichTextParser.INLINE_IMAGE_PLACEHOLDER} ${ReplyRichTextParser.INLINE_IMAGE_PLACEHOLDER}",
            textBlock.text,
        )
    }

    @Test
    fun computesBlockAndInlineImageSizesWithoutUpscalingSmallImages() {
        // Small emoji stays at natural size (never upscaled)
        val (smallW, smallH) = computeBlockImageSizeDp(32, 32, maxWidthDp = 340f, maxHeightDp = 320f)
        assertEquals(32f, smallW, 0.01f)
        assertEquals(32f, smallH, 0.01f)

        // Wide landscape photo fits width proportionally
        val (wideW, wideH) = computeBlockImageSizeDp(1600, 800, maxWidthDp = 340f, maxHeightDp = 320f)
        assertEquals(340f, wideW, 0.01f)
        assertEquals(170f, wideH, 0.01f)

        // Tall portrait photo caps height at 320dp proportionally
        val (tallW, tallH) = computeBlockImageSizeDp(600, 1200, maxWidthDp = 340f, maxHeightDp = 320f)
        assertEquals(160f, tallW, 0.01f)
        assertEquals(320f, tallH, 0.01f)

        // Inline retina emoji (64x64) clamps to 32dp max
        val (inlineW, inlineH) = computeInlineImageSizeDp(null, null, 64, 64)
        assertEquals(32f, inlineW, 0.01f)
        assertEquals(32f, inlineH, 0.01f)

        // Inline 24x24 emoji stays 24dp
        val (inline24W, inline24H) = computeInlineImageSizeDp(24, 24, null, null)
        assertEquals(24f, inline24W, 0.01f)
        assertEquals(24f, inline24H, 0.01f)
    }

    @Test
    fun handlesAnchorBrAndMultipleAnchorImagesWithoutCorruptingSpans() {
        val html = """
            <img src="https://i.imgur.com/e.png" /><a href="https://example.com"><br>link</a>
            <a href="https://example.com/gallery"><img src="https://i.imgur.com/a.png" /><img src="https://i.imgur.com/b.png" /></a>
        """.trimIndent()

        val parsed = ReplyRichTextParser.parse(html)
        assertEquals(
            listOf(
                "https://i.imgur.com/e.png",
                "https://i.imgur.com/a.png",
                "https://i.imgur.com/b.png",
            ),
            parsed.imageUrls,
        )
        val firstImg = parsed.blocks.first() as ReplyBlock.ImageBlock
        assertEquals(false, firstImg.inlineWithNext)
    }
}
