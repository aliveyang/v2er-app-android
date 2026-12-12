package me.ghui.v2er.module.home;

import me.ghui.v2er.module.base.BaseContract;
import me.ghui.v2er.module.base.IListIView;
import me.ghui.v2er.network.bean.XnaInfo;

public class XnaContract {

    public interface IView extends IListIView {
        void fillView(XnaInfo info, boolean isLoadMore);
    }

    public interface IPresenter extends BaseContract.IPresenter {
        void loadMore(int page);

        int getPage();
    }
}
