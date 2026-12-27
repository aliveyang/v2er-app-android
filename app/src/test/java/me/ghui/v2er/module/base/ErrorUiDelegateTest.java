package me.ghui.v2er.module.base;

import android.app.Activity;
import android.content.Context;

import org.junit.Test;

import me.ghui.v2er.network.GeneralError;
import me.ghui.v2er.network.ResultCode;

import static org.junit.Assert.assertEquals;

public class ErrorUiDelegateTest {

    @Test
    public void hidesLoadingAcrossAllErrorActions() {
        int[] codes = {
                ResultCode.LOGIN_EXPIRED,
                ResultCode.REDIRECT_TO_HOME,
                ResultCode.LOGIN_TWO_STEP,
                ResultCode.NETWORK_ERROR,
                -1
        };

        for (int code : codes) {
            RecordingHost host = new RecordingHost();
            ErrorUiDelegate delegate = new ErrorUiDelegate(host);
            delegate.handle(new GeneralError(code, "err-" + code));
            assertEquals("Expected hideLoading for code " + code, 1, host.hideLoadingCount);
        }
    }

    @Test
    public void networkErrorShowsErrorStateWhenEmptyAndToastsWhenContentExists() {
        RecordingHost emptyHost = new RecordingHost();
        emptyHost.hasContent = false;
        new ErrorUiDelegate(emptyHost).handle(new GeneralError(ResultCode.NETWORK_ERROR, "timeout"));
        assertEquals(1, emptyHost.hideLoadingCount);
        assertEquals(1, emptyHost.errorStateCount);
        assertEquals(0, emptyHost.toastCount);

        RecordingHost loadedHost = new RecordingHost();
        loadedHost.hasContent = true;
        new ErrorUiDelegate(loadedHost).handle(new GeneralError(ResultCode.NETWORK_ERROR, "timeout"));
        assertEquals(1, loadedHost.hideLoadingCount);
        assertEquals(0, loadedHost.errorStateCount);
        assertEquals(1, loadedHost.toastCount);
    }

    private static final class RecordingHost implements ErrorUiDelegate.Host {
        boolean hasContent;
        int hideLoadingCount;
        int errorStateCount;
        int toastCount;

        @Override
        public Context getContext() {
            return null;
        }

        @Override
        public Activity getActivity() {
            return null;
        }

        @Override
        public void toast(String message) {
            toastCount++;
        }

        @Override
        public void hideLoading() {
            hideLoadingCount++;
        }

        @Override
        public void showErrorState(String message, Runnable retryAction) {
            errorStateCount++;
        }

        @Override
        public void retry() {
        }

        @Override
        public boolean hasContent() {
            return hasContent;
        }

        @Override
        public boolean supportShareElement() {
            return false;
        }

        @Override
        public void startPostponedTransition() {
        }

        @Override
        public void onLoginExpired(String message) {
        }
    }
}
