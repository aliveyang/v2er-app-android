package me.ghui.v2er.module.drawer.star;

import me.ghui.v2er.module.base.BaseContract;
import me.ghui.v2er.module.base.IListIView;
import me.ghui.v2er.network.bean.TopicStarInfo;

/**
 * Created by ghui on 17/05/2017.
 */

public class TopicStarContract {

    public interface IView extends IListIView {
        void fillView(TopicStarInfo starInfo, boolean isLoadMore);

        void onLoginRequired();
    }

    public interface IPresenter extends BaseContract.IPresenter {
        void loadMore(int page);
        int getPage();
    }
}
