package me.ghui.v2er.module.home;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

final class SearchHistoryStore {
    private static final String PREF_NAME = "v2er_search_history";
    private static final String KEY = "items";
    private static final int MAX_ITEMS = 10;

    private SearchHistoryStore() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    static List<String> get(Context context) {
        List<String> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(prefs(context).getString(KEY, "[]"));
            for (int i = 0; i < array.length() && result.size() < MAX_ITEMS; i++) {
                String value = array.optString(i, "");
                if (!value.isEmpty()) result.add(value);
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    static void add(Context context, String query) {
        List<String> items = get(context);
        addToHistory(items, query, MAX_ITEMS);
        save(context, items);
    }

    static void addToHistory(List<String> items, String query, int maxItems) {
        if (items == null || query == null || query.trim().isEmpty()) {
            return;
        }
        String value = query.trim();
        items.remove(value);
        items.add(0, value);
        while (items.size() > maxItems) {
            items.remove(items.size() - 1);
        }
    }

    static void remove(Context context, String query) {
        List<String> items = get(context);
        items.remove(query);
        save(context, items);
    }

    static void clear(Context context) {
        prefs(context).edit().remove(KEY).apply();
    }

    private static void save(Context context, List<String> items) {
        JSONArray array = new JSONArray();
        for (String item : items) {
            array.put(item);
        }
        prefs(context).edit().putString(KEY, array.toString()).apply();
    }
}
