package me.ghui.v2er.network.bean;

import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;

public class TopicInfoCopyTest {

    @Test
    public void copyForCacheIsolatesHeaderAndReplies() throws Exception {
        TopicInfo.HeaderInfo header = TopicInfo.HeaderInfo.build(
                new TopicBasicInfo.Builder("title", "/avatar.png")
                        .author("alice")
                        .tag("go")
                        .tagLink("/go/test")
                        .build());
        header.setFavoriteLink("/favorite/topic/1?t=1");

        TopicInfo.Reply reply = new TopicInfo.Reply();
        reply.setUserName("bob");
        reply.setReplyContent("original");

        TopicInfo original = new TopicInfo();
        original.setHeaderInfo(header);
        original.setResponse("raw-html");
        Field repliesField = TopicInfo.class.getDeclaredField("replies");
        repliesField.setAccessible(true);
        repliesField.set(original, new ArrayList<>(
                Collections.singletonList(reply)));

        TopicInfo copy = original.copyForCache();

        assertEquals("raw-html", copy.getResponse());
        assertNotSame(header, copy.getHeaderInfo());
        assertNotSame(reply, copy.getReplies().get(0));

        header.updateThxStatus(true);
        reply.setReplyContent("changed-original");
        assertFalse(copy.getHeaderInfo().hadThanked());
        assertEquals("original", copy.getReplies().get(0).getReplyContent());

        header.updateThxStatus(false);
        copy.getHeaderInfo().updateThxStatus(true);
        copy.getReplies().get(0).setReplyContent("changed-copy");
        assertFalse(header.hadThanked());
        assertEquals("changed-copy", copy.getReplies().get(0).getReplyContent());
        assertEquals("changed-original", reply.getReplyContent());
    }
}
