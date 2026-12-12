package me.ghui.v2er.module.home;

import me.ghui.v2er.R;
import me.ghui.v2er.general.Pref;
import me.ghui.v2er.network.APIs;
import me.ghui.v2er.network.GeneralConsumer;
import me.ghui.v2er.network.bean.DailyInfo;
import me.ghui.v2er.util.UserUtils;
import me.ghui.v2er.util.StringUtils;

import static me.ghui.v2er.widget.FollowProgressBtn.FINISHED;
import static me.ghui.v2er.widget.FollowProgressBtn.NORMAL;

/**
 * Created by ghui on 07/08/2017.
 */

public class CheckInPresenter implements CheckInContract.IPresenter {
    private CheckInContract.IView mView;
    private final APIs mApis;
    private String checkInDaysStr;

    public CheckInPresenter(CheckInContract.IView view, APIs apis) {
        mView = view;
        mApis = apis;
    }

    @Override
    public void start() {
        checkIn(Pref.readBool(R.string.pref_key_auto_checkin));
    }

    @Override
    public void checkIn(boolean needAutoCheckIn) {
        if (!UserUtils.isLogin()) return;
        mView.checkInBtn().startUpdate();
        mApis.dailyInfo()
                .compose(mView.rx(null))
                .subscribe(new GeneralConsumer<DailyInfo>(mView) {
                    @Override
                    public void onConsume(DailyInfo checkInInfo) {
                        if (checkInInfo.hadCheckedIn()) {
                            checkInDaysStr = checkInInfo.getCheckinDays();
                            mView.checkInBtn().setStatus(FINISHED, "已签到/" + checkInDaysStr + "天", R.drawable.progress_button_done_icon);
                        } else {
                            if (needAutoCheckIn) {
                                checkIn(checkInInfo.once());
                            } else {
                                mView.checkInBtn().setStatus(NORMAL, "签到", R.drawable.progress_button_checkin_icon);
                            }
                        }
                    }

                    @Override
                    public void onError(Throwable e) {
                        super.onError(e);
                        mView.checkInBtn().setStatus(NORMAL, "签到", R.drawable.progress_button_checkin_icon);
                    }
                });
    }

    @Override
    public int checkInDays() {
        return StringUtils.getIntFromString(checkInDaysStr);
    }


    private void checkIn(String once) {
        mView.checkInBtn().startUpdate();
        mApis
                .checkIn(once)
                .compose(mView.rx(null))
                .subscribe(new GeneralConsumer<DailyInfo>(mView) {
                    @Override
                    public void onConsume(DailyInfo checkInInfo) {
                        if (checkInInfo.hadCheckedIn()) {
                            checkInDaysStr = checkInInfo.getCheckinDays();
                            mView.toast("签到成功/" + checkInDaysStr + "天");
                            mView.checkInBtn().setStatus(FINISHED, "已签到/" + checkInDaysStr + "天", R.drawable.progress_button_done_icon);
                        } else {
                            mView.toast("签到遇到问题!");
                            mView.checkInBtn().setStatus(NORMAL, "签到", R.drawable.progress_button_checkin_icon);
                        }
                    }
                });
    }
}
