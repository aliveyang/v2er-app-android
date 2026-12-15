package me.ghui.v2er.module.topic;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.reactivex.Observable;
import io.reactivex.disposables.CompositeDisposable;
import io.reactivex.disposables.Disposable;
import io.reactivex.schedulers.Schedulers;
import io.reactivex.subjects.ReplaySubject;
import me.ghui.v2er.network.APIService;
import me.ghui.v2er.network.bean.TopicInfo;
import me.ghui.v2er.util.CacheEpochStore;

public final class TopicPrefetcher {
    static final long TTL_MS = 10_000;
    private static final Object LOCK = new Object();
    private static Entry sEntry;

    private TopicPrefetcher() {
    }

    public static void prefetch(String topicId, int page) {
        if (topicId == null || APIService.get() == null) {
            return;
        }
        String key = key(topicId, page);
        long generation = CacheEpochStore.topicEpoch();
        long startedAt = System.currentTimeMillis();
        ReplaySubject<TopicInfo> subject = ReplaySubject.createWithSize(1);
        Entry entry = new Entry(key, subject, generation,
                startedAt, startedAt + TTL_MS);
        Entry previous;
        synchronized (LOCK) {
            if (generation != CacheEpochStore.topicEpoch()) {
                subject.onComplete();
                return;
            }
            previous = sEntry;
            sEntry = entry;
        }
        if (previous != null) {
            previous.dispose();
        }
        Disposable request = APIService.get().topicDetails(topicId, page)
                .subscribeOn(Schedulers.io())
                .subscribe(subject::onNext, subject::onError, subject::onComplete);
        entry.request.add(request);
        Disposable expiry = Schedulers.computation().scheduleDirect(
                () -> expire(entry), TTL_MS, TimeUnit.MILLISECONDS);
        entry.expiry.set(expiry);
        if (entry.disposed) {
            expiry.dispose();
        }
    }

    public static Observable<TopicInfo> consume(String topicId, int page) {
        Prefetched prefetched = consumePrefetched(topicId, page);
        return prefetched == null ? null : prefetched.source;
    }

    static Prefetched consumePrefetched(String topicId, int page) {
        String key = key(topicId, page);
        Entry entry;
        Entry stale = null;
        synchronized (LOCK) {
            entry = sEntry;
            if (entry == null) {
                return null;
            }
            long now = System.currentTimeMillis();
            if (entry.generation != CacheEpochStore.topicEpoch()
                    || entry.expiresAtMillis < now) {
                sEntry = null;
                stale = entry;
                entry = null;
            } else if (!isUsable(key, entry.key, entry.expiresAtMillis, now)) {
                return null;
            } else {
                sEntry = null;
            }
        }
        if (stale != null) {
            stale.dispose();
            return null;
        }
        Disposable expiry = entry.expiry.get();
        if (expiry != null) {
            expiry.dispose();
        }
        return new Prefetched(entry.subject.doOnDispose(entry.request::dispose),
                entry.startedAtMillis);
    }

    public static void clearAll() {
        Entry entry;
        synchronized (LOCK) {
            entry = sEntry;
            sEntry = null;
        }
        if (entry != null) {
            entry.dispose();
        }
    }

    private static void expire(Entry expected) {
        Entry entry;
        synchronized (LOCK) {
            entry = sEntry;
            if (entry != expected) {
                return;
            }
            sEntry = null;
        }
        entry.dispose();
    }

    private static String key(String topicId, int page) {
        return topicId + "_" + page;
    }

    static boolean isUsable(String requestedKey, String entryKey,
                            long expiresAtMillis, long nowMillis) {
        return requestedKey.equals(entryKey) && nowMillis <= expiresAtMillis;
    }

    private static final class Entry {
        final String key;
        final ReplaySubject<TopicInfo> subject;
        final long generation;
        final long startedAtMillis;
        final CompositeDisposable request = new CompositeDisposable();
        final AtomicReference<Disposable> expiry = new AtomicReference<>();
        final long expiresAtMillis;
        volatile boolean disposed;

        Entry(String key, ReplaySubject<TopicInfo> subject, long generation,
              long startedAtMillis, long expiresAtMillis) {
            this.key = key;
            this.subject = subject;
            this.generation = generation;
            this.startedAtMillis = startedAtMillis;
            this.expiresAtMillis = expiresAtMillis;
        }

        void dispose() {
            disposed = true;
            request.dispose();
            Disposable expiryDisposable = expiry.get();
            if (expiryDisposable != null) {
                expiryDisposable.dispose();
            }
        }
    }

    static final class Prefetched {
        final Observable<TopicInfo> source;
        final long startedAtMillis;

        Prefetched(Observable<TopicInfo> source, long startedAtMillis) {
            this.source = source;
            this.startedAtMillis = startedAtMillis;
        }
    }
}
