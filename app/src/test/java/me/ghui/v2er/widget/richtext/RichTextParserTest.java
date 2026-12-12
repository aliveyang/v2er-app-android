package me.ghui.v2er.widget.richtext;

import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class RichTextParserTest {

    @After
    public void tearDown() {
        RichTextParseCache.clear();
    }

    @Test
    public void decodesCloudflareEmail() {
        String source = "<a href=\"/cdn-cgi/l/email-protection\" data-cfemail=\"107150723e737f7d\">x</a>";
        RichTextParseCache.ParsedRichText parsed = RichTextParseCache.parse(source);
        assertTrue(parsed.getHtml().contains("a@b.com"));
        assertFalse(parsed.getHtml().contains("data-cfemail"));
        assertTrue(parsed.getHtml().contains("mailto:a@b.com"));
    }

    @Test
    public void extractsImageUrls() {
        String source = "<p>hi</p><img src=\"https://example.com/a.png\">";
        RichTextParseCache.ParsedRichText parsed = RichTextParseCache.parse(source);
        assertEquals(1, parsed.getImages().size());
        assertEquals("https://example.com/a.png", parsed.getImages().get(0).getUrl());
    }

    @Test
    public void reusesCachedParseResult() {
        String source = "<p>cache me</p>";
        RichTextParseCache.ParsedRichText first = RichTextParseCache.parse(source);
        RichTextParseCache.ParsedRichText second = RichTextParseCache.parse(source);
        assertSame(first, second);
        assertTrue(parsedIsEmpty(first));
    }

    private boolean parsedIsEmpty(RichTextParseCache.ParsedRichText parsed) {
        return parsed.getImages() != null && parsed.getImages().isEmpty();
    }
}
