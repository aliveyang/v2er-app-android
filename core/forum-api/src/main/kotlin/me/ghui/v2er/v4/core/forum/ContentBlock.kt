package me.ghui.v2er.v4.core.forum

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 统一行内富文本片段，供纯 Compose 原生文本渲染使用。
 */
@Serializable
sealed interface InlineSpan {
    @Serializable
    @SerialName("t")
    data class Text(
        val text: String,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val strikethrough: Boolean = false,
    ) : InlineSpan

    @Serializable
    @SerialName("l")
    data class Link(
        val text: String,
        val url: String,
    ) : InlineSpan

    @Serializable
    @SerialName("c")
    data class Code(val code: String) : InlineSpan

    @Serializable
    @SerialName("m")
    data class Mention(
        val username: String,
        val displayText: String = "@$username",
    ) : InlineSpan

    @Serializable
    @SerialName("e")
    data class Emoji(
        val shortcode: String,
        val imageUrl: String? = null,
        val unicode: String? = null,
    ) : InlineSpan
}

/**
 * 统一块级内容模型：所有站点的 HTML/Markdown 正文与回复统一解析为此结构，
 * 彻底摆脱主帖 WebView，保证跨站一致的极简排版、主题色与图库灯箱体验。
 */
@Serializable
sealed interface ContentBlock {
    @Serializable
    @SerialName("p")
    data class Paragraph(val spans: List<InlineSpan>) : ContentBlock

    @Serializable
    @SerialName("h")
    data class Heading(
        val level: Int,
        val spans: List<InlineSpan>,
    ) : ContentBlock {
        init {
            require(level in 1..6) { "heading level must be in 1..6, was $level" }
        }
    }

    @Serializable
    @SerialName("q")
    data class Quote(
        val author: String? = null,
        val floor: Int? = null,
        val blocks: List<ContentBlock>,
    ) : ContentBlock

    @Serializable
    @SerialName("cb")
    data class CodeBlock(
        val code: String,
        val language: String? = null,
    ) : ContentBlock

    @Serializable
    @SerialName("img")
    data class Image(
        val url: String,
        val alt: String = "",
        val width: Int? = null,
        val height: Int? = null,
    ) : ContentBlock

    @Serializable
    @SerialName("ul")
    data class BulletList(
        val items: List<List<ContentBlock>>,
    ) : ContentBlock

    @Serializable
    @SerialName("ol")
    data class OrderedList(
        val start: Int = 1,
        val items: List<List<ContentBlock>>,
    ) : ContentBlock

    @Serializable
    @SerialName("col")
    data class Collapsible(
        val summary: String,
        val blocks: List<ContentBlock>,
        val initiallyExpanded: Boolean = false,
    ) : ContentBlock

    @Serializable
    @SerialName("tbl")
    data class Table(
        val headers: List<String>,
        val rows: List<List<String>>,
    ) : ContentBlock

    @Serializable
    @SerialName("card")
    data class LinkCard(
        val title: String,
        val url: String,
        val description: String = "",
        val thumbnailUrl: String? = null,
    ) : ContentBlock

    @Serializable
    @SerialName("hr")
    data object Divider : ContentBlock

    /**
     * 极端无法原生表达的富媒体片段（如复杂嵌入式组件）的温和降级，提供外链查看入口。
     */
    @Serializable
    @SerialName("fb")
    data class HtmlFallback(
        val plainText: String,
        val sourceUrl: String? = null,
    ) : ContentBlock
}
