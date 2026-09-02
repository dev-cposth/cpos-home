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
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.RequiresApi
import app.lawnchair.util.requireSystemService
import com.android.launcher3.Launcher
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
     * How far apart the members are launched.
     *
     * Opening the whole group in one pass leaves Wongnai Merchant stuck on its splash screen: its
     * first layout comes out at the wrong size, which is visible as a blurry splash logo, and it
     * never recovers on its own. Resizing its task by a single pixel snaps it straight to the real
     * UI, so this is a race inside the app's own start-up rather than a window we size wrong, and
     * spacing the launches out does not remove the race, it only makes it much rarer.
     *
     * Measured on a C9D, cold launching all three POS apps: 2000ms did not stall once in 20 tries,
     * 1000ms stalled 3 times in 16, 700ms once in 4, and 400ms stalled every time. Shorten this
     * only against fresh numbers.
     *
     * The spacing pays for itself either way. WindowManager collects launches that arrive together
     * into one transition and keeps every window in it hidden until the slowest member has drawn,
     * so a group opened in one pass appears all at once, as late as its slowest cold start. Spread
     * out, each window shows as soon as its own app is ready.
     */
    private const val LAUNCH_SPACING_MS = 2000L

    /**
     * [ActivityOptions.setLaunchWindowingMode] is hidden API and blocked for a normal app at
     * runtime. The bundle it produces is plain data that the system parses on its own side though,
     * so the key goes in by hand. It is the value of ActivityOptions.KEY_LAUNCH_WINDOWING_MODE and
     * has not changed since the option was introduced.
     */
    private const val KEY_LAUNCH_WINDOWING_MODE = "android.activity.windowingMode"

    /**
     * Opens the group carried by [intent] from the launcher it was tapped in, which is the one
     * place the tiles can be filled in straight away. [source] is the icon that was tapped, which
     * the placeholder cards fan out from.
     */
    fun launchFromLauncher(launcher: Launcher, source: View?, intent: Intent) {
        launch(launcher, AppGroup.getMembers(launcher, intent), launcher, source)
    }

    @JvmOverloads
    fun launch(
        context: Context,
        members: List<ComponentKey>,
        launcher: Launcher? = null,
        source: View? = null,
    ) {
        if (members.size < AppGroup.MIN_MEMBERS) {
            Log.w(TAG, "Ignoring app group with ${members.size} member(s)")
            Toast.makeText(context, R.string.app_group_not_available, Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !FreeformSupport.isFreeformEnabled(context)) {
            Toast.makeText(context, R.string.app_group_freeform_disabled, Toast.LENGTH_LONG).show()
            return
        }
        launchTiled(context, members, launcher, source)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun launchTiled(
        context: Context,
        members: List<ComponentKey>,
        launcher: Launcher?,
        source: View?,
    ) {
        val tiles = AppGroupLayout.tile(getUsableArea(context), members.size)
        // The activity that starts a group finishes immediately, so the delayed launches have to
        // run on a context that outlives it.
        val appContext = context.applicationContext
        val handler = Handler(Looper.getMainLooper())

        launcher?.let { AppGroupPlaceholders.show(it, source, members, tiles, LAUNCH_SPACING_MS) }

        // Launched in group order, so the member the user put first is also the first one up.
        members.forEachIndexed { index, member ->
            val bounds = tiles[index]
            handler.postDelayed({ launchMember(appContext, member, bounds) }, index * LAUNCH_SPACING_MS)
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun launchMember(context: Context, member: ComponentKey, bounds: Rect) {
        val options = ActivityOptions.makeBasic()
            .setLaunchBounds(bounds)
            .toBundle()
            .apply { putInt(KEY_LAUNCH_WINDOWING_MODE, WindowConfiguration.WINDOWING_MODE_FREEFORM) }
        try {
            if (member.user == Process.myUserHandle()) {
                context.startActivity(AppInfo.makeLaunchIntent(member.componentName), options)
            } else {
                val launcherApps: LauncherApps = context.requireSystemService()
                launcherApps.startMainActivity(member.componentName, member.user, null, options)
            }
        } catch (e: ActivityNotFoundException) {
            onMemberFailed(context, member, e)
        } catch (e: SecurityException) {
            onMemberFailed(context, member, e)
        }
    }

    private fun onMemberFailed(context: Context, member: ComponentKey, e: Exception) {
        Log.w(TAG, "Unable to launch ${member.componentName}", e)
        Toast.makeText(context, R.string.activity_not_found, Toast.LENGTH_SHORT).show()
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
}
