package me.ghui.v2er.module.home;

import java.util.List;

import me.ghui.v2er.module.base.BaseContract;
import me.ghui.v2er.module.base.IListIView;
import me.ghui.v2er.network.bean.NewsInfo;

/**
 * Created by ghui on 03/04/2017.
 */

public class NewsContract {

    public interface IView extends IListIView {
        void fillView(NewsInfo newsInfos, boolean isLoadMore);

        void fillView(NewsInfo newsInfos, boolean isLoadMore, boolean backgroundRefresh);

        List<NewsInfo.Item> getNewsInfo();

        TabInfo getCurrentTab();
    }

    public interface IPresenter extends BaseContract.IPresenter {
        void start(boolean forceRefresh);
        void start(boolean forceRefresh, boolean preservePosition);
        void loadMore(int page);
        int getPage();
    }

}
