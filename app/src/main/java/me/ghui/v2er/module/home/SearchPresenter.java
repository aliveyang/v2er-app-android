package me.ghui.v2er.module.home;

import me.ghui.v2er.network.bean.SoV2EXSearchResultInfo;
import me.ghui.v2er.network.APIs;
import me.ghui.v2er.network.GeneralConsumer;

/**
 * Created by ghui on 02/06/2017.
 */

public class SearchPresenter implements SearchContract.IPresenter {
    private SearchContract.IView mView;
    private final APIs mApis;

    public SearchPresenter(SearchContract.IView view, APIs apis) {
        mView = view;
        mApis = apis;
    }

    @Override
    public void start() {
        search(mView.getQueryStr(), 1);
    }

    @Override
    public void search(String query, int page) {
        int from = (page - 1) * 10;

//        String sortWay = "sumup";
        String sortWay = "created";
        mApis.search(query, from, sortWay)
                .compose(mView.rx(page))
                .subscribe(new GeneralConsumer<SoV2EXSearchResultInfo>() {
                    @Override
                    public void onConsume(SoV2EXSearchResultInfo soV2EXSearchResultInfo) {
                        mView.fillView(soV2EXSearchResultInfo, page > 1);
                    }
                });
    }
}
