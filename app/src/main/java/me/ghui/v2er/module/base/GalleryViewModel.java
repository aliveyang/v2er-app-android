package me.ghui.v2er.module.base;

import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;

public class GalleryViewModel extends ViewModel {

    private static final String KEY_POSITION = "gallery_position";

    private final SavedStateHandle mState;

    public GalleryViewModel(SavedStateHandle state) {
        mState = state;
    }

    public int getPosition(int fallback) {
        Integer value = mState.get(KEY_POSITION);
        return value == null ? fallback : value;
    }

    public void setPosition(int position) {
        mState.set(KEY_POSITION, position);
    }
}
