package me.ghui.v2er.module.topic;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class TopicPageResolverTest {

    @Test
    public void resolvesForwardAndReverseFirstPage() {
        assertEquals(1, TopicPageResolver.firstPage(true));
        assertEquals(999, TopicPageResolver.firstPage(false));
    }
}
