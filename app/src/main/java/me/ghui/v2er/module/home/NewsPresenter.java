package me.ghui.v2er.module.home;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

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
        String tab = mView.getCurrentTab().value;
        NewsCache.Cached cached = NewsCache.get(mView.getContext(), tab);
        if (cached != null) {
            NewsInfo cachedInfo = APIService.fruit().fromHtml(cached.html, NewsInfo.class);
            if (cachedInfo != null && cachedInfo.isValid()) {
                cachedInfo.setResponse(cached.html);
                mView.fillView(cachedInfo, false);
            }
        }
        mApis
                .homeNews(tab)
                .compose(mView.<NewsInfo>rx())
                .subscribe(new GeneralConsumer<NewsInfo>(mView) {
                    @Override
                    public void onConsume(NewsInfo newsInfo) {
                        idSet = null;
                        NewsCache.put(mView.getContext(), tab, newsInfo.getResponse());
                        mView.fillView(newsInfo, false);
                    }
                });

    }

    @Override
    public void loadMore(int page) {
        mApis
                .recentNews(page - 1)
                .compose(mView.<NewsInfo>rx(page))
                .map(newsInfo -> {
                    checkDuplicateItem(newsInfo);
                    return newsInfo;
                })
                .subscribe(new LoadMoreConsumer<NewsInfo>(mView, mView::onLoadMoreFailed, page <= 1) {
                    @Override
                    public void onConsume(NewsInfo newsInfo) {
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

