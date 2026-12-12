package me.ghui.v2er.module.home;

import me.ghui.v2er.module.base.BaseContract;
import me.ghui.v2er.module.base.IListIView;
import me.ghui.v2er.module.base.IToastView;
import me.ghui.v2er.network.bean.NotificationInfo;

/**
 * Created by ghui on 10/05/2017.
 */

public class MsgContract {

    public interface IView extends IListIView, IToastView {
        void fillView(NotificationInfo info, boolean isLoadMore);
    }

    public interface IPresenter extends BaseContract.IPresenter {
        void loadMore(int page);
        int getPage();
    }

}
