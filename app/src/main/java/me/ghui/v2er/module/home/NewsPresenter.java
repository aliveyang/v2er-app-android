package me.ghui.v2er.module.home;

import android.content.Context;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import io.reactivex.Maybe;
import io.reactivex.disposables.CompositeDisposable;
import io.reactivex.disposables.Disposable;
import io.reactivex.schedulers.Schedulers;
import me.ghui.v2er.util.Check;
import me.ghui.v2er.network.APIService;
import me.ghui.v2er.network.APIs;
import me.ghui.v2er.network.GeneralError;
import me.ghui.v2er.network.LoadMoreConsumer;
import me.ghui.v2er.network.GeneralConsumer;
import me.ghui.v2er.network.NetworkErrorMapper;
import me.ghui.v2er.network.ResultCode;
import me.ghui.v2er.network.bean.NewsInfo;
import me.ghui.v2er.util.Voast;

/**
 * Created by ghui on 03/04/2017.
 */

public class NewsPresenter implements NewsContract.IPresenter {

    private NewsContract.IView mView;
    private final APIs mApis;
    //title index map for current items
    private Set<String> idSet;
    private int mPage = 1;
    private final CompositeDisposable mStartDisposables = new CompositeDisposable();

    @Override
    public int getPage() {
        return mPage;
    }

    public NewsPresenter(NewsContract.IView view, APIs apis) {
        mView = view;
        mApis = apis;
    }


    @Override
    public void start() {
        start(false, true);
    }

    @Override
    public void start(boolean forceRefresh) {
        start(forceRefresh, true);
    }

    @Override
    public void start(boolean forceRefresh, boolean preservePosition) {
        mStartDisposables.clear();
        mPage = 1;
        idSet = null;
        String tab = mView.getCurrentTab().value;
        Context context = mView.getContext().getApplicationContext();
        long cacheGeneration = NewsCache.generation();
        final boolean[] networkLoaded = {false};
        final boolean[] cachedVisible = {false};
        final long[] cachedAt = {0};
        final boolean[] diskFinished = {false};
        final boolean[] errorHandled = {false};
        final GeneralError[] pendingError = {null};
        List<NewsInfo.Item> currentItems = mView.getNewsInfo();
        boolean hasVisibleContent = currentItems != null && !currentItems.isEmpty();
        boolean keepVisibleOnRefresh = forceRefresh && hasVisibleContent;
        final Runnable flushPendingError = () -> {
            if (pendingError[0] == null || errorHandled[0]
                    || cacheGeneration != NewsCache.generation()
                    || !isCurrentTab(tab)) {
                return;
            }
            GeneralError error = pendingError[0];
            pendingError[0] = null;
            if (cachedVisible[0]) {
                mView.hideLoading();
                Voast.show("刷新失败（当前显示 " + formatAge(cachedAt[0]) + " 缓存）");
            } else {
                mView.handleError(error);
            }
        };

        NewsMemoryCache.Cached memory = NewsMemoryCache.get(tab, cacheGeneration);
        if (memory != null) {
            diskFinished[0] = true;
            cachedVisible[0] = true;
            cachedAt[0] = memory.savedAtMillis;
            if (!keepVisibleOnRefresh) {
                mView.fillView(memory.info, false, false);
            }
            if (!forceRefresh) {
                mView.hideLoading();
                if (System.currentTimeMillis() - memory.savedAtMillis
                        < 2L * 60 * 1000) {
                    return;
                }
            }
        } else if (!keepVisibleOnRefresh) {
            mStartDisposables.add(Maybe.fromCallable(() -> {
                NewsCache.Cached cached = NewsCache.get(context, tab, cacheGeneration);
                if (cached == null) {
                    return null;
                }
                NewsInfo cachedInfo = APIService.fruit().fromHtml(cached.html, NewsInfo.class);
                if (cachedInfo != null && cachedInfo.isValid()) {
                    cachedInfo.setResponse(cached.html);
                    return new DiskResult(cachedInfo, cached.savedAtMillis);
                }
                NewsCache.remove(context, tab, cacheGeneration);
                return null;
            })
                    .toObservable()
                    .compose(mView.rx(null))
                    .subscribe(result -> {
                        diskFinished[0] = true;
                        if (!networkLoaded[0] && !errorHandled[0] && result != null
                                && cacheGeneration == NewsCache.generation()
                                && isCurrentTab(tab)) {
                            NewsMemoryCache.put(tab, result.info,
                                    result.savedAtMillis, cacheGeneration);
                            cachedVisible[0] = true;
                            cachedAt[0] = result.savedAtMillis;
                            mView.fillView(result.info, false, false);
                            if (!forceRefresh) {
                                mView.hideLoading();
                            }
                        }
                        flushPendingError.run();
                    }, ignored -> {
                        diskFinished[0] = true;
                        flushPendingError.run();
                    }, () -> {
                        diskFinished[0] = true;
                        flushPendingError.run();
                    }));
        } else {
            diskFinished[0] = true;
        }

        mApis
                .homeNews(tab)
                .compose(mView.<NewsInfo>rx(
                        cachedVisible[0] && !forceRefresh ? null : mView))
                .subscribe(new GeneralConsumer<NewsInfo>(null) {
                    @Override
                    public void onSubscribe(Disposable d) {
                        mStartDisposables.add(d);
                    }

                    @Override
                    public void onConsume(NewsInfo newsInfo) {
                        if (cacheGeneration != NewsCache.generation()) {
                            mView.hideLoading();
                            return;
                        }
                        if (!isCurrentTab(tab)) {
                            return;
                        }
                        networkLoaded[0] = true;
                        idSet = null;
                        String html = newsInfo.getResponse();
                        long savedAt = System.currentTimeMillis();
                        NewsMemoryCache.put(tab, newsInfo, savedAt, cacheGeneration);
                        Schedulers.io().scheduleDirect(() ->
                                NewsCache.put(context, tab, html, savedAt, cacheGeneration));
                        mView.fillView(newsInfo, false,
                                preservePosition && cachedVisible[0] && !forceRefresh);
                        mView.hideLoading();
                    }

                    @Override
                    public void onError(Throwable e) {
                        if (cacheGeneration != NewsCache.generation()) {
                            mView.hideLoading();
                            return;
                        }
                        if (!isCurrentTab(tab)) {
                            return;
                        }
                        GeneralError error = NetworkErrorMapper.map(e);
                        if (cachedVisible[0]
                                && error.getErrorCode() == ResultCode.NETWORK_ERROR) {
                            Voast.show("刷新失败（当前显示 "
                                    + formatAge(cachedAt[0]) + " 缓存）");
                            mView.hideLoading();
                        } else if (!cachedVisible[0] && !diskFinished[0]
                                && error.getErrorCode() == ResultCode.NETWORK_ERROR) {
                            pendingError[0] = error;
                        } else {
                            errorHandled[0] = true;
                            mView.handleError(error);
                        }
                    }
                });

    }

    private boolean isCurrentTab(String tab) {
        TabInfo currentTab = mView.getCurrentTab();
        return currentTab != null && tab.equals(currentTab.value);
    }

    @Override
    public void loadMore(int page) {
        String tab = mView.getCurrentTab().value;
        long cacheGeneration = NewsCache.generation();
        mApis
                .recentNews(page - 1)
                .compose(mView.<NewsInfo>rx(page))
                .map(newsInfo -> {
                    checkDuplicateItem(newsInfo);
                    return newsInfo;
                })
                .subscribe(new LoadMoreConsumer<NewsInfo>(mView, mView::onLoadMoreFailed) {
                    @Override
                    public void onSubscribe(Disposable d) {
                        mStartDisposables.add(d);
                    }

                    @Override
                    public void onError(Throwable e) {
                        if (!isCurrentTab(tab)) {
                            return;
                        }
                        super.onError(e);
                    }

                    @Override
                    public void onConsume(NewsInfo newsInfo) {
                        if (cacheGeneration != NewsCache.generation()
                                || !isCurrentTab(tab)) {
                            mView.onLoadMoreFailed();
                            return;
                        }
                        mPage = page;
                        mView.fillView(newsInfo, true);
                    }
                });
    }


    private void checkDuplicateItem(NewsInfo newsInfo) {
        if (newsInfo == null || Check.isEmpty(newsInfo.getItems())) return;
        if (idSet == null) {
            idSet = new HashSet<>();
            List<NewsInfo.Item> currentItems = mView.getNewsInfo();
            for (int i = 0; i < currentItems.size(); i++) {
                idSet.add(currentItems.get(i).getId());
            }
        }

        //check
        List<NewsInfo.Item> newItems = newsInfo.getItems();
        dedupeByKey(newItems, idSet, NewsInfo.Item::getId);
    }

    static <T> void dedupeByKey(List<T> items, Set<String> knownIds,
                                Function<T, String> keyProvider) {
        if (items == null || knownIds == null || keyProvider == null) {
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            String key = keyProvider.apply(items.get(i));
            if (key != null && !knownIds.add(key)) {
                items.remove(i);
                i--;
            }
        }
    }

    static String formatAge(long savedAtMillis) {
        long age = Math.max(0, System.currentTimeMillis() - savedAtMillis);
        long minutes = age / 60_000;
        if (minutes < 1) {
            return "刚刚";
        }
        if (minutes < 60) {
            return minutes + " 分钟前";
        }
        long hours = minutes / 60;
        if (hours < 24) {
            return hours + " 小时前";
        }
        return (hours / 24) + " 天前";
    }

    private static final class DiskResult {
        final NewsInfo info;
        final long savedAtMillis;

        DiskResult(NewsInfo info, long savedAtMillis) {
            this.info = info;
            this.savedAtMillis = savedAtMillis;
        }
    }


}

