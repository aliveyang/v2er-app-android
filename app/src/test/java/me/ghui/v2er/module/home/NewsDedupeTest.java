package me.ghui.v2er.module.home;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;

public class NewsDedupeTest {

    @Test
    public void removesDuplicatesAndKeepsOrder() {
        List<String> items = new ArrayList<>(Arrays.asList("a", "b", "a", "c", "b", "d"));
        Set<String> known = new HashSet<>();
        NewsPresenter.dedupeByKey(items, known, value -> value);
        assertEquals(Arrays.asList("a", "b", "c", "d"), items);
    }

    @Test
    public void removesKnownItemsAndHandlesConsecutiveDuplicates() {
        List<String> items = new ArrayList<>(Arrays.asList("x", "x", "y", "x", "z"));
        Set<String> known = new HashSet<>(Arrays.asList("x"));
        NewsPresenter.dedupeByKey(items, known, value -> value);
        assertEquals(Arrays.asList("y", "z"), items);
    }
}
