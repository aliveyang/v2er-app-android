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
    private final boolean mPromptLogin;
    private int mPage = 1;

    public TopicStarPresenter(TopicStarContract.IView view, APIs apis) {
        this(view, apis, true);
    }

    public TopicStarPresenter(TopicStarContract.IView view, APIs apis,
                              boolean promptLogin) {
        mView = view;
        mApis = apis;
        mPromptLogin = promptLogin;
    }

    @Override
    public void start() {
        loadMore(1);
    }

    @Override
    public void loadMore(int page) {
        if (!UserUtils.isLogin()) {
            if (mPromptLogin) {
                UserUtils.notLoginAndProcessToLogin(true, mView.getContext());
            } else {
                mView.onLoginRequired();
            }
            return;
        }
        mApis
                .topicStarInfo(page)
                .compose(mView.rx(page))
                .subscribe(new LoadMoreConsumer<TopicStarInfo>(mView, mView::onLoadMoreFailed) {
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
