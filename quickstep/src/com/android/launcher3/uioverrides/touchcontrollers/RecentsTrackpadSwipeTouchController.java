/*
 * Copyright 2026, CPOS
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
package com.android.launcher3.uioverrides.touchcontrollers;

import static com.android.launcher3.LauncherState.OVERVIEW;
import static com.android.launcher3.MotionEventsUtils.isTrackpadFourFingerSwipe;

import android.util.TypedValue;
import android.view.MotionEvent;

import com.android.launcher3.uioverrides.QuickstepLauncher;
import com.android.launcher3.util.TouchController;
import com.android.quickstep.views.RecentsView;
import com.android.quickstep.views.TaskView;

/**
 * On Recents, a 4-finger trackpad swipe from left to right opens the most recently used app, and
 * one from right to left does nothing. Over home and apps the quick switch gesture handles the same
 * swipe, but not on Recents. CPOS System injects these swipes for 3 and 4 finger touch gestures.
 */
public class RecentsTrackpadSwipeTouchController implements TouchController {

    /** How far the fingers travel right before the swipe opens the app, as for CPOS System's gestures */
    private static final float OPEN_DISTANCE_MM = 20;

    private final QuickstepLauncher mLauncher;
    private boolean mTracking;
    private float mDownX;

    public RecentsTrackpadSwipeTouchController(QuickstepLauncher launcher) {
        mLauncher = launcher;
    }

    @Override
    public boolean onControllerInterceptTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            mTracking = mLauncher.isInState(OVERVIEW) && isTrackpadFourFingerSwipe(ev);
            mDownX = ev.getX();
        }
        return mTracking;
    }

    @Override
    public boolean onControllerTouchEvent(MotionEvent ev) {
        if (!mTracking) {
            return false;
        }
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_UP) {
            mTracking = false;
            float openDistance = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_MM,
                    OPEN_DISTANCE_MM, mLauncher.getResources().getDisplayMetrics());
            if (ev.getX() - mDownX >= openDistance) {
                openMostRecentApp();
            }
        } else if (action == MotionEvent.ACTION_CANCEL) {
            mTracking = false;
        }
        return true;
    }

    private void openMostRecentApp() {
        RecentsView<?, ?> recentsView = mLauncher.getOverviewPanel();
        // Recents lists the most recently used app first
        TaskView taskView = recentsView.getTaskViewCount() > 0 ? recentsView.getTaskViewAt(0) : null;
        if (taskView != null) {
            taskView.launchTasks();
        }
    }
}
