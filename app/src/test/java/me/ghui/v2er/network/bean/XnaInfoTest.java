package me.ghui.v2er.network.bean;

import org.junit.Test;

import me.ghui.v2er.network.APIService;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class XnaInfoTest {

    @Test
    public void parsesXnaEntry() {
        String html = "<div id=\"Wrapper\"><div class=\"xna-entry cell\">"
                + "<div class=\"xna-entry-avatar-container\"><a href=\"/member/alice\">"
                + "<img class=\"avatar\" src=\"https://cdn.v2ex.com/avatar/1.png\"></a></div>"
                + "<div class=\"xna-entry-main-container\">"
                + "<div class=\"xna-entry-title\"><a href=\"https://example.com/post\" "
                + "class=\"topic-link\">Example post</a></div>"
                + "<div class=\"xna-entry-info\">"
                + "<span class=\"xna-entry-source\"><a href=\"https://example.com/\">Example blog</a></span>"
                + "<span class=\"xna-source-author\"><a href=\"/member/alice\">alice</a></span>"
                + "<span class=\"xna-entry-date\">1 hour ago</span>"
                + "</div></div></div></div>";

        XnaInfo info = APIService.fruit().fromHtml(html, XnaInfo.class);

        assertNotNull(info);
        assertTrue(info.isValid());
        assertFalse(info.hasMore());
        assertEquals(1, info.getItems().size());
        XnaInfo.Item item = info.getItems().get(0);
        assertEquals("Example post", item.getTitle());
        assertEquals("https://example.com/post", item.getLink());
        assertEquals("Example blog", item.getSource());
        assertEquals("alice", item.getAuthor());
        assertEquals("1 hour ago", item.getTime());
        assertEquals("https://cdn.v2ex.com/avatar/1.png", item.getAvatar());
    }

    @Test
    public void fullPageHasMore() {
        StringBuilder html = new StringBuilder("<div id=\"Wrapper\">");
        for (int i = 0; i < XnaInfo.PAGE_SIZE; i++) {
            html.append("<div class=\"xna-entry\"><div class=\"xna-entry-title\">")
                    .append("<a class=\"topic-link\" href=\"https://example.com/").append(i)
                    .append("\">Post</a></div></div>");
        }
        html.append("</div>");

        XnaInfo info = APIService.fruit().fromHtml(html.toString(), XnaInfo.class);

        assertNotNull(info);
        assertEquals(XnaInfo.PAGE_SIZE, info.getItems().size());
        assertTrue(info.hasMore());
    }
}
