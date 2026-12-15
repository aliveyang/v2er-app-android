package me.ghui.v2er.module.topic;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TopicCachePolicyTest {

    @Test
    public void enforcesTwentyFourHourBoundary() {
        long now = 48L * 60 * 60 * 1000;
        assertFalse(TopicCachePolicy.isExpired(
                now - TopicCache.MAX_AGE_MS, now, TopicCache.MAX_AGE_MS));
        assertTrue(TopicCachePolicy.isExpired(
                now - TopicCache.MAX_AGE_MS - 1, now, TopicCache.MAX_AGE_MS));
        assertTrue(TopicCachePolicy.isExpired(now + 1, now, TopicCache.MAX_AGE_MS));
    }

    @Test
    public void enforcesFileAndByteLimits() {
        assertFalse(TopicCachePolicy.exceedsLimits(40, 15L * 1024 * 1024,
                40, 15L * 1024 * 1024));
        assertTrue(TopicCachePolicy.exceedsLimits(41, 1, 40, 15L * 1024 * 1024));
        assertTrue(TopicCachePolicy.exceedsLimits(1, 15L * 1024 * 1024 + 1,
                40, 15L * 1024 * 1024));
    }

    @Test
    public void generationIsPartOfDiskFileName() {
        String key = TopicCachePolicy.key("123", 999);
        assertEquals("123_999", key);
        assertNotEquals(TopicCachePolicy.fileName(key, 1),
                TopicCachePolicy.fileName(key, 2));
        assertTrue(TopicCachePolicy.fileName("a/b", 1).matches("[a-zA-Z0-9_-]+\\.html"));
    }

    @Test
    public void topicPrefixMatchesOnlySameTopicFiles() {
        String prefix = TopicCachePolicy.fileNamePrefix("12");
        assertTrue(TopicCachePolicy.fileName(
                TopicCachePolicy.key("12", 999), 7).startsWith(prefix));
        assertFalse(TopicCachePolicy.fileName(
                TopicCachePolicy.key("123", 999), 7).startsWith(prefix));
    }

    @Test
    public void diskHeaderSeparationKeepsSavedAtIndependentFromHtml() {
        long savedAt = 1234567890123L;
        byte[] data = TopicCachePolicy.encodeDisk("<div>缓存正文</div>", savedAt);

        assertEquals(savedAt, TopicCachePolicy.decodeSavedAt(data, 64));
        TopicCachePolicy.DiskEntry entry = TopicCachePolicy.decodeDisk(data);
        assertNotNull(entry);
        assertEquals(savedAt, entry.savedAtMillis);
        assertEquals("<div>缓存正文</div>", entry.html);
    }

    @Test
    public void malformedDiskHeaderIsRejected() {
        assertNull(TopicCachePolicy.decodeDisk("legacy-html".getBytes()));
        assertEquals(-1, TopicCachePolicy.decodeSavedAt(
                TopicCachePolicy.encodeDisk("body", 100L), 10));
        assertNull(TopicCachePolicy.decodeDisk(
                "V2ER_TOPIC_CACHE_V1\nnot-a-time\nbody".getBytes()));
    }

    @Test
    public void rejectsNullTopicIdsWithoutCaching() {
        assertNull(TopicCache.getMemory(null, 1, 0));
        assertNull(TopicCache.getDisk(null, null, 1, 0));
        TopicCache.putMemory(null, 1, null, 1, 0);
        TopicCache.invalidate(null, null, 1);
    }

    @Test
    public void rejectsRequestsStartedAtOrBeforeInvalidation() {
        assertTrue(TopicCachePolicy.isInvalidatedAt(1_000, 1_000L));
        assertTrue(TopicCachePolicy.isInvalidatedAt(999, 1_000L));
        assertFalse(TopicCachePolicy.isInvalidatedAt(1_001, 1_000L));
        assertFalse(TopicCachePolicy.isInvalidatedAt(1_000, null));
        assertEquals(1_000, TopicCachePolicy.latestInvalidation(500, 1_000));
        assertEquals(800, TopicCachePolicy.latestInvalidation(800, 1_000 - 200));
    }

    @Test
    public void topicInvalidationRejectsOnlyRequestsStartedBeforeWrite() {
        Map<String, Long> topicFloors = new HashMap<>();
        Map<String, Long> pageFloors = new HashMap<>();
        long before = System.currentTimeMillis() - 1_000;
        long future = System.currentTimeMillis() + 60_000;
        topicFloors.put("topic", System.currentTimeMillis());

        assertTrue(TopicCachePolicy.isInvalidatedAtOrAfter(
                "topic", 999, before, topicFloors, pageFloors));
        assertFalse(TopicCachePolicy.isInvalidatedAtOrAfter(
                "topic", 999, future, topicFloors, pageFloors));
    }

    @Test
    public void pageInvalidationDoesNotRejectOtherPages() {
        Map<String, Long> topicFloors = new HashMap<>();
        Map<String, Long> pageFloors = new HashMap<>();
        long before = System.currentTimeMillis() - 1_000;
        long future = System.currentTimeMillis() + 60_000;
        pageFloors.put(TopicCachePolicy.key("topic", 999),
                System.currentTimeMillis());

        assertTrue(TopicCachePolicy.isInvalidatedAtOrAfter(
                "topic", 999, before, topicFloors, pageFloors));
        assertFalse(TopicCachePolicy.isInvalidatedAtOrAfter(
                "topic", 999, future, topicFloors, pageFloors));
        assertFalse(TopicCachePolicy.isInvalidatedAtOrAfter(
                "topic", 998, before, topicFloors, pageFloors));
    }
}
