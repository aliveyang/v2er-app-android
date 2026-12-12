package me.ghui.v2er.network;

import me.ghui.v2er.network.bean.IBase;

/**
 * GeneralConsumer variant that also resets a list footer when pagination fails.
 */
public abstract class LoadMoreConsumer<T extends IBase> extends GeneralConsumer<T> {
    private final Runnable mOnFailure;

    public LoadMoreConsumer(IGeneralErrorHandler handler, Runnable onFailure) {
        super(handler);
        mOnFailure = onFailure;
    }

    @Override
    public void onError(Throwable e) {
        if (mOnFailure != null) {
            mOnFailure.run();
        }
        super.onError(e);
    }
}
