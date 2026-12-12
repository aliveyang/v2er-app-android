package me.ghui.v2er.module.drawer.care;

import me.ghui.v2er.network.APIs;
import me.ghui.v2er.network.LoadMoreConsumer;
import me.ghui.v2er.network.bean.CareInfo;
import me.ghui.v2er.util.UserUtils;

/**
 * Created by ghui on 27/03/2017.
 */

public class SpecialCarePresenter implements SpecialCareContract.IPresenter {

    private SpecialCareContract.IView mView;
    private final APIs mApis;
    // 当前加载的页面
    private int mPage = 1;

    /**
     * 当前加载的页面
     * @return
     */
    public int getPage() {
        return mPage;
    }

    public SpecialCarePresenter(SpecialCareContract.IView spcialCareView, APIs apis) {
        this.mView = spcialCareView;
        this.mApis = apis;
    }

    @Override
    public void start() {
        loadMore(1);
    }

    @Override
    public void loadMore(int page) {
        if (UserUtils.notLoginAndProcessToLogin(true, mView.getContext())) return;
        mApis.specialCareInfo(page)
                .compose(mView.rx(page))
                .subscribe(new LoadMoreConsumer<CareInfo>(mView, mView::onLoadMoreFailed, page <= 1) {
                    @Override
                    public void onConsume(CareInfo careInfo) {
                        mPage = page;
                        mView.fillView(careInfo, page > 1);
                    }
                });
    }
}
