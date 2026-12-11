package me.ghui.v2er.network.bean;

import org.junit.Test;

import me.ghui.v2er.network.APIService;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class NodeTopicInfoTest {

    @Test
    public void parsesCurrentNodePageMarkup() {
        String html = "<div id=\"Wrapper\"><div class=\"box\">"
                + "<div class=\"cell from_1 t_123\"><table><tr>"
                + "<td><img class=\"avatar\" src=\"https://cdn.v2ex.com/avatar/1.png\"></td>"
                + "<td><span class=\"item_title\"><a href=\"/t/123#reply1\" class=\"topic-link\">"
                + "Test topic</a></span>"
                + "<span class=\"topic_info\"><strong><a href=\"/member/alice\">alice</a></strong>"
                + " &nbsp;•&nbsp; <span title=\"2026-12-12 00:00:00 +08:00\">11 mins ago</span>"
                + " &nbsp;•&nbsp; Lastly replied by <strong><a href=\"/member/bob\">bob</a></strong></span>"
                + "</td><td><a href=\"/t/123#reply1\" class=\"count_livid\">12</a></td>"
                + "</tr></table></div></div></div>";

        NodeTopicInfo info = APIService.fruit().fromHtml(html, NodeTopicInfo.class);

        assertNotNull(info);
        assertTrue(info.isValid());
        assertEquals(1, info.getItems().size());
        NodeTopicInfo.Item item = info.getItems().get(0);
        assertEquals("alice", item.getUserName());
        assertEquals("Test topic", item.getTitle());
        assertEquals("11 mins ago", item.getTime());
        assertEquals(12, item.getCommentNum());
        assertEquals("/t/123#reply1", item.getTopicLink());
    }

    @Test
    public void parsesMobileNodePageMarkup() {
        String html = "<div id=\"Wrapper\"><div class=\"box\">"
                + "<div class=\"cell\"><table><tr>"
                + "<td><img class=\"avatar\" src=\"https://cdn.v2ex.com/avatar/1.png\"></td>"
                + "<td><span class=\"item_title\"><a href=\"/t/124#reply0\" class=\"topic-link\">"
                + "Mobile topic</a></span>"
                + "<span class=\"small fade\"><strong>alice</strong> &nbsp;•&nbsp; "
                + "23 characters &nbsp;•&nbsp; 28 views</span>"
                + "</td><td><a href=\"/t/124#reply0\" class=\"count_livid\">3</a></td>"
                + "</tr></table></div></div></div>";

        NodeTopicInfo info = APIService.fruit().fromHtml(html, NodeTopicInfo.class);

        assertNotNull(info);
        assertTrue(info.isValid());
        NodeTopicInfo.Item item = info.getItems().get(0);
        assertEquals("alice", item.getUserName());
        assertEquals("Mobile topic", item.getTitle());
        assertEquals("28 views", item.getTime());
        assertEquals(3, item.getCommentNum());
    }
}
