package me.ghui.v2er.v4.core.content

import me.ghui.v2er.v4.core.forum.ContentBlock
import me.ghui.v2er.v4.core.forum.InlineSpan
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.net.URI

/**
 * 将 V2EX HTML 与 Discourse Cooked HTML 统一解析为 [ContentBlock] 列表。
 *
 * 纯 Jsoup 实现，不依赖 Android 框架，可在 JVM 单元测试中直接运行。
 */
object HtmlContentParser {

    private val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")

    private val SKIP_TAGS = setOf(
        "script", "style", "noscript", "template", "head", "title", "meta", "link",
    )

    private val INLINE_TAGS = setOf(
        "span", "font", "u", "sub", "sup", "small", "mark", "abbr", "kbd", "samp",
        "var", "time", "q", "cite", "big", "tt", "ins", "wbr", "label",
    )

    private val INLINE_FORMAT_TAGS = setOf(
        "strong", "b", "em", "i", "del", "s", "strike", "code",
    )

    private val CONTAINER_TAGS = setOf(
        "div", "section", "article", "main", "header", "footer", "figure", "figcaption",
        "center", "body", "html",
    )

    private val STRUCTURED_TAGS = setOf(
        "blockquote", "aside", "pre", "ul", "ol", "details", "table", "hr", "p",
        "img", "a",
    ) + HEADING_TAGS

    private val MENTION_REGEX = Regex("(?<![A-Za-z0-9._%+-])@([A-Za-z0-9_][A-Za-z0-9_-]*)")
    private val MEMBER_PATH_REGEX = Regex("^/(?:member|u)/([^/]+)(?:/.*)?$")
    private val WHITESPACE_REGEX = Regex("[\\s\\u00A0]+")
    private val LANGUAGE_CLASS_REGEX = Regex("^(?:lang|language)-([A-Za-z0-9_+#.-]+)$", RegexOption.IGNORE_CASE)
    private val SCHEME_REGEX = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
    private val DIGITS_REGEX = Regex("\\d+")

    private const val MAX_DEPTH = 64
    private const val MAX_INLINE_IMAGE_DIMENSION = 48

    private val LINK_ALLOWED_SCHEMES = setOf("http", "https", "mailto", "v2er")
    private val RESOURCE_ALLOWED_SCHEMES = setOf("http", "https")

    private val NON_FLATTENABLE_TAGS = setOf(
        "blockquote", "aside", "pre", "ul", "ol", "li", "details", "table",
        "thead", "tbody", "tfoot", "tr", "td", "th", "hr",
    )

    private data class TextStyle(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val strikethrough: Boolean = false,
    )

    // ---------------------------------------------------------------------
    // 公共 API
    // ---------------------------------------------------------------------

    fun parse(html: String, baseUrl: String = ""): List<ContentBlock> {
        if (html.isBlank()) return emptyList()
        val body = Jsoup.parseBodyFragment(html).body()
        return parseNodes(body.childNodes(), baseUrl.trim(), 0)
    }

    /**
     * 递归提取所有图片 URL（含 Quote / Collapsible / List 内部），去重并保持出现顺序。
     */
    fun extractImageUrls(blocks: List<ContentBlock>): List<String> {
        val seen = LinkedHashSet<String>()

        fun walk(list: List<ContentBlock>) {
            for (block in list) {
                when (block) {
                    is ContentBlock.Image -> seen += block.url
                    is ContentBlock.Quote -> walk(block.blocks)
                    is ContentBlock.Collapsible -> walk(block.blocks)
                    is ContentBlock.BulletList -> block.items.forEach(::walk)
                    is ContentBlock.OrderedList -> block.items.forEach(::walk)
                    else -> Unit
                }
            }
        }

        walk(blocks)
        return seen.toList()
    }

    // ---------------------------------------------------------------------
    // 块级解析
    // ---------------------------------------------------------------------

    private fun parseNodes(nodes: List<Node>, baseUrl: String, depth: Int = 0): List<ContentBlock> {
        if (depth >= MAX_DEPTH) return emptyList()
        val out = mutableListOf<ContentBlock>()
        val pending = mutableListOf<InlineSpan>()

        fun flush() = flushPendingSpans(pending, out)

        for (node in nodes) {
            when (node) {
                is TextNode -> appendNodeText(node, pending)
                is Element -> {
                    if (shouldSkipElement(node)) continue
                    val tag = node.normalName()
                    when {
                        tag in SKIP_TAGS -> Unit
                        tag in HEADING_TAGS -> {
                            flush()
                            val level = tag.substring(1).toInt()
                            val spans = trimSpans(
                                parseInlineChildren(node.childNodes(), baseUrl, TextStyle(), depth + 1),
                            )
                            if (spans.any(::spanHasContent)) {
                                out += ContentBlock.Heading(level, spans)
                            }
                        }
                        tag == "p" -> {
                            flush()
                            out += parseParagraph(node, baseUrl, depth + 1)
                        }
                        tag == "blockquote" -> {
                            flush()
                            parseQuote(node, baseUrl, depth + 1)?.let { out += it }
                        }
                        tag == "aside" -> {
                            flush()
                            out += parseAside(node, baseUrl, depth + 1)
                        }
                        tag == "pre" -> {
                            flush()
                            out += parseCodeBlock(node, depth + 1)
                        }
                        tag == "ul" || tag == "ol" -> {
                            flush()
                            out += parseList(node, baseUrl, depth + 1)
                        }
                        tag == "details" -> {
                            flush()
                            out += parseDetails(node, baseUrl, depth + 1)
                        }
                        tag == "table" -> {
                            flush()
                            out += parseTable(node)
                        }
                        tag == "hr" -> {
                            flush()
                            out += ContentBlock.Divider
                        }
                        tag == "br" -> appendSpan(pending, InlineSpan.Text("\n"))
                        tag == "img" -> {
                            if (isEmojiImage(node)) {
                                emojiOf(node, baseUrl)?.let { appendSpan(pending, it) }
                            } else {
                                imageOf(node, baseUrl)?.let {
                                    flush()
                                    out += it
                                }
                            }
                        }
                        tag == "a" -> {
                            if (containsImage(node, depth + 1)) {
                                collectMixedInline(
                                    nodes = listOf(node),
                                    baseUrl = baseUrl,
                                    style = TextStyle(),
                                    pending = pending,
                                    blocks = out,
                                    linkUrl = null,
                                    depth = depth + 1,
                                )
                            } else {
                                collectInline(listOf(node), baseUrl, TextStyle(), pending, depth + 1)
                            }
                        }
                        tag in STRUCTURED_TAGS -> {
                            // 未覆盖的结构标签按容器处理
                            flush()
                            out += parseNodes(node.childNodes(), baseUrl, depth + 1)
                        }
                        tag in INLINE_TAGS || tag in INLINE_FORMAT_TAGS -> {
                            if (containsImage(node, depth + 1)) {
                                collectMixedInline(
                                    nodes = listOf(node),
                                    baseUrl = baseUrl,
                                    style = TextStyle(),
                                    pending = pending,
                                    blocks = out,
                                    linkUrl = null,
                                    depth = depth + 1,
                                )
                            } else {
                                collectInline(listOf(node), baseUrl, TextStyle(), pending, depth + 1)
                            }
                        }
                        tag in CONTAINER_TAGS -> {
                            val images = extractOnlyImages(node, baseUrl, depth + 1)
                            if (images.isNotEmpty()) {
                                flush()
                                out += images
                            } else {
                                flush()
                                out += parseNodes(node.childNodes(), baseUrl, depth + 1)
                            }
                        }
                        tag in setOf("iframe", "video", "audio", "embed", "object") -> {
                            val source = node.attr("src").trim().ifEmpty { node.attr("data").trim() }
                            val resolved = if (source.isNotEmpty()) {
                                resolveUrl(source, baseUrl, RESOURCE_ALLOWED_SCHEMES)
                            } else {
                                null
                            }
                            val text = node.text().trim()
                            if (source.isNotEmpty() && resolved == null) {
                                // 非白名单 scheme 的嵌入资源直接丢弃，不生成 HtmlFallback
                            } else if (text.isNotEmpty() || resolved != null) {
                                flush()
                                out += ContentBlock.HtmlFallback(
                                    plainText = text.ifEmpty { resolved.orEmpty() },
                                    sourceUrl = resolved,
                                )
                            }
                        }
                        else -> {
                            val images = extractOnlyImages(node, baseUrl, depth + 1)
                            if (images.isNotEmpty()) {
                                flush()
                                out += images
                            } else {
                                flush()
                                out += parseNodes(node.childNodes(), baseUrl, depth + 1)
                            }
                        }
                    }
                }
                else -> Unit
            }
        }
        flush()
        return out
    }

    private fun flushPendingSpans(pending: MutableList<InlineSpan>, out: MutableList<ContentBlock>) {
        val spans = trimSpans(pending)
        pending.clear()
        if (spans.any(::spanHasContent)) {
            out += ContentBlock.Paragraph(spans)
        }
    }

    private fun parseParagraph(p: Element, baseUrl: String, depth: Int = 0): List<ContentBlock> {
        if (depth >= MAX_DEPTH) return emptyList()
        val out = mutableListOf<ContentBlock>()
        val pending = mutableListOf<InlineSpan>()

        fun flush() = flushPendingSpans(pending, out)

        for (child in p.childNodes()) {
            when (child) {
                is TextNode -> appendNodeText(child, pending)
                is Element -> {
                    if (shouldSkipElement(child)) continue
                    val tag = child.normalName()
                    when {
                        tag in SKIP_TAGS -> Unit
                        tag == "img" -> {
                            if (isEmojiImage(child)) {
                                emojiOf(child, baseUrl)?.let { appendSpan(pending, it) }
                            } else {
                                imageOf(child, baseUrl)?.let {
                                    flush()
                                    out += it
                                }
                            }
                        }
                        containsImage(child, depth + 1) -> {
                            collectMixedInline(
                                nodes = listOf(child),
                                baseUrl = baseUrl,
                                style = TextStyle(),
                                pending = pending,
                                blocks = out,
                                linkUrl = null,
                                depth = depth + 1,
                            )
                        }
                        else -> {
                            collectInline(listOf(child), baseUrl, TextStyle(), pending, depth + 1)
                        }
                    }
                }
                else -> Unit
            }
        }
        flush()
        return out
    }

    private fun parseAside(element: Element, baseUrl: String, depth: Int = 0): List<ContentBlock> {
        return when {
            element.hasClass("meta") -> emptyList()
            element.hasClass("quote") -> listOfNotNull(parseQuote(element, baseUrl, depth))
            element.hasClass("onebox") -> parseOnebox(element, baseUrl)?.let(::listOf)
                ?: parseNodes(element.childNodes(), baseUrl, depth + 1)
            else -> parseNodes(element.childNodes(), baseUrl, depth + 1)
        }
    }

    private fun parseQuote(element: Element, baseUrl: String, depth: Int = 0): ContentBlock.Quote? {
        if (depth >= MAX_DEPTH) return null
        val author = element.attr("data-username").trim()
            .ifEmpty { null }
            ?: extractAuthorFromTitle(element)
        val floor = parseFloor(element.attr("data-post"))
            ?: extractFloorFromTitle(element)

        val innerBlockquote = element.children().firstOrNull {
            it.normalName() == "blockquote" || it.hasClass("quote-body")
        }

        val contentNodes: List<Node> = if (innerBlockquote != null) {
            innerBlockquote.childNodes()
        } else {
            element.childNodes().filterNot { node ->
                node is Element && (node.hasClass("title") || node.hasClass("meta") || node.hasClass("quote-controls"))
            }
        }

        val blocks = parseNodes(contentNodes, baseUrl, depth + 1)
        if (blocks.isEmpty()) return null
        return ContentBlock.Quote(
            author = author,
            floor = floor,
            blocks = blocks,
        )
    }

    private fun extractAuthorFromTitle(element: Element): String? {
        val title = element.children().firstOrNull { it.hasClass("title") } ?: return null
        val anchorText = title.selectFirst("a")?.text()?.trim()
        val candidate = anchorText?.takeIf { it.isNotEmpty() }
            ?: title.text().trim().substringBefore(':').trim()
        val name = candidate.removePrefix("@").trim()
        return name.ifEmpty { null }
    }

    private fun extractFloorFromTitle(element: Element): Int? {
        val title = element.children().firstOrNull { it.hasClass("title") } ?: return null
        // 形如 <a href="/t/xxx/12#/post_2"> 的楼层锚点
        title.select("a[href]").forEach { anchor ->
            val href = anchor.attr("href")
            Regex("/post_(\\d+)").find(href)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        }
        return null
    }

    private fun parseFloor(raw: String): Int? {
        if (raw.isBlank()) return null
        return DIGITS_REGEX.find(raw)?.value?.toIntOrNull()
    }

    private fun parseOnebox(element: Element, baseUrl: String): ContentBlock.LinkCard? {
        val sourceAnchor = element.selectFirst("header.source a[href]")
            ?: element.selectFirst("h3 a[href]")
            ?: element.selectFirst("a[href]")
        val rawUrl = sourceAnchor?.attr("href")?.trim().orEmpty()
            .ifEmpty { element.attr("data-onebox-src").trim() }
        val url = resolveUrl(rawUrl, baseUrl, LINK_ALLOWED_SCHEMES)

        val title = (
            element.selectFirst("h3 a")?.text()
                ?: element.selectFirst("header.source a")?.text()
                ?: sourceAnchor?.text()
                ?: element.selectFirst("h3")?.text()
            )?.trim().orEmpty()

        val description = element.select("article.onebox-body p")
            .map { it.text().trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .ifEmpty { element.selectFirst(".description")?.text()?.trim().orEmpty() }

        val thumbnail = (
            element.selectFirst("article.onebox-body img, img.thumbnail, .aspect-image img")
                ?: element.select("img").firstOrNull { img ->
                    !isEmojiImage(img) && !isDecorativeImage(img)
                }
            )?.let { img ->
                val src = img.attr("src").trim().ifEmpty { img.attr("data-src").trim() }
                resolveUrl(src, baseUrl, RESOURCE_ALLOWED_SCHEMES)
            }

        if (url == null) return null
        return ContentBlock.LinkCard(
            title = title.ifEmpty { url },
            url = url,
            description = description,
            thumbnailUrl = thumbnail,
        )
    }

    private fun parseCodeBlock(pre: Element, depth: Int = 0): List<ContentBlock> {
        if (depth >= MAX_DEPTH) return emptyList()
        val codeElement = pre.children().firstOrNull { it.normalName() == "code" } ?: pre
        val raw = extractPreformattedText(codeElement, depth + 1)
        val code = raw.trimStart('\n', '\r').trimEnd('\n', '\r')
        if (code.isBlank()) return emptyList()
        val language = extractLanguage(codeElement) ?: extractLanguage(pre)
        return listOf(ContentBlock.CodeBlock(code = code, language = language))
    }

    private fun extractPreformattedText(element: Element, depth: Int = 0): String {
        if (depth >= MAX_DEPTH) return ""
        val builder = StringBuilder()
        for (node in element.childNodes()) {
            when (node) {
                is TextNode -> builder.append(node.wholeText)
                is Element -> {
                    val tag = node.normalName()
                    when {
                        tag in SKIP_TAGS -> Unit
                        tag == "br" -> builder.append('\n')
                        else -> builder.append(extractPreformattedText(node, depth + 1))
                    }
                }
                else -> Unit
            }
        }
        return builder.toString()
    }

    private fun extractLanguage(element: Element): String? {
        for (className in element.classNames()) {
            val match = LANGUAGE_CLASS_REGEX.matchEntire(className.trim()) ?: continue
            val language = match.groupValues[1]
            if (language.isNotEmpty() && !language.equals("auto", ignoreCase = true)) {
                return language
            }
        }
        return null
    }

    private fun parseList(element: Element, baseUrl: String, depth: Int = 0): List<ContentBlock> {
        if (depth >= MAX_DEPTH) return emptyList()
        val ordered = element.normalName() == "ol"
        val start = if (ordered) element.attr("start").trim().toIntOrNull() ?: 1 else 1
        val items = element.children()
            .filter { it.normalName() == "li" }
            .map { li -> parseNodes(li.childNodes(), baseUrl, depth + 1) }
        if (items.isEmpty()) return emptyList()
        return if (ordered) {
            listOf(ContentBlock.OrderedList(start = start, items = items))
        } else {
            listOf(ContentBlock.BulletList(items = items))
        }
    }

    private fun parseDetails(details: Element, baseUrl: String, depth: Int = 0): List<ContentBlock> {
        if (depth >= MAX_DEPTH) return emptyList()
        val summaryElement = details.children().firstOrNull { it.normalName() == "summary" }
        val summary = summaryElement?.text()?.trim()?.ifEmpty { null } ?: "详情"
        val contentNodes = details.childNodes().filterNot { it === summaryElement }
        val blocks = parseNodes(contentNodes, baseUrl, depth + 1)
        return listOf(
            ContentBlock.Collapsible(
                summary = summary,
                blocks = blocks,
                initiallyExpanded = details.hasAttr("open"),
            ),
        )
    }

    private fun parseTable(table: Element): List<ContentBlock> {
        val headers = mutableListOf<String>()
        val rowElements = mutableListOf<Element>()

        for (child in table.children()) {
            when (child.normalName()) {
                "thead" -> {
                    val headerRow = child.selectFirst("tr")
                    if (headerRow != null && headers.isEmpty()) {
                        headers += headerRow.children()
                            .filter { it.normalName() == "th" || it.normalName() == "td" }
                            .map(::cellText)
                    }
                }
                "tbody", "tfoot" -> {
                    child.children()
                        .filter { it.normalName() == "tr" }
                        .forEach { rowElements.add(it) }
                }
                "tr" -> rowElements.add(child)
            }
        }

        if (headers.isEmpty() && rowElements.isNotEmpty()) {
            val firstRow = rowElements.first()
            val firstCells = firstRow.children()
                .filter { it.normalName() == "th" || it.normalName() == "td" }
            if (firstCells.isNotEmpty() && firstCells.all { it.normalName() == "th" }) {
                headers += firstCells.map(::cellText)
                rowElements.removeAt(0)
            }
        }

        val rows = rowElements.map { row ->
            row.children()
                .filter { it.normalName() == "td" || it.normalName() == "th" }
                .map(::cellText)
        }.filter { it.isNotEmpty() }

        if (headers.isEmpty() && rows.isEmpty()) return emptyList()
        return listOf(ContentBlock.Table(headers = headers, rows = rows))
    }

    private fun cellText(cell: Element): String {
        return cell.text().replace(WHITESPACE_REGEX, " ").trim()
    }

    // ---------------------------------------------------------------------
    // 行内解析
    // ---------------------------------------------------------------------

    private fun parseInlineChildren(
        nodes: List<Node>,
        baseUrl: String,
        style: TextStyle,
        depth: Int = 0,
    ): List<InlineSpan> {
        val result = mutableListOf<InlineSpan>()
        collectInline(nodes, baseUrl, style, result, depth)
        return result
    }

    private fun collectInline(
        nodes: List<Node>,
        baseUrl: String,
        style: TextStyle,
        result: MutableList<InlineSpan>,
        depth: Int = 0,
    ) {
        if (depth >= MAX_DEPTH) return
        for (node in nodes) {
            when (node) {
                is TextNode -> appendNodeText(node, result, style)
                is Element -> {
                    if (shouldSkipElement(node)) continue
                    val tag = node.normalName()
                    when (tag) {
                        in SKIP_TAGS -> Unit
                        "br" -> appendSpan(result, InlineSpan.Text("\n", style.bold, style.italic, style.strikethrough))
                        "strong", "b" -> collectInline(node.childNodes(), baseUrl, style.copy(bold = true), result, depth + 1)
                        "em", "i" -> collectInline(node.childNodes(), baseUrl, style.copy(italic = true), result, depth + 1)
                        "del", "s", "strike" -> collectInline(node.childNodes(), baseUrl, style.copy(strikethrough = true), result, depth + 1)
                        "code" -> {
                            val code = node.wholeText().trim()
                            if (code.isNotEmpty()) appendSpan(result, InlineSpan.Code(code))
                        }
                        "img" -> {
                            if (isEmojiImage(node)) {
                                emojiOf(node, baseUrl)?.let { appendSpan(result, it) }
                            }
                        }
                        "a" -> {
                            for (span in parseAnchor(node, baseUrl, depth + 1)) appendSpan(result, span)
                        }
                        "script", "style", "noscript" -> Unit
                        else -> collectInline(node.childNodes(), baseUrl, style, result, depth + 1)
                    }
                }
                else -> Unit
            }
        }
    }

    /**
     * 处理可能同时包含文本、行内元素与非 emoji 图片的行内容器：
     * 文本/行内内容进入 [pending]，遇到非 emoji 图片时先刷出当前段落再追加 [ContentBlock.Image]，
     * 保证图文按原始顺序保留而不静默丢弃图片。
     */
    private fun collectMixedInline(
        nodes: List<Node>,
        baseUrl: String,
        style: TextStyle,
        pending: MutableList<InlineSpan>,
        blocks: MutableList<ContentBlock>,
        linkUrl: String?,
        depth: Int = 0,
    ) {
        if (depth >= MAX_DEPTH) return
        for (node in nodes) {
            when (node) {
                is TextNode -> appendNodeText(node, pending, style, linkUrl)
                is Element -> {
                    if (shouldSkipElement(node)) continue
                    when (node.normalName()) {
                        in SKIP_TAGS -> Unit
                        "br" -> appendSpan(
                            pending,
                            InlineSpan.Text("\n", style.bold, style.italic, style.strikethrough),
                        )
                        "img" -> {
                            if (isEmojiImage(node)) {
                                emojiOf(node, baseUrl)?.let { appendSpan(pending, it) }
                            } else {
                                imageOf(node, baseUrl)?.let { image ->
                                    flushPendingSpans(pending, blocks)
                                    blocks += image
                                }
                            }
                        }
                        "a" -> {
                            val mention = parseMentionAnchor(node, baseUrl)
                            if (mention != null) {
                                appendSpan(pending, mention)
                                collectImagesOnly(node.childNodes(), baseUrl, pending, blocks, depth + 1)
                            } else {
                                val href = node.attr("href").trim()
                                val resolved = if (href.isNotEmpty()) {
                                    resolveUrl(href, baseUrl, LINK_ALLOWED_SCHEMES)
                                } else {
                                    null
                                }
                                collectMixedInline(
                                    nodes = node.childNodes(),
                                    baseUrl = baseUrl,
                                    style = style,
                                    pending = pending,
                                    blocks = blocks,
                                    linkUrl = resolved ?: linkUrl,
                                    depth = depth + 1,
                                )
                            }
                        }
                        "strong", "b" -> collectMixedInline(
                            node.childNodes(), baseUrl, style.copy(bold = true),
                            pending, blocks, linkUrl, depth + 1,
                        )
                        "em", "i" -> collectMixedInline(
                            node.childNodes(), baseUrl, style.copy(italic = true),
                            pending, blocks, linkUrl, depth + 1,
                        )
                        "del", "s", "strike" -> collectMixedInline(
                            node.childNodes(), baseUrl, style.copy(strikethrough = true),
                            pending, blocks, linkUrl, depth + 1,
                        )
                        "code" -> {
                            val code = node.wholeText().trim()
                            if (code.isNotEmpty()) appendSpan(pending, InlineSpan.Code(code))
                        }
                        else -> collectMixedInline(
                            node.childNodes(), baseUrl, style, pending, blocks, linkUrl, depth + 1,
                        )
                    }
                }
                else -> Unit
            }
        }
    }

    private fun collectImagesOnly(
        nodes: List<Node>,
        baseUrl: String,
        pending: MutableList<InlineSpan>,
        blocks: MutableList<ContentBlock>,
        depth: Int = 0,
    ) {
        if (depth >= MAX_DEPTH) return
        for (node in nodes) {
            if (node !is Element) continue
            if (shouldSkipElement(node)) continue
            when (node.normalName()) {
                "img" -> {
                    if (isEmojiImage(node)) {
                        emojiOf(node, baseUrl)?.let { appendSpan(pending, it) }
                    } else {
                        imageOf(node, baseUrl)?.let { image ->
                            flushPendingSpans(pending, blocks)
                            blocks += image
                        }
                    }
                }
                else -> collectImagesOnly(node.childNodes(), baseUrl, pending, blocks, depth + 1)
            }
        }
    }

    private fun parseAnchor(anchor: Element, baseUrl: String, depth: Int = 0): List<InlineSpan> {
        if (depth >= MAX_DEPTH) return emptyList()
        parseMentionAnchor(anchor, baseUrl)?.let { return listOf(it) }

        val href = anchor.attr("href").trim()
        val text = anchor.text().trim()

        if (href.isEmpty()) {
            return parseInlineChildren(anchor.childNodes(), baseUrl, TextStyle(), depth + 1)
        }

        val resolved = resolveUrl(href, baseUrl, LINK_ALLOWED_SCHEMES)
            ?: return parseInlineChildren(anchor.childNodes(), baseUrl, TextStyle(), depth + 1)
        return listOf(InlineSpan.Link(text = text.ifEmpty { resolved }, url = resolved))
    }

    private fun parseMentionAnchor(anchor: Element, baseUrl: String): InlineSpan.Mention? {
        val href = anchor.attr("href").trim()
        val text = anchor.text().trim()

        val mentionFromHref = if (href.isNotEmpty()) mentionUsernameFromHref(href, baseUrl) else null
        if (!anchor.hasClass("mention") && mentionFromHref == null) return null
        val username = mentionFromHref
            ?: text.removePrefix("@").trim().ifEmpty { href }
        return InlineSpan.Mention(
            username = username,
            displayText = text.ifEmpty { "@$username" },
        )
    }

    private fun mentionUsernameFromHref(href: String, baseUrl: String): String? {
        val uri = runCatching { URI(href) }.getOrNull()
        val hrefHost = uri?.host?.lowercase()
        if (!hrefHost.isNullOrBlank()) {
            val baseHost = runCatching { URI(baseUrl).host?.lowercase() }.getOrNull()
            if (baseHost.isNullOrBlank()) return null
            val sameSite = hrefHost == baseHost ||
                hrefHost.removePrefix("www.") == baseHost.removePrefix("www.")
            if (!sameSite) return null
        }
        val path = uri?.path ?: href
        val match = MEMBER_PATH_REGEX.matchEntire(path) ?: return null
        return match.groupValues[1].trim().ifEmpty { null }
    }

    private fun appendNodeText(
        node: TextNode,
        target: MutableList<InlineSpan>,
        style: TextStyle = TextStyle(),
        linkUrl: String? = null,
    ) {
        val normalized = normalizeText(node.wholeText)
        if (normalized.isEmpty()) return
        if (linkUrl != null) {
            if (normalized.isBlank()) {
                if (target.isNotEmpty()) {
                    appendSpan(target, InlineSpan.Link(" ", linkUrl))
                }
                return
            }
            appendSpan(target, InlineSpan.Link(normalized, linkUrl))
            return
        }
        if (normalized.isBlank()) {
            if (target.isNotEmpty()) {
                appendSpan(target, InlineSpan.Text(" ", style.bold, style.italic, style.strikethrough))
            }
            return
        }
        var lastIndex = 0
        for (match in MENTION_REGEX.findAll(normalized)) {
            if (match.range.first > lastIndex) {
                appendSpan(
                    target,
                    InlineSpan.Text(
                        text = normalized.substring(lastIndex, match.range.first),
                        bold = style.bold,
                        italic = style.italic,
                        strikethrough = style.strikethrough,
                    ),
                )
            }
            val username = match.groupValues[1]
            appendSpan(target, InlineSpan.Mention(username = username, displayText = "@$username"))
            lastIndex = match.range.last + 1
        }
        if (lastIndex < normalized.length) {
            appendSpan(
                target,
                InlineSpan.Text(
                    text = normalized.substring(lastIndex),
                    bold = style.bold,
                    italic = style.italic,
                    strikethrough = style.strikethrough,
                ),
            )
        }
    }

    private fun normalizeText(raw: String): String = raw.replace(WHITESPACE_REGEX, " ")

    private fun appendSpan(target: MutableList<InlineSpan>, span: InlineSpan) {
        when (span) {
            is InlineSpan.Text -> {
                if (span.text.isEmpty()) return
                val last = target.lastOrNull()
                if (last is InlineSpan.Text &&
                    last.bold == span.bold &&
                    last.italic == span.italic &&
                    last.strikethrough == span.strikethrough
                ) {
                    target[target.lastIndex] = last.copy(text = last.text + span.text)
                } else {
                    target += span
                }
            }
            is InlineSpan.Link -> {
                val last = target.lastOrNull()
                if (last is InlineSpan.Link && last.url == span.url) {
                    target[target.lastIndex] = last.copy(text = last.text + span.text)
                } else {
                    target += span
                }
            }
            else -> target += span
        }
    }

    private fun trimSpans(spans: List<InlineSpan>): List<InlineSpan> {
        val list = spans.toMutableList()
        while (list.isNotEmpty()) {
            val first = list.first()
            when (first) {
                is InlineSpan.Text -> {
                    if (first.text.isBlank()) {
                        list.removeAt(0)
                        continue
                    }
                    val trimmed = first.text.trimStart()
                    if (trimmed != first.text) {
                        if (trimmed.isEmpty()) {
                            list.removeAt(0)
                        } else {
                            list[0] = first.copy(text = trimmed)
                        }
                    }
                }
                is InlineSpan.Link -> {
                    val trimmed = first.text.trimStart()
                    if (trimmed.isEmpty()) {
                        list.removeAt(0)
                        continue
                    }
                    if (trimmed != first.text) {
                        list[0] = first.copy(text = trimmed)
                    }
                }
                else -> Unit
            }
            break
        }
        while (list.isNotEmpty()) {
            val last = list.last()
            when (last) {
                is InlineSpan.Text -> {
                    if (last.text.isBlank()) {
                        list.removeAt(list.lastIndex)
                        continue
                    }
                    val trimmed = last.text.trimEnd()
                    if (trimmed != last.text) {
                        if (trimmed.isEmpty()) {
                            list.removeAt(list.lastIndex)
                        } else {
                            list[list.lastIndex] = last.copy(text = trimmed)
                        }
                    }
                }
                is InlineSpan.Link -> {
                    val trimmed = last.text.trimEnd()
                    if (trimmed.isEmpty()) {
                        list.removeAt(list.lastIndex)
                        continue
                    }
                    if (trimmed != last.text) {
                        list[list.lastIndex] = last.copy(text = trimmed)
                    }
                }
                else -> Unit
            }
            break
        }
        return list.mapNotNull { span ->
            if (span is InlineSpan.Link) {
                val trimmed = span.text.trim()
                when {
                    trimmed.isEmpty() -> null
                    trimmed != span.text -> span.copy(text = trimmed)
                    else -> span
                }
            } else {
                span
            }
        }
    }

    private fun spanHasContent(span: InlineSpan): Boolean = when (span) {
        is InlineSpan.Text -> span.text.isNotBlank()
        is InlineSpan.Link -> span.text.isNotBlank() || span.url.isNotBlank()
        is InlineSpan.Code -> span.code.isNotBlank()
        is InlineSpan.Mention -> span.username.isNotBlank()
        is InlineSpan.Emoji -> span.shortcode.isNotBlank() || span.unicode != null || span.imageUrl != null
    }

    // ---------------------------------------------------------------------
    // 图片与噪音过滤
    // ---------------------------------------------------------------------

    private fun shouldSkipElement(element: Element): Boolean {
        val tag = element.normalName()
        if (tag in SKIP_TAGS) return true
        if (element.hasClass("meta")) return true
        return false
    }

    private fun isEmojiImage(image: Element): Boolean {
        if (image.hasClass("emoji")) return true
        if (image.classNames().any { it in DECORATIVE_IMAGE_CLASSES }) return false
        if (hasExcludedAncestor(image)) return false
        val width = image.attr("width").trim().toIntOrNull() ?: return false
        val height = image.attr("height").trim().toIntOrNull() ?: return false
        if (width <= 0 || height <= 0) return false
        if (width > MAX_INLINE_IMAGE_DIMENSION || height > MAX_INLINE_IMAGE_DIMENSION) return false
        return !isWrappedByAnchorLink(image)
    }

    private fun isWrappedByAnchorLink(image: Element): Boolean {
        var parent = image.parent()
        while (parent != null) {
            if (parent.normalName() == "a" && parent.attr("href").trim().isNotEmpty()) return true
            parent = parent.parent()
        }
        return false
    }

    private fun containsImage(element: Element, depth: Int = 0): Boolean {
        if (depth >= MAX_DEPTH) return false
        for (node in element.childNodes()) {
            if (node !is Element) continue
            if (node.normalName() == "img") return true
            if (!shouldSkipElement(node) && containsImage(node, depth + 1)) return true
        }
        return false
    }

    private fun isDecorativeImage(image: Element): Boolean {
        if (isEmojiImage(image)) return true
        return image.classNames().any { it in DECORATIVE_IMAGE_CLASSES }
    }

    private val DECORATIVE_IMAGE_CLASSES = setOf(
        "emoji", "avatar", "avatar-image", "user-avatar", "site-icon", "favicon",
    )

    private fun hasExcludedAncestor(element: Element): Boolean {
        var parent = element.parent()
        while (parent != null) {
            if (parent.hasClass("avatar") || parent.hasClass("site-icon") || parent.hasClass("meta")) {
                return true
            }
            parent = parent.parent()
        }
        return false
    }

    private fun imageOf(element: Element, baseUrl: String): ContentBlock.Image? {
        if (isDecorativeImage(element)) return null
        if (hasExcludedAncestor(element)) return null
        val src = element.attr("src").trim()
            .ifEmpty { element.attr("data-src").trim() }
            .ifEmpty { element.attr("data-canonical-src").trim() }
        if (src.isEmpty() || src.startsWith("data:", ignoreCase = true)) return null
        val url = resolveUrl(src, baseUrl, RESOURCE_ALLOWED_SCHEMES) ?: return null
        return ContentBlock.Image(
            url = url,
            alt = element.attr("alt").trim(),
            width = element.attr("width").trim().toIntOrNull(),
            height = element.attr("height").trim().toIntOrNull(),
        )
    }

    private fun emojiOf(element: Element, baseUrl: String): InlineSpan.Emoji? {
        val alt = element.attr("alt").trim()
        val title = element.attr("title").trim()
        val shortcode = alt.trim(':').ifEmpty { title.trim(':') }
        val src = element.attr("src").trim().ifEmpty { element.attr("data-src").trim() }
        val imageUrl = resolveUrl(src, baseUrl, RESOURCE_ALLOWED_SCHEMES)
        val rawUnicode = alt.takeIf {
            it.isNotEmpty() && !it.startsWith(":") && it != "emoji" &&
                (isUnicodeEmoji(it) || imageUrl == null)
        }
        if (shortcode.isEmpty() && rawUnicode == null && imageUrl == null) return null
        return InlineSpan.Emoji(
            shortcode = shortcode,
            imageUrl = imageUrl,
            unicode = rawUnicode,
        )
    }

    private fun isUnicodeEmoji(text: String): Boolean {
        if (text.isEmpty()) return false
        var hasEmoji = false
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            index += Character.charCount(codePoint)
            when {
                Character.isWhitespace(codePoint) -> Unit
                codePoint == 0xFE0E || codePoint == 0xFE0F ||
                    codePoint == 0x200D || codePoint == 0x20E3 -> Unit
                isEmojiCodePoint(codePoint) -> hasEmoji = true
                else -> return false
            }
        }
        return hasEmoji
    }

    private fun isEmojiCodePoint(codePoint: Int): Boolean {
        return codePoint in 0x1F000..0x1FAFF ||
            codePoint in 0x2600..0x27BF ||
            codePoint in 0x2B00..0x2BFF ||
            codePoint in 0x2300..0x23FF ||
            codePoint == 0x3030 || codePoint == 0x303D ||
            codePoint == 0x3297 || codePoint == 0x3299 ||
            codePoint == 0x203C || codePoint == 0x2049 ||
            codePoint == 0x2122 || codePoint == 0x2139 ||
            codePoint == 0x24C2 || codePoint == 0x25AA ||
            codePoint == 0x25AB || codePoint == 0x25B6 ||
            codePoint == 0x25C0 || codePoint == 0x25FB ||
            codePoint == 0x25FC || codePoint == 0x25FD ||
            codePoint == 0x25FE
    }

    /**
     * 若 [element]（或其子树）只包含图片（允许包裹链接、空白与 `.meta` 噪音），
     * 返回提取出的图片块；否则返回空列表。
     */
    private fun extractOnlyImages(element: Element, baseUrl: String, depth: Int = 0): List<ContentBlock.Image> {
        if (depth >= MAX_DEPTH) return emptyList()
        val images = mutableListOf<ContentBlock.Image>()

        fun walk(node: Node, currentDepth: Int): Boolean {
            if (currentDepth >= MAX_DEPTH) return false
            return when (node) {
                is TextNode -> node.wholeText.isBlank()
                is Element -> {
                    val tag = node.normalName()
                    when {
                        tag in SKIP_TAGS -> true
                        node.hasClass("meta") -> true
                        tag in NON_FLATTENABLE_TAGS -> false
                        tag == "img" -> {
                            if (isEmojiImage(node)) {
                                false
                            } else {
                                imageOf(node, baseUrl)?.let { images += it }
                                true
                            }
                        }
                        tag == "br" -> true
                        else -> node.childNodes().all { walk(it, currentDepth + 1) }
                    }
                }
                else -> true
            }
        }

        val pure = walk(element, depth)
        return if (pure && images.isNotEmpty()) images else emptyList()
    }

    // ---------------------------------------------------------------------
    // URL 处理
    // ---------------------------------------------------------------------

    internal fun resolveUrl(
        raw: String,
        baseUrl: String,
        allowedSchemes: Set<String> = LINK_ALLOWED_SCHEMES,
    ): String? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        // 拒绝含控制字符的地址，避免通过换行/制表符拆分绕过 scheme 校验
        if (value.any { it.isISOControl() }) return null

        // 协议相对 URL：//host/path
        if (value.startsWith("//")) {
            val baseScheme = baseUrl.trim().substringBefore("://", missingDelimiterValue = "")
                .lowercase()
                .takeIf { baseUrl.contains("://") && it in RESOURCE_ALLOWED_SCHEMES }
                ?: "https"
            val url = "$baseScheme:$value"
            return url.takeIf { isSchemeAllowed(it, allowedSchemes) }
        }

        // 已是完整 URL（含任意 scheme）：仅放行白名单
        if (SCHEME_REGEX.containsMatchIn(value)) {
            return value.takeIf { isSchemeAllowed(it, allowedSchemes) }
        }

        val base = baseUrl.trim()
        if (base.isEmpty()) return value

        val resolved = try {
            URI(base).resolve(value).toString()
        } catch (_: Exception) {
            if (value.startsWith("/")) {
                val schemeEnd = base.indexOf("://")
                if (schemeEnd >= 0) {
                    val pathStart = base.indexOf('/', schemeEnd + 3)
                    if (pathStart > 0) {
                        base.substring(0, pathStart) + value
                    } else {
                        base.trimEnd('/') + value
                    }
                } else {
                    base.trimEnd('/') + value
                }
            } else {
                base.trimEnd('/') + "/" + value
            }
        }
        return resolved.takeIf { isSchemeAllowed(it, allowedSchemes) }
    }

    private fun isSchemeAllowed(url: String, allowedSchemes: Set<String>): Boolean {
        val scheme = SCHEME_REGEX.find(url)?.value?.removeSuffix(":")?.lowercase() ?: return true
        return scheme in allowedSchemes
    }
}
