package me.ghui.v2er.module.base;

/**
 * Created by ghui on 25/03/2017.
 */

public class BaseContract {

    /**
     * Compatibility aggregate. New contracts should depend on the narrowest
     * capability they actually use.
     */
    public interface IView extends IListIView, IToastView, IDelayView {
    }

    public interface IPresenter {
        void start();
    }
}
