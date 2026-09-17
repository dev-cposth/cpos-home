/*
 * Copyright (C) 2024 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.quickstep.views;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.android.launcher3.DeviceProfile;
import com.android.launcher3.R;
import com.android.launcher3.util.MultiValueAlpha;
import com.android.launcher3.views.ActivityContext;
import com.android.quickstep.orientation.RecentsPagedOrientationHandler;
import com.android.quickstep.util.RecentsOrientedState;

/**
 * A task icon with the app name beside it, shown in the strip above the task thumbnail.
 */
public class IconWithLabelView extends LinearLayout implements TaskViewIcon {
    private static final int NUM_ALPHA_CHANNELS = 2;
    private static final int INDEX_CONTENT_ALPHA = 0;
    private static final int INDEX_MODAL_ALPHA = 1;

    private final MultiValueAlpha mMultiValueAlpha;

    private IconView mIconView;
    private TextView mLabelView;

    public IconWithLabelView(Context context) {
        this(context, null);
    }

    public IconWithLabelView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public IconWithLabelView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mMultiValueAlpha = new MultiValueAlpha(this, NUM_ALPHA_CHANNELS);
        mMultiValueAlpha.setUpdateVisibility(/* updateVisibility= */ true);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        mIconView = findViewById(R.id.icon_view);
        mLabelView = findViewById(R.id.icon_label);
    }

    @Override
    public void setDrawable(@Nullable Drawable icon) {
        mIconView.setDrawable(icon);
    }

    @Override
    @Nullable
    public Drawable getDrawable() {
        return mIconView.getDrawable();
    }

    @Override
    public void setDrawableSize(int iconWidth, int iconHeight) {
        mIconView.setDrawableSize(iconWidth, iconHeight);
    }

    @Override
    public int getDrawableWidth() {
        return mIconView.getDrawableWidth();
    }

    @Override
    public int getDrawableHeight() {
        return mIconView.getDrawableHeight();
    }

    @Override
    public void setText(CharSequence text) {
        mLabelView.setText(text);
        mLabelView.setVisibility(TextUtils.isEmpty(text) ? GONE : VISIBLE);
    }

    @Override
    public void setIconOrientation(RecentsOrientedState orientationState, boolean isGridTask) {
        RecentsPagedOrientationHandler orientationHandler =
                orientationState.getOrientationHandler();
        boolean isRtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        DeviceProfile deviceProfile =
                ActivityContext.lookupContext(getContext()).getDeviceProfile();

        FrameLayout.LayoutParams iconParams = (FrameLayout.LayoutParams) getLayoutParams();

        int taskIconHeight = deviceProfile.overviewTaskIconSizePx;
        orientationHandler.setTaskIconParams(iconParams, deviceProfile.overviewTaskMarginPx,
                taskIconHeight, deviceProfile.overviewTaskThumbnailTopMarginPx, isRtl);
        iconParams.width = ViewGroup.LayoutParams.WRAP_CONTENT;
        iconParams.height = taskIconHeight;
        setLayoutParams(iconParams);

        mIconView.getLayoutParams().width = taskIconHeight;
        mIconView.getLayoutParams().height = taskIconHeight;
        mIconView.requestLayout();

        setRotation(orientationHandler.getDegreesRotated());
        int iconDrawableSize = isGridTask ? deviceProfile.overviewTaskIconDrawableSizeGridPx
                : deviceProfile.overviewTaskIconDrawableSizePx;
        setDrawableSize(iconDrawableSize, iconDrawableSize);
    }

    @Override
    public void setIconColorTint(int color, float amount) {
        mIconView.setIconColorTint(color, amount);
    }

    @Override
    public void setContentAlpha(float alpha) {
        mMultiValueAlpha.get(INDEX_CONTENT_ALPHA).setValue(alpha);
    }

    @Override
    public void setModalAlpha(float alpha) {
        mMultiValueAlpha.get(INDEX_MODAL_ALPHA).setValue(alpha);
    }

    @Override
    public View getIconAnchorView() {
        return mIconView;
    }

    @Override
    public View asView() {
        return this;
    }
}
