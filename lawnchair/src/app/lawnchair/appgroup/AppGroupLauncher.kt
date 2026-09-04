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
import com.android.launcher3.Utilities
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.util.ComponentKey
import com.android.launcher3.util.Executors.MAIN_EXECUTOR
import com.android.launcher3.util.Executors.UI_HELPER_EXECUTOR

/**
 * Opens the members of an app group side by side as tiled windows.
 *
 * Split screen is driven by the system UI and is out of reach for a launcher that is not part of
 * the system image, so the windows are tiled by hand instead: every member is launched with the
 * bounds of its own slice of the screen, in the windowing mode its device can be touched in.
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
     * [LAUNCH_GAP_MS].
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
     * The least time between one member going out and the next.
     *
     * A resumed activity is not an app that has come up: the usage events report the resume a
     * couple of hundred milliseconds into a start, while the app is still building itself. Handing
     * over on that alone puts the next start straight on top of this one, and launches that arrive
     * together are collected into one transition, which keeps every window in it hidden until the
     * slowest has drawn. Spread out, each window shows as soon as its own app is ready, and that is
     * what the gap is for.
     *
     * It is not what stops Wongnai Merchant sticking on its splash screen, which is what it was
     * first put here for. Spacing the members did seem to settle that, but caught in the act on an
     * rk3576 they had gone out a clean second apart and it stalled anyway. What it leaves in the
     * log is `FabricUIManagerBinding::reportMount: Surface with id -1 is not found`: the app is
     * React Native, its view tree is built and correctly laid out in the tile, and its renderer
     * has nowhere to mount it. Both stalls caught in the act were in a process that had lived
     * through several rebuilds of the activity, and only killing the app put either right. It is
     * the app's own runtime, out of reach from here.
     *
     * Counted from the member's own launch rather than from its resume, so a slow one does not pay
     * for the same wait twice. Every member pays it, because whether a start has to build the whole
     * UI or only bring an activity back is not something a launcher can ask. Whether the app has a
     * process is the obvious stand-in and it is wrong: a Firebase telemetry service had brought
     * Grab Merchant's process up 0.7 seconds before one group was opened, so a process was there
     * while the task and the whole UI still had to be built.
     */
    private const val LAUNCH_GAP_MS = 1000L

    /**
     * [ActivityOptions.setLaunchWindowingMode] is hidden API and blocked for a normal app at
     * runtime. The bundle it produces is plain data that the system parses on its own side though,
     * so the key goes in by hand. It is the value of ActivityOptions.KEY_LAUNCH_WINDOWING_MODE and
     * has not changed since the option was introduced.
     */
    private const val KEY_LAUNCH_WINDOWING_MODE = "android.activity.windowingMode"

    /**
     * The device family whose ROM does not cut a multi-window window's touchable region down to
     * its own task, matched against both [Build.DEVICE] and [Build.MODEL] because the two do not
     * agree: the M10P measured here reports `M10` as its device, `M10 for arm64` as its model and
     * `M10P` as its product. Matching a prefix rather than the whole string keeps the M10 and the
     * M10P on one rule, and a device wrongly counted in only loses the caption bar to the members,
     * so the loose end of the match is the safe one.
     */
    private const val UNCLIPPED_MULTI_WINDOW_TOUCH_DEVICE = "M10"

    /**
     * The windowing mode the members are launched in.
     *
     * Multi-window is what the tiles are meant to be. It takes the launch bounds as given and it
     * draws no caption bar over the member, and TaskLaunchParamsModifier leaves it alone: freeform
     * launch bounds are read as a proposal instead, and the modifier scans every freeform task
     * already on the display and slides a new window away by a sixteenth of the display per step
     * as soon as one of its corners lands within four pixels of one of theirs. It scans tasks
     * rather than windows, so under freeform a group left in recents goes on pushing later groups
     * off their tiles long after its own windows are gone from the screen. Measured on a C9D at
     * 1920x1080, opening a second group of three over the tasks of the first: every member 120px
     * sideways and the middle one 67px down as well.
     *
     * The M10 is the exception and has to have freeform. A window that fills less than the display
     * is modal: it is meant to take the touches that land outside it as well, so WindowManager has
     * to cut its touchable region down to the bounds of its own task. That ROM only does it for
     * freeform. Its multi-window windows keep the region they are handed at first, the whole
     * display, so the member that opened last sits on top of the group and swallows every touch on
     * the screen: the other tiles take no taps, no scrolls and never take focus, while the tiles
     * themselves are laid out and drawn exactly right. Measured with `dumpsys input` on an M10P at
     * 1280x800, where all three members reported `touchableRegion=[-7999,-12799][8000,12800]`
     * against frames a third of that wide; the same three opened in freeform on the same device
     * were each cut to their own frame, and focus followed the taps.
     *
     * That is also how to settle a device this has not been run on: open a group, and in
     * `dumpsys input` read each member's `touchableRegion` against its `frame`. A region wider
     * than the frame means the ROM belongs on the freeform side. There is no API that answers it,
     * which is why the question is asked of the device name.
     *
     * Below T freeform is the only mode there is. The multi-window mode was added in S, and no
     * shell before T shows a task in it, so a device that got this far without it is one that
     * declares the freeform feature: see [FreeformSupport.isSupportedOnDevice], which turns the
     * group away where neither mode would be shown.
     */
    private val launchWindowingMode: Int
        get() = if (isUnclippedMultiWindowTouchDevice || !Utilities.ATLEAST_T) {
            WindowConfiguration.WINDOWING_MODE_FREEFORM
        } else {
            WindowConfiguration.WINDOWING_MODE_MULTI_WINDOW
        }

    private val isUnclippedMultiWindowTouchDevice: Boolean
        get() = Build.DEVICE.startsWith(UNCLIPPED_MULTI_WINDOW_TOUCH_DEVICE) ||
            Build.MODEL.startsWith(UNCLIPPED_MULTI_WINDOW_TOUCH_DEVICE)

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
        // A group already on the home screen outlives the device check the option list is hidden
        // by, so it is asked again here rather than leaving the placeholders on a screen no window
        // will ever reach.
        if (!FreeformSupport.isSupportedOnDevice(context)) {
            Toast.makeText(context, R.string.app_group_unsupported_device, Toast.LENGTH_LONG).show()
            return
        }
        if (!FreeformSupport.isFreeformEnabled(context)) {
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
     * Launches the member at [index] and hands over to the next one once it is up and a whole
     * [LAUNCH_GAP_MS] has passed since it went out, whichever comes later.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun launchInOrder(
        context: Context,
        members: List<ComponentKey>,
        tiles: List<Rect>,
        index: Int,
    ) {
        val member = members[index]
        val launchedAt = System.currentTimeMillis()
        launchMember(context, member, tiles[index])
        if (index == members.lastIndex) return
        onceUp(context, member, launchedAt) {
            val handOver = Runnable { launchInOrder(context, members, tiles, index + 1) }
            val gapLeft = launchedAt + LAUNCH_GAP_MS - System.currentTimeMillis()
            if (gapLeft > 0) {
                MAIN_EXECUTOR.handler.postDelayed(handOver, gapLeft)
            } else {
                handOver.run()
            }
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
            .apply { putInt(KEY_LAUNCH_WINDOWING_MODE, launchWindowingMode) }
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
