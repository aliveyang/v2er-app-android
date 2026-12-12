package me.ghui.v2er.module.home;

import me.ghui.v2er.module.base.BaseContract;
import me.ghui.v2er.module.base.IBaseView;
import me.ghui.v2er.module.base.IToastView;
import me.ghui.v2er.widget.FollowProgressBtn;

/**
 * Created by ghui on 07/08/2017.
 */

public class CheckInContract {
    public interface IView extends IBaseView, IToastView {
        //        void onGetCheckInInfo(DailyInfo dailyInfo);
        FollowProgressBtn checkInBtn();
    }

    public interface IPresenter extends BaseContract.IPresenter {
        void checkIn(boolean needAutoCheckIn);

        int checkInDays();
    }


}
