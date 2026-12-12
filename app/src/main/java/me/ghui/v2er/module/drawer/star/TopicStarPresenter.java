package me.ghui.v2er.module.drawer.star;

import me.ghui.v2er.network.APIs;
import me.ghui.v2er.network.LoadMoreConsumer;
import me.ghui.v2er.network.bean.TopicStarInfo;
import me.ghui.v2er.util.UserUtils;

/**
 * Created by ghui on 18/05/2017.
 */

public class TopicStarPresenter implements TopicStarContract.IPresenter {

    private TopicStarContract.IView mView;
    private final APIs mApis;
    private int mPage = 1;

    public TopicStarPresenter(TopicStarContract.IView view, APIs apis) {
        mView = view;
        mApis = apis;
    }

    @Override
    public void start() {
        loadMore(1);
    }

    @Override
    public void loadMore(int page) {
        if (UserUtils.notLoginAndProcessToLogin(true, mView.getContext())) return;
        mApis
                .topicStarInfo(page)
                .compose(mView.rx(page))
                .subscribe(new LoadMoreConsumer<TopicStarInfo>(mView, mView::onLoadMoreFailed, page <= 1) {
                    @Override
                    public void onConsume(TopicStarInfo topicStarInfo) {
                        mPage = page;
                        mView.fillView(topicStarInfo, page > 1);
                    }
                });
    }

    @Override
    public int getPage() {
        return mPage;
    }
}
