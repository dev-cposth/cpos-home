/*
 * Copyright 2026, CPOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.appgroup

import android.app.ActivityOptions
import android.app.WindowConfiguration
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Rect
import android.os.Build
import android.os.Process
import android.util.Log
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.RequiresApi
import app.lawnchair.util.requireSystemService
import com.android.launcher3.R
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.util.ComponentKey

/**
 * Opens the members of an app group side by side as freeform windows.
 *
 * Split screen is driven by the system UI and is out of reach for a launcher that is not part of
 * the system image, so the windows are tiled by hand instead: every member is launched into
 * freeform with the bounds of its own slice of the screen.
 */
object AppGroupLauncher {

    private const val TAG = "AppGroupLauncher"

    /**
     * [ActivityOptions.setLaunchWindowingMode] is hidden API and blocked for a normal app at
     * runtime. The bundle it produces is plain data that the system parses on its own side though,
     * so the key goes in by hand. It is the value of ActivityOptions.KEY_LAUNCH_WINDOWING_MODE and
     * has not changed since the option was introduced.
     */
    private const val KEY_LAUNCH_WINDOWING_MODE = "android.activity.windowingMode"

    fun launch(context: Context, members: List<ComponentKey>) {
        if (members.size < AppGroup.MIN_MEMBERS) {
            Log.w(TAG, "Ignoring app group with ${members.size} member(s)")
            Toast.makeText(context, R.string.app_group_not_available, Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !FreeformSupport.isFreeformEnabled(context)) {
            Toast.makeText(context, R.string.app_group_freeform_disabled, Toast.LENGTH_LONG).show()
            return
        }
        launchTiled(context, members)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun launchTiled(context: Context, members: List<ComponentKey>) {
        val tiles = tile(getUsableArea(context), members.size)
        val launcherApps: LauncherApps = context.requireSystemService()
        var failed = false

        // Launched back to front, so that the first member of the group ends up focused.
        for (index in members.indices.reversed()) {
            val member = members[index]
            val options = ActivityOptions.makeBasic()
                .setLaunchBounds(tiles[index])
                .toBundle()
                .apply { putInt(KEY_LAUNCH_WINDOWING_MODE, WindowConfiguration.WINDOWING_MODE_FREEFORM) }
            try {
                if (member.user == Process.myUserHandle()) {
                    context.startActivity(AppInfo.makeLaunchIntent(member.componentName), options)
                } else {
                    launcherApps.startMainActivity(member.componentName, member.user, null, options)
                }
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "Unable to launch ${member.componentName}", e)
                failed = true
            } catch (e: SecurityException) {
                Log.w(TAG, "Unable to launch ${member.componentName}", e)
                failed = true
            }
        }

        if (failed) {
            Toast.makeText(context, R.string.activity_not_found, Toast.LENGTH_SHORT).show()
        }
    }

    /** The part of the display that is not covered by the status bar, navigation bar or cutout. */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun getUsableArea(context: Context): Rect {
        val windowManager: WindowManager = context.requireSystemService()
        val metrics = windowManager.maximumWindowMetrics
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        return Rect(metrics.bounds).apply {
            set(left + insets.left, top + insets.top, right - insets.right, bottom - insets.bottom)
        }
    }

    /**
     * Cuts [area] into [count] equal slices, along whichever axis is longer so that each window
     * keeps as much of its usual shape as possible. The last slice takes the rounding remainder.
     */
    private fun tile(area: Rect, count: Int): List<Rect> {
        val sideBySide = area.width() >= area.height()
        val length = if (sideBySide) area.width() else area.height()
        val slice = length / count

        return (0 until count).map { index ->
            val start = index * slice
            val end = if (index == count - 1) length else start + slice
            if (sideBySide) {
                Rect(area.left + start, area.top, area.left + end, area.bottom)
            } else {
                Rect(area.left, area.top + start, area.right, area.top + end)
            }
        }
    }
}
