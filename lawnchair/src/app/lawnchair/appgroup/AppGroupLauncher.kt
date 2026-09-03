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

import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.WindowConfiguration
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Rect
import android.os.Build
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
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.UI_HELPER_EXECUTOR

/**
 * Opens the members of an app group side by side as tiled windows.
 *
 * Split screen is driven by the system UI and is out of reach for a launcher that is not part of
 * the system image, so the windows are tiled by hand instead: every member is launched into
 * multi-window with the bounds of its own slice of the screen.
 */
object AppGroupLauncher {

    private const val TAG = "AppGroupLauncher"

    /**
     * How long a member is given to come up before the next one is launched anyway.
     *
     * Two members cold starting at the same time leave Wongnai Merchant stuck on its splash screen,
     * and once it is there nothing puts it right: not resizing its task, not moving it to another
     * windowing mode, not opening the group again, only killing the app. Started on its own it
     * comes up every time, in a window of any size, so this is a race inside the app's own start-up
     * rather than a window we size wrong, and there is nothing a launcher can do about it but keep
     * the cold starts off each other.
     *
     * Measured on a C9D, cold launching all three POS apps at once: every attempt stalled, while
     * a group where only one member had to cold start came up clean every time. So the members are
     * launched one after the other rather than all at once, and this is only the point at which a
     * member that never reports back stops holding up the rest. What counts as far enough apart is
     * [COLD_START_MS].
     *
     * Waiting also pays for itself on the window side. WindowManager collects launches that
     * arrive together into one transition and keeps every window in it hidden until the slowest
     * member has drawn, so a group opened in one pass appears all at once, as late as its slowest
     * cold start. Spread out, each window shows as soon as its own app is ready.
     */
    private const val LAUNCH_TIMEOUT_MS = 2000L

    /** How often the usage events are read while waiting for a member to come up. */
    private const val READY_POLL_MS = 50L

    /**
     * How long the next member is held back when this one had to start from nothing.
     *
     * A resumed activity is not an app that has come up. The usage events report the resume a
     * couple of hundred milliseconds into a cold start, while the app is still building itself, so
     * handing over there drops the next cold start straight on top of this one, which is the one
     * thing launching the members one at a time is meant to prevent.
     *
     * Measured on an rk3576 with a group of three: handed over on the resume the members went out
     * 130ms to 350ms apart and Wongnai Merchant sat on its splash screen every attempt, on freeform
     * and on multi-window alike, while the same three spaced three seconds apart came up clean.
     *
     * The stall wants a slow cold start as much as it wants company, though. Once those apps had
     * been through a few starts it stopped happening at any spacing at all, down to none, on a
     * loaded device and straight off a reboot, so there was no failure left to narrow this against.
     * It is a margin rather than a measured minimum: several times the spacing that was seen to
     * fail, half of the spacing that was seen to work.
     *
     * Only a member that has no process of its own pays it, counted from its own launch, so it is
     * spent once per member that really does have to start from nothing. A member that is already
     * running still hands over as soon as it resumes, which is what reopening a group costs.
     */
    private const val COLD_START_MS = 1500L

    /**
     * [ActivityOptions.setLaunchWindowingMode] is hidden API and blocked for a normal app at
     * runtime. The bundle it produces is plain data that the system parses on its own side though,
     * so the key goes in by hand. It is the value of ActivityOptions.KEY_LAUNCH_WINDOWING_MODE and
     * has not changed since the option was introduced.
     */
    private const val KEY_LAUNCH_WINDOWING_MODE = "android.activity.windowingMode"

    /**
     * The windowing mode the members are launched in.
     *
     * Freeform is the obvious choice and the wrong one. WindowManager reads freeform launch bounds
     * as a proposal: TaskLaunchParamsModifier scans every freeform task already on the display and,
     * as soon as a corner of the new window lands within four pixels of one of theirs, it slides
     * the window away by a sixteenth of the display per step until the overlap is gone. A group
     * opened while another group's windows are still around therefore has every one of its members
     * pushed off its tile, and reopening it does not put them back, because launch bounds are only
     * read when the task is created. Measured on a C9D at 1920x1080: 120px sideways, 67px down.
     *
     * Multi-window takes the bounds as given. The same modifier leaves them alone for every mode
     * but freeform, and multi-window tasks are not counted as conflicts by the freeform scan
     * either. The windows are laid out, drawn, focused and dismissed exactly as the freeform ones
     * were, and on ROMs that draw a caption bar over a freeform window, such as the rk3576 one,
     * the members keep the whole tile to themselves instead.
     *
     * The one thing the members see differently is `smallestScreenWidthDp`. WindowConfiguration
     * counts freeform and picture-in-picture as floating and takes the value from the window, but
     * multi-window is not floating, so it comes from the display: 815dp rather than the 483dp of
     * the tile on an rk3576. A member whose resources are cut at `sw600dp` therefore picks its
     * tablet layout inside a phone-sized window. None of the POS apps in use here lay themselves
     * out differently over it, and it is the price of windows that stay where they are put.
     */
    private const val LAUNCH_WINDOWING_MODE = WindowConfiguration.WINDOWING_MODE_MULTI_WINDOW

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
        // The activity that starts a group finishes immediately, so the launches that follow it
        // have to run on a context that outlives it.
        val appContext = context.applicationContext

        launcher?.let { AppGroupPlaceholders.show(it, source, members, tiles) }

        // Launched in group order, so the member the user put first is also the first one up.
        launchInOrder(appContext, members, tiles, 0)
    }

    /**
     * Launches the member at [index] and hands over to the next one once it is up, so a group whose
     * members are already open opens in one go and only the ones that have to cold start are given
     * the room a cold start needs.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun launchInOrder(
        context: Context,
        members: List<ComponentKey>,
        tiles: List<Rect>,
        index: Int,
    ) {
        val member = members[index]
        val settleFor = if (hasProcess(context, member)) 0L else COLD_START_MS
        val launchedAt = System.currentTimeMillis()
        launchMember(context, member, tiles[index])
        if (index == members.lastIndex) return
        onceUp(context, member, launchedAt) {
            val handOver = Runnable { launchInOrder(context, members, tiles, index + 1) }
            val settleLeft = launchedAt + settleFor - System.currentTimeMillis()
            if (settleLeft > 0) {
                MAIN_EXECUTOR.handler.postDelayed(handOver, settleLeft)
            } else {
                handOver.run()
            }
        }
    }

    /**
     * Whether [member]'s app already has a process, so that starting it is not a cold start.
     *
     * A cached process counts as having one: only its activity has to be built again, which is the
     * quick path this is here to keep. Reading the importance needs PACKAGE_USAGE_STATS, and where
     * that is missing every member is taken for a cold start, which is slower but never wrong.
     */
    private fun hasProcess(context: Context, member: ComponentKey): Boolean {
        val activityManager: ActivityManager = context.requireSystemService()
        return try {
            activityManager.getPackageImportance(member.componentName.packageName) !=
                ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to read the importance of ${member.componentName.packageName}", e)
            false
        }
    }

    /**
     * Runs [onUp] on the main thread once [member] has resumed, or once [LAUNCH_TIMEOUT_MS] has
     * passed, whichever comes first.
     *
     * Usage events are the only account of another app's activities that a launcher outside the
     * system image can read, and they are treated as a way to move on early rather than as the
     * thing that moves the group along: the timeout is posted on its own, so a member that never
     * reports back, or a reading of the events that fails, holds up the rest of the group by no
     * more than that. Where the permission behind the events is missing the query simply stays
     * empty and every member waits out the timeout, which is the fixed spacing this used to have.
     */
    private fun onceUp(context: Context, member: ComponentKey, launchedAt: Long, onUp: () -> Unit) {
        val handOver = OnceRunnable(onUp)
        MAIN_EXECUTOR.handler.postDelayed(handOver, LAUNCH_TIMEOUT_MS)
        pollUntilResumed(context, member, launchedAt, handOver)
    }

    private fun pollUntilResumed(
        context: Context,
        member: ComponentKey,
        launchedAt: Long,
        handOver: Runnable,
    ) {
        val usageStats: UsageStatsManager = context.requireSystemService()
        val handler = UI_HELPER_EXECUTOR.handler
        handler.postDelayed(
            object : Runnable {
                override fun run() {
                    // Past the timeout the member has been handed over already.
                    if (System.currentTimeMillis() - launchedAt >= LAUNCH_TIMEOUT_MS) return
                    if (hasResumed(usageStats, member, launchedAt)) {
                        MAIN_EXECUTOR.execute(handOver)
                    } else {
                        handler.postDelayed(this, READY_POLL_MS)
                    }
                }
            },
            READY_POLL_MS,
        )
    }

    /** Whether [member] has had an activity resumed since [since]. */
    private fun hasResumed(usageStats: UsageStatsManager, member: ComponentKey, since: Long): Boolean {
        val events = try {
            usageStats.queryEvents(since, System.currentTimeMillis())
        } catch (e: RuntimeException) {
            Log.w(TAG, "Unable to read usage events", e)
            return false
        }
        val event = UsageEvents.Event()
        while (events.getNextEvent(event)) {
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED &&
                event.packageName == member.componentName.packageName
            ) {
                return true
            }
        }
        return false
    }

    /** Runs [action] the first time it is run and does nothing after that. Main thread only. */
    private class OnceRunnable(private val action: () -> Unit) : Runnable {

        private var done = false

        override fun run() {
            if (done) return
            done = true
            action()
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun launchMember(context: Context, member: ComponentKey, bounds: Rect) {
        val options = ActivityOptions.makeBasic()
            .setLaunchBounds(bounds)
            .toBundle()
            .apply { putInt(KEY_LAUNCH_WINDOWING_MODE, LAUNCH_WINDOWING_MODE) }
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
