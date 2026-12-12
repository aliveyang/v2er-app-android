package me.ghui.v2er.network;

import me.ghui.v2er.network.bean.IBase;
import me.ghui.v2er.util.Voast;

/**
 * GeneralConsumer variant that also resets a list footer when pagination fails.
 */
public abstract class LoadMoreConsumer<T extends IBase> extends GeneralConsumer<T> {
    private final Runnable mOnFailure;
    private final boolean mFullPageOnError;

    public LoadMoreConsumer(IGeneralErrorHandler handler, Runnable onFailure,
                            boolean fullPageOnError) {
        super(handler);
        mOnFailure = onFailure;
        mFullPageOnError = fullPageOnError;
    }

    @Override
    public void onError(Throwable e) {
        if (mOnFailure != null) {
            mOnFailure.run();
        }
        if (mFullPageOnError) {
            super.onError(e);
        } else {
            Voast.show(NetworkErrorMapper.map(e).toast());
        }
    }
}
