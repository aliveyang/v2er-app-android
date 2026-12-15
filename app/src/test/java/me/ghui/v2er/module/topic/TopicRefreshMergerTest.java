package me.ghui.v2er.module.topic;

import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import me.ghui.v2er.network.bean.TopicBasicInfo;
import me.ghui.v2er.network.bean.TopicInfo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TopicRefreshMergerTest {

    @Test
    public void mergesUpdatedRepliesAndPreservesLoadedPages() throws Exception {
        TopicInfo.HeaderInfo oldHeader = header("old-title");
        TopicInfo.HeaderInfo newHeader = header("new-title");
        TopicInfo.ContentInfo oldContent = content("old-body");
        TopicInfo.ContentInfo newContent = content("new-body");
        List<TopicInfo.Item> current = new ArrayList<>(Arrays.asList(
                oldHeader, oldContent, new TopicInfo.ReplySortHeader(3,
                        TopicInfo.ReplySortType.BY_TIME),
                reply(1, "1", "one"),
                reply(2, "2", "two-old"),
                reply(3, "3", "three")));
        List<TopicInfo.Item> incoming = new ArrayList<>(Arrays.asList(
                newHeader, newContent, new TopicInfo.ReplySortHeader(2,
                        TopicInfo.ReplySortType.BY_TIME),
                reply(2, "2", "two-new"),
                reply(4, "4", "four")));

        List<TopicInfo.Item> merged = TopicRefreshMerger.merge(current, incoming,
                true, TopicInfo.ReplySortType.BY_TIME);

        assertEquals(7, merged.size());
        assertTrue(merged.get(0) == newHeader);
        assertTrue(merged.get(1) == newContent);
        TopicInfo.ReplySortHeader sortHeader =
                (TopicInfo.ReplySortHeader) merged.get(2);
        assertEquals(4, sortHeader.getReplyCount());
        assertEquals(1, ((TopicInfo.Reply) merged.get(3)).getFloorNumber());
        assertEquals("two-new",
                ((TopicInfo.Reply) merged.get(4)).getReplyContent());
        assertEquals(3, ((TopicInfo.Reply) merged.get(5)).getFloorNumber());
        assertEquals(4, ((TopicInfo.Reply) merged.get(6)).getFloorNumber());
    }

    @Test
    public void reverseOrderKeepsDescendingFloors() throws Exception {
        List<TopicInfo.Item> current = new ArrayList<>(Arrays.asList(
                header("title"), content("body"),
                reply(9, "9", "nine"), reply(8, "8", "eight")));
        List<TopicInfo.Item> incoming = new ArrayList<>(Arrays.asList(
                header("title"), content("body"),
                reply(10, "10", "ten"), reply(9, "9", "nine-new")));

        List<TopicInfo.Item> merged = TopicRefreshMerger.merge(current, incoming,
                false, TopicInfo.ReplySortType.BY_TIME);

        assertEquals(10, ((TopicInfo.Reply) merged.get(3)).getFloorNumber());
        assertEquals("nine-new",
                ((TopicInfo.Reply) merged.get(4)).getReplyContent());
        assertEquals(8, ((TopicInfo.Reply) merged.get(5)).getFloorNumber());
    }

    @Test
    public void computesAnchorKeysAndKnownContent() throws Exception {
        TopicInfo.Reply reply = reply(5, "42", "reply");
        assertEquals("header", TopicRefreshMerger.itemKey(header("title")));
        assertEquals("content", TopicRefreshMerger.itemKey(content("body")));
        assertEquals("reply:42", TopicRefreshMerger.itemKey(reply));
        assertFalse(TopicRefreshMerger.hasDisplayedContent(Arrays.asList(
                header("title"), TopicSkeletonItem.INSTANCE,
                new TopicInfo.ReplySortHeader(0, TopicInfo.ReplySortType.BY_TIME))));
        assertTrue(TopicRefreshMerger.hasDisplayedContent(
                Arrays.asList(header("title"), content("body"))));
        List<TopicInfo.Item> items = new ArrayList<>(Arrays.asList(
                header("title"), content("body"), reply));
        assertEquals(2, TopicRefreshMerger.indexOfKey(items, "reply:42"));
    }

    @Test
    public void locatesNewestReplyByHighestFloor() throws Exception {
        List<TopicInfo.Item> items = new ArrayList<>(Arrays.asList(
                header("title"), content("body"),
                reply(9, "9", "nine"),
                reply(12, "12", "new"),
                reply(10, "10", "ten")));

        assertEquals(3, TopicRefreshMerger.indexOfNewestReply(items));
        assertEquals(-1, TopicRefreshMerger.indexOfNewestReply(
                Arrays.asList(header("title"), content("body"))));
    }

    private static TopicInfo.HeaderInfo header(String title) {
        TopicBasicInfo basic = new TopicBasicInfo.Builder(title, "/avatar.png")
                .author("alice").tag("go").tagLink("/go/test").build();
        return TopicInfo.HeaderInfo.build(basic);
    }

    private static TopicInfo.ContentInfo content(String html) throws Exception {
        TopicInfo.ContentInfo content = new TopicInfo.ContentInfo();
        setField(content, "html", html);
        return content;
    }

    private static TopicInfo.Reply reply(int floor, String id, String content)
            throws Exception {
        TopicInfo.Reply reply = new TopicInfo.Reply();
        setField(reply, "floor", floor);
        setField(reply, "replyId", "r_" + id);
        setField(reply, "love", "0");
        reply.setUserName("user-" + floor);
        reply.setReplyContent(content);
        reply.setTime("2026-01-01");
        return reply;
    }

    private static void setField(Object target, String name, Object value)
            throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
