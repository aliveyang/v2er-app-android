package me.ghui.v2er.util;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;

public final class CacheEpochStore {
    private static final String PREFERENCES = "cache_epochs";
    private static final String KEY_LEGACY_ALL = "all";
    private static final String KEY_NEWS = "news";
    private static final String KEY_TOPIC = "topic";

    private static volatile long sNewsEpoch;
    private static volatile long sTopicEpoch;

    private CacheEpochStore() {
    }

    public static void init(Context context) {
        SharedPreferences preferences = context.getApplicationContext()
                .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
        long legacy = preferences.getLong(KEY_LEGACY_ALL, 0);
        sNewsEpoch = preferences.getLong(KEY_NEWS, legacy);
        sTopicEpoch = preferences.getLong(KEY_TOPIC, legacy);
    }

    public static long newsEpoch() {
        return sNewsEpoch;
    }

    public static long topicEpoch() {
        return sTopicEpoch;
    }

    public static long advanceNews(Context context) {
        synchronized (CacheEpochStore.class) {
            long next = sNewsEpoch + 1;
            persist(context, KEY_NEWS, next);
            sNewsEpoch = next;
            return next;
        }
    }

    public static long advanceTopic(Context context) {
        synchronized (CacheEpochStore.class) {
            long next = sTopicEpoch + 1;
            persist(context, KEY_TOPIC, next);
            sTopicEpoch = next;
            return next;
        }
    }

    public static long advanceAll(Context context) {
        synchronized (CacheEpochStore.class) {
            long nextNews = sNewsEpoch + 1;
            long nextTopic = sTopicEpoch + 1;
            persist(context, KEY_NEWS, nextNews);
            persist(context, KEY_TOPIC, nextTopic);
            sNewsEpoch = nextNews;
            sTopicEpoch = nextTopic;
            return nextTopic;
        }
    }

    @SuppressLint("ApplySharedPref")
    private static void persist(Context context, String key, long value) {
        context.getApplicationContext()
                .getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .edit()
                .putLong(key, value)
                .commit();
    }
}
