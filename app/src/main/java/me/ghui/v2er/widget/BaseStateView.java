package me.ghui.v2er.widget;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import me.ghui.v2er.R;
import me.ghui.v2er.util.ScaleUtils;
import me.ghui.v2er.util.Theme;

/**
 * Shared empty/error surface with a retry action.
 */
public class BaseStateView extends LinearLayout {

    private final TextView mTitleView;
    private final TextView mMessageView;
    private final Button mRetryButton;

    public BaseStateView(@NonNull Context context) {
        super(context);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        setPadding(ScaleUtils.dp(32), ScaleUtils.dp(32), ScaleUtils.dp(32), ScaleUtils.dp(32));
        setBackgroundColor(Theme.getColor(R.attr.page_bg_color, context));
        setClickable(true);
        setVisibility(GONE);

        mTitleView = new TextView(context);
        mTitleView.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimension(R.dimen.mediumTextSize));
        mTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        mTitleView.setTextColor(Theme.getColor(R.attr.bodyTextColor, context));
        mTitleView.setGravity(Gravity.CENTER);
        addView(mTitleView);

        mMessageView = new TextView(context);
        mMessageView.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimension(R.dimen.smallTextSize));
        mMessageView.setTextColor(Theme.getColor(R.attr.hintTextColor, context));
        mMessageView.setGravity(Gravity.CENTER);
        LayoutParams messageParams = new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        messageParams.topMargin = ScaleUtils.dp(8);
        addView(mMessageView, messageParams);

        mRetryButton = new Button(context);
        mRetryButton.setText("重试");
        mRetryButton.setAllCaps(false);
        mRetryButton.setTextColor(Theme.getColor(R.attr.colorAccent, context));
        LayoutParams retryParams = new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        retryParams.topMargin = ScaleUtils.dp(16);
        addView(mRetryButton, retryParams);
    }

    public void showEmpty(String title, String message) {
        mTitleView.setText(title);
        mMessageView.setText(message);
        mMessageView.setVisibility(message == null || message.isEmpty() ? GONE : VISIBLE);
        mRetryButton.setVisibility(GONE);
        setVisibility(VISIBLE);
        bringToFront();
    }

    public void showError(String message, Runnable retryAction) {
        mTitleView.setText("加载失败");
        mMessageView.setText(message);
        mMessageView.setVisibility(message == null || message.isEmpty() ? GONE : VISIBLE);
        mRetryButton.setVisibility(VISIBLE);
        mRetryButton.setOnClickListener(retryAction == null ? null : v -> {
            hide();
            retryAction.run();
        });
        setVisibility(VISIBLE);
        bringToFront();
    }

    public void hide() {
        setVisibility(GONE);
    }

    public boolean isShowing() {
        return getVisibility() == View.VISIBLE;
    }
}
