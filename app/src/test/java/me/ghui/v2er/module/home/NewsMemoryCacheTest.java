package me.ghui.v2er.module.home;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;

import me.ghui.v2er.network.bean.NewsInfo;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NewsMemoryCacheTest {

    @Before
    public void clear() {
        NewsMemoryCache.clearAll();
    }

    @Test
    public void isolatesCachedNewsFromListAndItemMutation() {
        NewsInfo news = new NewsInfo();
        NewsInfo.Item item = new NewsInfo.Item();
        item.setTitle("original");
        item.setLinkPath("/t/1");
        news.setItems(new ArrayList<>(Arrays.asList(item)));
        long now = System.currentTimeMillis();
        NewsMemoryCache.put("tab", news, now, NewsCache.generation());

        news.getItems().clear();
        item.setTitle("mutated-original");

        NewsMemoryCache.Cached first = NewsMemoryCache.get("tab", NewsCache.generation());
        assertNotNull(first);
        assertEquals(1, first.info.getItems().size());
        assertEquals("original", first.info.getItems().get(0).getTitle());

        first.info.getItems().get(0).setTitle("mutated-result");
        first.info.getItems().clear();
        NewsMemoryCache.Cached second = NewsMemoryCache.get("tab", NewsCache.generation());
        assertEquals(1, second.info.getItems().size());
        assertEquals("original", second.info.getItems().get(0).getTitle());
    }

    @Test
    public void clearAllRemovesMemoryEntries() {
        NewsInfo news = new NewsInfo();
        news.setItems(new ArrayList<>());
        NewsMemoryCache.put("tab", news, System.currentTimeMillis(),
                NewsCache.generation());
        NewsMemoryCache.clearAll();
        assertNull(NewsMemoryCache.get("tab", NewsCache.generation()));
    }

    @Test
    public void enforcesSevenDayStaleBoundary() {
        long now = 8L * 24 * 60 * 60 * 1000;
        assertTrue(NewsCache.isFresh(now - NewsCache.MAX_STALE_TTL_MS, now));
        assertFalse(NewsCache.isFresh(now - NewsCache.MAX_STALE_TTL_MS - 1, now));
        assertFalse(NewsCache.isFresh(now + 1, now));
    }

    @Test
    public void persistentGenerationIsPartOfDiskFileName() {
        assertNotEquals(NewsCache.fileName("tab", 1), NewsCache.fileName("tab", 2));
    }

    @Test
    public void olderDiskSnapshotCannotReplaceNewerWrite() {
        assertTrue(NewsCache.shouldReplaceSavedAt(100, 101));
        assertTrue(NewsCache.shouldReplaceSavedAt(-1, 101));
        assertFalse(NewsCache.shouldReplaceSavedAt(101, 100));
        assertFalse(NewsCache.shouldReplaceSavedAt(101, 101));
        assertFalse(NewsCache.shouldReplaceSavedAt(101, 0));
    }
}
