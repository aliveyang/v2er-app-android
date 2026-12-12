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
import me.ghui.v2er.network.LoadMoreConsumer;
import me.ghui.v2er.network.GeneralConsumer;
import me.ghui.v2er.network.bean.NewsInfo;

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
        mStartDisposables.clear();
        mPage = 1;
        idSet = null;
        String tab = mView.getCurrentTab().value;
        Context context = mView.getContext().getApplicationContext();
        long cacheGeneration = NewsCache.generation();
        final boolean[] networkLoaded = {false};
        mStartDisposables.add(Maybe.fromCallable(() -> {
            NewsCache.Cached cached = NewsCache.get(context, tab);
            if (cached == null) {
                return null;
            }
            NewsInfo cachedInfo = APIService.fruit().fromHtml(cached.html, NewsInfo.class);
            if (cachedInfo != null && cachedInfo.isValid()) {
                cachedInfo.setResponse(cached.html);
                return cachedInfo;
            }
            return null;
        })
                .toObservable()
                .compose(mView.rx(null))
                .subscribe(cachedInfo -> {
                    if (!networkLoaded[0] && cachedInfo != null && isCurrentTab(tab)) {
                        mView.fillView(cachedInfo, false);
                    }
                }, ignored -> {
                }));

        mApis
                .homeNews(tab)
                .compose(mView.<NewsInfo>rx())
                .subscribe(new GeneralConsumer<NewsInfo>(mView) {
                    @Override
                    public void onSubscribe(Disposable d) {
                        mStartDisposables.add(d);
                    }

                    @Override
                    public void onConsume(NewsInfo newsInfo) {
                        if (!isCurrentTab(tab)) {
                            return;
                        }
                        networkLoaded[0] = true;
                        idSet = null;
                        String html = newsInfo.getResponse();
                        Schedulers.io().scheduleDirect(() ->
                                NewsCache.put(context, tab, html, cacheGeneration));
                        mView.fillView(newsInfo, false);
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
                        if (!isCurrentTab(tab)) {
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


}

