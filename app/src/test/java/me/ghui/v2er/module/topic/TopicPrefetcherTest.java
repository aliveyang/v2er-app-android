package me.ghui.v2er.module.topic;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TopicPrefetcherTest {

    @Test
    public void matchesOnlyRequestedPageBeforeTtl() {
        assertTrue(TopicPrefetcher.isUsable("1_999", "1_999", 10_000, 9_999));
        assertFalse(TopicPrefetcher.isUsable("1_1", "1_999", 10_000, 5_000));
        assertFalse(TopicPrefetcher.isUsable("1_999", "1_999", 10_000, 10_001));
    }
}
