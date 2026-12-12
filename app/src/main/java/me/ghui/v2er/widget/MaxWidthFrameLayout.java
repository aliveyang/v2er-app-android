package me.ghui.v2er.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Centers wide-screen content and caps it at a readable width.
 */
public class MaxWidthFrameLayout extends FrameLayout {

    private static final float MAX_WIDTH_DP = 720f;

    private final int mMaxWidth;

    public MaxWidthFrameLayout(@NonNull Context context) {
        this(context, null);
    }

    public MaxWidthFrameLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public MaxWidthFrameLayout(@NonNull Context context, @Nullable AttributeSet attrs,
                               int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mMaxWidth = Math.round(MAX_WIDTH_DP * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int widthSize = MeasureSpec.getSize(widthMeasureSpec);
        if (widthSize > mMaxWidth) {
            widthMeasureSpec = MeasureSpec.makeMeasureSpec(mMaxWidth, MeasureSpec.EXACTLY);
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }
}
