package me.ghui.v2er.v3.core.ui.html

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

sealed interface ReplySpanStyle {
    data object Bold : ReplySpanStyle
    data object Italic : ReplySpanStyle
    data object Strikethrough : ReplySpanStyle
    data object InlineCode : ReplySpanStyle
    data class Link(val url: String) : ReplySpanStyle
    data class MemberMention(val username: String) : ReplySpanStyle
}

data class ReplySpan(
    val start: Int,
    val end: Int,
    val style: ReplySpanStyle,
)

sealed interface ReplyBlock {
    data class TextBlock(
        val text: String,
        val spans: List<ReplySpan>,
        val isQuote: Boolean = false,
    ) : ReplyBlock

    data class CodeBlock(
        val code: String,
    ) : ReplyBlock

    data class ImageBlock(
        val url: String,
        val index: Int,
    ) : ReplyBlock
}

data class ParsedReplyContent(
    val blocks: List<ReplyBlock>,
    val imageUrls: List<String>,
)

object ReplyRichTextParser {

    private const val PARSE_CACHE_MAX_SIZE = 512

    private val MEMBER_PATH_REGEX = Regex("^(?:https?://[^/]+)?/member/([A-Za-z0-9_\\-]+)(?:[/?#].*)?$", RegexOption.IGNORE_CASE)
    private val PLAIN_MENTION_REGEX = Regex("(?<![A-Za-z0-9_@])@([A-Za-z0-9_\\-]{1,32})")
    private val COMPLEX_HTML_TAG_REGEX = Regex("<(?:table|iframe|video|audio|svg)\\b", RegexOption.IGNORE_CASE)

    private val cacheLock = Any()
    private val parseCache = object : LinkedHashMap<String, ParsedReplyContent>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ParsedReplyContent>?): Boolean =
            size > PARSE_CACHE_MAX_SIZE
    }

    fun requiresWebView(html: String): Boolean =
        html.isNotBlank() && COMPLEX_HTML_TAG_REGEX.containsMatchIn(html)

    fun prewarm(htmlList: List<String>, baseUrl: String = HtmlSanitizer.DEFAULT_BASE_URL) {
        for (html in htmlList) {
            if (html.isNotBlank()) {
                parse(html, baseUrl)
            }
        }
    }

    fun parse(
        html: String,
        baseUrl: String = HtmlSanitizer.DEFAULT_BASE_URL,
    ): ParsedReplyContent {
        if (html.isBlank()) {
            return ParsedReplyContent(blocks = emptyList(), imageUrls = emptyList())
        }

        val cacheKey = "$baseUrl\u0000$html"
        synchronized(cacheLock) {
            parseCache[cacheKey]?.let { return it }
        }

        val doc = Jsoup.parseBodyFragment(html, baseUrl)
        val blocks = mutableListOf<ReplyBlock>()
        val imageUrls = mutableListOf<String>()

        val currentText = StringBuilder()
        val currentSpans = mutableListOf<ReplySpan>()

        fun flushTextBlock(isQuote: Boolean = false) {
            val raw = currentText.toString()
            if (raw.isBlank()) {
                currentText.clear()
                currentSpans.clear()
                return
            }
            val leadingTrim = raw.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            val trailingTrim = raw.indexOfLast { !it.isWhitespace() } + 1
            val trimmed = raw.substring(leadingTrim, trailingTrim)

            val adjustedSpans = currentSpans.mapNotNull { span ->
                val s = (span.start - leadingTrim).coerceIn(0, trimmed.length)
                val e = (span.end - leadingTrim).coerceIn(0, trimmed.length)
                if (e > s) span.copy(start = s, end = e) else null
            }.toMutableList()

            appendPlainMentions(trimmed, adjustedSpans)

            blocks.add(
                ReplyBlock.TextBlock(
                    text = trimmed,
                    spans = adjustedSpans,
                    isQuote = isQuote,
                ),
            )
            currentText.clear()
            currentSpans.clear()
        }

        fun ensureNewLine() {
            if (currentText.isNotEmpty() && !currentText.endsWith("\n")) {
                currentText.append('\n')
            }
        }

        fun walkInline(node: Node) {
            when (node) {
                is TextNode -> {
                    val text = node.wholeText
                    if (text.isNotEmpty()) {
                        currentText.append(text)
                    }
                }
                is Element -> {
                    when (val tag = node.tagName().lowercase()) {
                        "br" -> currentText.append('\n')
                        "img" -> {
                            val rawSrc = node.attr("src").ifBlank { node.attr("data-src") }
                            val resolved = HtmlSanitizer.normalizeUrl(rawSrc, baseUrl)
                            if (resolved.isNotBlank()) {
                                flushTextBlock()
                                val index = imageUrls.size
                                imageUrls.add(resolved)
                                blocks.add(ReplyBlock.ImageBlock(url = resolved, index = index))
                            }
                        }
                        "pre" -> {
                            flushTextBlock()
                            val codeText = node.wholeText().trim('\n', '\r')
                            if (codeText.isNotBlank()) {
                                blocks.add(ReplyBlock.CodeBlock(code = codeText))
                            }
                        }
                        "blockquote" -> {
                            flushTextBlock()
                            val quoteText = StringBuilder()
                            val quoteSpans = mutableListOf<ReplySpan>()
                            extractSimpleText(node, baseUrl, quoteText, quoteSpans)
                            val rawQuote = quoteText.toString()
                            if (rawQuote.isNotBlank()) {
                                val lead = rawQuote.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                                val trail = rawQuote.indexOfLast { !it.isWhitespace() } + 1
                                val trimmed = rawQuote.substring(lead, trail)
                                val adjusted = quoteSpans.mapNotNull { span ->
                                    val s = (span.start - lead).coerceIn(0, trimmed.length)
                                    val e = (span.end - lead).coerceIn(0, trimmed.length)
                                    if (e > s) span.copy(start = s, end = e) else null
                                }.toMutableList()
                                appendPlainMentions(trimmed, adjusted)
                                blocks.add(
                                    ReplyBlock.TextBlock(
                                        text = trimmed,
                                        spans = adjusted,
                                        isQuote = true,
                                    ),
                                )
                            }
                        }
                        "a" -> {
                            // If <a> wraps only an <img> with no visible text, emit ImageBlock
                            val childImg = node.selectFirst("img")
                            if (childImg != null && node.text().isBlank()) {
                                walkInline(childImg)
                                return
                            }
                            val href = node.attr("href").trim()
                            val memberMatch = MEMBER_PATH_REGEX.matchEntire(href)
                            var start = currentText.length
                            if (memberMatch != null && currentText.endsWith("@")) {
                                // Include preceding '@' in the clickable mention span
                                start -= 1
                            }
                            for (child in node.childNodes()) {
                                walkInline(child)
                            }
                            val end = currentText.length
                            if (end > start && href.isNotBlank()) {
                                val style = if (memberMatch != null) {
                                    ReplySpanStyle.MemberMention(memberMatch.groupValues[1])
                                } else {
                                    ReplySpanStyle.Link(HtmlSanitizer.normalizeUrl(href, baseUrl))
                                }
                                currentSpans.add(ReplySpan(start = start, end = end, style = style))
                            }
                        }
                        "code" -> {
                            val start = currentText.length
                            for (child in node.childNodes()) {
                                walkInline(child)
                            }
                            val end = currentText.length
                            if (end > start) {
                                currentSpans.add(ReplySpan(start, end, ReplySpanStyle.InlineCode))
                            }
                        }
                        "b", "strong" -> {
                            val start = currentText.length
                            for (child in node.childNodes()) {
                                walkInline(child)
                            }
                            val end = currentText.length
                            if (end > start) {
                                currentSpans.add(ReplySpan(start, end, ReplySpanStyle.Bold))
                            }
                        }
                        "i", "em" -> {
                            val start = currentText.length
                            for (child in node.childNodes()) {
                                walkInline(child)
                            }
                            val end = currentText.length
                            if (end > start) {
                                currentSpans.add(ReplySpan(start, end, ReplySpanStyle.Italic))
                            }
                        }
                        "del", "s", "strike" -> {
                            val start = currentText.length
                            for (child in node.childNodes()) {
                                walkInline(child)
                            }
                            val end = currentText.length
                            if (end > start) {
                                currentSpans.add(ReplySpan(start, end, ReplySpanStyle.Strikethrough))
                            }
                        }
                        "p", "div", "li", "h1", "h2", "h3", "h4", "h5", "h6" -> {
                            ensureNewLine()
                            if (tag == "li") {
                                currentText.append("• ")
                            }
                            for (child in node.childNodes()) {
                                walkInline(child)
                            }
                            ensureNewLine()
                        }
                        "script", "style" -> Unit
                        else -> {
                            for (child in node.childNodes()) {
                                walkInline(child)
                            }
                        }
                    }
                }
            }
        }

        for (child in doc.body().childNodes()) {
            walkInline(child)
        }
        flushTextBlock()

        val parsed = ParsedReplyContent(
            blocks = blocks,
            imageUrls = imageUrls,
        )
        synchronized(cacheLock) {
            parseCache[cacheKey] = parsed
        }
        return parsed
    }

    private fun extractSimpleText(
        element: Element,
        baseUrl: String,
        out: StringBuilder,
        spans: MutableList<ReplySpan>,
    ) {
        for (child in element.childNodes()) {
            when (child) {
                is TextNode -> out.append(child.wholeText)
                is Element -> when (child.tagName().lowercase()) {
                    "br" -> out.append('\n')
                    "a" -> {
                        val href = child.attr("href").trim()
                        val memberMatch = MEMBER_PATH_REGEX.matchEntire(href)
                        var start = out.length
                        if (memberMatch != null && out.endsWith("@")) {
                            start -= 1
                        }
                        extractSimpleText(child, baseUrl, out, spans)
                        val end = out.length
                        if (end > start && href.isNotBlank()) {
                            val style = if (memberMatch != null) {
                                ReplySpanStyle.MemberMention(memberMatch.groupValues[1])
                            } else {
                                ReplySpanStyle.Link(HtmlSanitizer.normalizeUrl(href, baseUrl))
                            }
                            spans.add(ReplySpan(start, end, style))
                        }
                    }
                    "code" -> {
                        val start = out.length
                        extractSimpleText(child, baseUrl, out, spans)
                        val end = out.length
                        if (end > start) spans.add(ReplySpan(start, end, ReplySpanStyle.InlineCode))
                    }
                    "p", "div" -> {
                        if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                        extractSimpleText(child, baseUrl, out, spans)
                        if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                    }
                    "script", "style" -> Unit
                    else -> extractSimpleText(child, baseUrl, out, spans)
                }
            }
        }
    }

    private fun appendPlainMentions(
        text: String,
        spans: MutableList<ReplySpan>,
    ) {
        for (match in PLAIN_MENTION_REGEX.findAll(text)) {
            val start = match.range.first
            val end = match.range.last + 1
            val overlapsExisting = spans.any { existing ->
                (existing.style is ReplySpanStyle.Link ||
                    existing.style is ReplySpanStyle.MemberMention ||
                    existing.style is ReplySpanStyle.InlineCode) &&
                    start < existing.end && end > existing.start
            }
            if (!overlapsExisting) {
                spans.add(
                    ReplySpan(
                        start = start,
                        end = end,
                        style = ReplySpanStyle.MemberMention(match.groupValues[1]),
                    ),
                )
            }
        }
    }
}
