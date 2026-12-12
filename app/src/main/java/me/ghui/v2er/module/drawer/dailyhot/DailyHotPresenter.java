package me.ghui.v2er.module.drawer.dailyhot;

import me.ghui.v2er.network.APIs;
import me.ghui.v2er.network.GeneralConsumer;
import me.ghui.v2er.network.bean.DailyHotInfo;

/**
 * Created by ghui on 27/03/2017.
 */

public class DailyHotPresenter implements DailyHotContract.IPresenter {

    private DailyHotContract.IView mView;
    private final APIs mApis;

    public DailyHotPresenter(DailyHotContract.IView dailyHotView, APIs apis) {
        this.mView = dailyHotView;
        this.mApis = apis;
    }

    @Override
    public void start() {
        mApis
                .dailyHot()
                .compose(mView.rx())
                .subscribe(new GeneralConsumer<DailyHotInfo>(mView) {
                    @Override
                    public void onConsume(DailyHotInfo items) {
                        mView.fillView(items);
                    }
                });
    }

}
