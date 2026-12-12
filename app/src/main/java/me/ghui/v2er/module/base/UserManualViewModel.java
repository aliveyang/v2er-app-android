package me.ghui.v2er.module.base;

import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;

public class UserManualViewModel extends ViewModel {

    private static final String KEY_SCROLL_Y = "manual_scroll_y";

    private final SavedStateHandle mState;

    public UserManualViewModel(SavedStateHandle state) {
        mState = state;
    }

    public int getScrollY() {
        Integer value = mState.get(KEY_SCROLL_Y);
        return value == null ? -1 : value;
    }

    public void setScrollY(int scrollY) {
        mState.set(KEY_SCROLL_Y, scrollY);
    }
}
