package me.ghui.v2er.module.home;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class SearchHistoryStoreTest {

    @Test
    public void movesExistingQueryToFront() {
        List<String> items = new ArrayList<>(Arrays.asList("a", "b", "c"));
        SearchHistoryStore.addToHistory(items, "b", 10);
        assertEquals(Arrays.asList("b", "a", "c"), items);
    }

    @Test
    public void trimsAndCapsAtTen() {
        List<String> items = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            SearchHistoryStore.addToHistory(items, " q" + i + " ", 10);
        }
        assertEquals(10, items.size());
        assertEquals("q11", items.get(0));
        assertEquals("q2", items.get(9));
    }

    @Test
    public void ignoresBlankQueries() {
        List<String> items = new ArrayList<>(Arrays.asList("a"));
        SearchHistoryStore.addToHistory(items, "   ", 10);
        assertEquals(Arrays.asList("a"), items);
    }
}
