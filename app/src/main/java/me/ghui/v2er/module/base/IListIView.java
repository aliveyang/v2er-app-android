package me.ghui.v2er.module.base;

/**
 * Adds pagination failure feedback for list pages.
 */
public interface IListIView extends IBaseView {
    default void onLoadMoreFailed() {
    }
}
