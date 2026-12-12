package me.ghui.v2er.module.home;

import me.ghui.v2er.network.APIs;
import me.ghui.v2er.network.LoadMoreConsumer;
import me.ghui.v2er.network.GeneralConsumer;
import me.ghui.v2er.network.bean.XnaInfo;

public class XnaPresenter implements XnaContract.IPresenter {

    private final XnaContract.IView mView;
    private final APIs mApis;
    private int mPage = 1;

    public XnaPresenter(XnaContract.IView view, APIs apis) {
        mView = view;
        mApis = apis;
    }

    @Override
    public void start() {
        mApis
                .xna(1)
                .compose(mView.<XnaInfo>rx())
                .subscribe(new GeneralConsumer<XnaInfo>(mView) {
                    @Override
                    public void onConsume(XnaInfo info) {
                        mPage = 1;
                        mView.fillView(info, false);
                    }
                });
    }

    @Override
    public void loadMore(int page) {
        mApis
                .xna(page)
                .compose(mView.<XnaInfo>rx(page))
                .subscribe(new LoadMoreConsumer<XnaInfo>(mView, mView::onLoadMoreFailed, page <= 1) {
                    @Override
                    public void onConsume(XnaInfo info) {
                        mPage = page;
                        mView.fillView(info, true);
                    }
                });
    }

    @Override
    public int getPage() {
        return mPage;
    }
}
