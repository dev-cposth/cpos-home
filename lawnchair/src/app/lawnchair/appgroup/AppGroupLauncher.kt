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
import android.os.Process
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.annotation.RequiresApi
import app.lawnchair.compat.LawnchairQuickstepCompat
import app.lawnchair.reardisplay.RearDisplay
import app.lawnchair.util.requireSystemService
import com.android.launcher3.BaseActivity
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.util.ComponentKey
import com.android.launcher3.util.Executors.MAIN_EXECUTOR

/**
 * Opens the members of an app group side by side as tiled windows, and its rear member on the
 * rear screen.
 *
 * Split screen is driven by the system UI and is out of reach for a launcher that is not part of
 * the system image, so the windows are tiled by hand instead: every member is launched with the
 * bounds of its own slice of the screen, in the windowing mode its device can be touched in.
 */
object AppGroupLauncher {

    private const val TAG = "AppGroupLauncher"

    /**
     * Apps that are launched only once the rest of their group has had a head start.
     *
     * Wongnai Merchant cold starting alongside other apps can stick on its splash screen, and once
     * it is there nothing puts it right: not resizing its task, not moving it to another windowing
     * mode, not opening the group again, only killing the app. What it leaves in the log is
     * `FabricUIManagerBinding::reportMount: Surface with id -1 is not found`: the app is React
     * Native, its view tree is built and correctly laid out in the tile, and its renderer has
     * nowhere to mount it. That is the app's own runtime and out of reach from here, so all a
     * launcher can do is keep the other starts off it.
     *
     * Only these apps wait, so a group without one of them opens straight away, each member going
     * out as soon as the one before it is through WindowManager; see [launchInTurn].
     */
    private val HELD_BACK_PACKAGES = setOf("com.wongnai.rms")

    /**
     * How long a member in [HELD_BACK_PACKAGES] waits after the member before it has gone out.
     *
     * Spacing helps but has to be generous, and even then it only makes the stall rarer. Measured
     * on a C9D cold launching three POS apps: 400ms apart stalled every time, 700ms once in 4, a
     * second 3 times in 16, and two seconds not once in 20. On an rk3576, three seconds apart came
     * up clean.
     *
     * A fixed wait rather than waiting for the others to come up, because nothing a launcher can
     * read says when an app has. The usage events report a resume a couple of hundred milliseconds
     * into a start, while the app is still building itself, and whether a start has to build the
     * whole UI or only bring an activity back cannot be asked either: a Firebase telemetry service
     * had brought Grab Merchant's process up 0.7 seconds before one group was opened, so a process
     * was there while the task and the whole UI still had to be built.
     */
    private const val HELD_BACK_DELAY_MS = 3000L

    /**
     * How long a launch is given to start its transition before the next member goes out anyway.
     *
     * Only a backstop for a start that is never reported, such as a launch that finds its app
     * already in front and needs no transition, so it has to outlast every start that is. Measured
     * on a C9D, a cold start took up to 2.3 seconds to start its transition (Grab Merchant) and
     * Loyverse just under one, and a second here had the next member out while Grab's transition
     * was still gathering. Five seconds leaves room for a start twice as slow as the slowest seen.
     */
    private const val TRANSITION_TIMEOUT_MS = 5000L

    /**
     * How long a card stays once its member's transition has started, if the end of it is never
     * reported.
     *
     * The transition plays the system's opening animation, which brings the window up over its
     * tile rather than showing it at once, and the card has to stay underneath until that is done
     * or the wallpaper shows through the window mid-animation. Measured on a C9D, transitions ended
     * 314ms to 352ms after they started.
     */
    private const val OPEN_ANIMATION_TIMEOUT_MS = 1000L

    /**
     * How long the launcher's window is given to be hidden after the opening animation of a member
     * started alone has ended; see [launchOpenGroupMember].
     */
    private const val MEMBER_SETTLE_MS = 600L

    /**
     * How long the rear screen's member is given to start its transition before the main display's
     * members go out anyway. Shorter than [TRANSITION_TIMEOUT_MS], because a start on a second
     * display may never be reported to the custom animation's listener, and the members the user
     * is actually looking at should not sit behind it for five seconds when it is not.
     */
    private const val REAR_TRANSITION_TIMEOUT_MS = 1500L

    /** The last group opened, which may still have members to launch. */
    private var current: GroupLaunch? = null

    /**
     * The tiles of the last group opened, which outlive its launch; see [launchOpenGroupMember].
     * Only a group that tiles the main display, and without its rear member, which is never hidden
     * behind the launcher and so never has to be brought back with the rest.
     */
    private var openGroup: AppGroupSpec? = null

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
     * sideways and the middle one 67px down as well. Where freeform has to be used, the tiles at
     * the sides of the display are kept out of that scan instead; see [pastDisplayEdges].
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
        launch(launcher, AppGroup.getSpec(launcher, intent), launcher, source)
    }

    /**
     * Starts [member] alone if it is one of the apps of the last group opened, and returns whether
     * it did. [source] is the icon of that app, which was tapped in the launcher. If the group
     * turns out to be still open, the rest of it is brought back with the app.
     *
     * The task of a member stays in its tile after the user has gone home, so starting that one app
     * brings back its tile alone over the launcher, with the other members still hidden behind the
     * launcher. Measured on an Android 14 emulator at 1920x1080 with a group of three: Chrome came
     * back in its left third and the other two stayed `visible=false`. Once the group has been
     * cleared from recents though, the same start opens the app full screen, and that is what the
     * user expects from its icon.
     *
     * Which of the two it will be cannot be asked beforehand, because only the recents component
     * may read the tasks of other apps and that is never this launcher. It shows afterwards in the
     * launcher itself: an app full screen covers it and hides its window, while a tile leaves it
     * visible behind. So once the opening animation is over and the launcher has had
     * [MEMBER_SETTLE_MS] more, a window still shown means a tile, and the other members are
     * launched into theirs. A hidden window means the group is gone, and it is forgotten.
     *
     * The window rather than the launcher's stop, because the stop waits for the app to be resumed
     * and a cold start is still building itself well after its splash screen has covered the
     * launcher. Measured on a CX-2 Gen 2 (rk3576) with the group cleared from recents: Loyverse
     * resumed 1 second after the tap and the launcher stopped a quarter of a second after that,
     * while the check, a second after the tap, already found the launcher's window hidden.
     *
     * The app is started here rather than by the launcher's own launch, because the end of that
     * one is never reported: its remote animation is only for the recents component, so the system
     * drops it and plays its own animation instead (`remoteTransition = null` on the rk3576).
     */
    fun launchOpenGroupMember(launcher: Launcher, source: View?, member: ComponentKey?): Boolean {
        val group = openGroup ?: return false
        if (member == null || member !in group.front) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val handler = MAIN_EXECUTOR.handler
        var settled = false
        lateinit var onStopped: Runnable
        val check = object : Runnable {
            override fun run() {
                if (settled) return
                settled = true
                launcher.removeEventCallback(BaseActivity.EVENT_STOPPED, onStopped)
                // Another group opened in the meantime, or the user is back on the home screen.
                if (openGroup !== group || launcher.hasWindowFocus()) return
                if (!launcher.isStarted || launcher.dragLayer.windowVisibility != View.VISIBLE) {
                    Log.d(TAG, "${member.componentName} opened alone, its group is closed")
                    openGroup = null
                    return
                }
                Log.d(TAG, "${member.componentName} came back in its tile, bringing its group")
                launchGroup(launcher, group, launcher, source, alreadyUp = group.front.indexOf(member))
            }
        }
        onStopped = Runnable {
            if (settled) return@Runnable
            settled = true
            handler.removeCallbacks(check)
            Log.d(TAG, "${member.componentName} opened alone, its group is closed")
            if (openGroup === group) openGroup = null
        }
        val finished = OnceRunnable {
            handler.removeCallbacks(check)
            handler.postDelayed(check, MEMBER_SETTLE_MS)
        }
        val started = OnceRunnable { handler.postDelayed(finished, OPEN_ANIMATION_TIMEOUT_MS) }
        launcher.addEventCallback(BaseActivity.EVENT_STOPPED, onStopped)
        handler.postDelayed(started, TRANSITION_TIMEOUT_MS)
        if (!launchMember(launcher, MemberLaunch(member), started, finished)) {
            settled = true
            handler.removeCallbacks(started)
            handler.removeCallbacks(finished)
            launcher.removeEventCallback(BaseActivity.EVENT_STOPPED, onStopped)
        }
        return true
    }

    fun launch(
        context: Context,
        spec: AppGroupSpec,
        launcher: Launcher? = null,
        source: View? = null,
    ) {
        if (!spec.isValid) {
            Log.w(TAG, "Ignoring app group with ${spec.front.size} member(s) and rear ${spec.rear}")
            Toast.makeText(context, R.string.app_group_not_available, Toast.LENGTH_SHORT).show()
            return
        }
        // Every launch below goes through the window metrics and the launch bounds API.
        if (!Utilities.ATLEAST_R) {
            Toast.makeText(context, R.string.app_group_unsupported_device, Toast.LENGTH_LONG).show()
            return
        }
        // A group already on the home screen outlives the device check the option list is hidden
        // by, so it is asked again here rather than leaving the placeholders on a screen no window
        // will ever reach. A single member on the main display opens full screen and needs none of
        // it, which is what lets a device that cannot tile still pair its two screens.
        if (spec.isTiled && !FreeformSupport.isSupportedOnDevice(context)) {
            Toast.makeText(context, R.string.app_group_unsupported_device, Toast.LENGTH_LONG).show()
            return
        }
        if (spec.isTiled && !FreeformSupport.isFreeformEnabled(context)) {
            Toast.makeText(context, R.string.app_group_freeform_disabled, Toast.LENGTH_LONG).show()
            return
        }
        launchGroup(context, spec, launcher, source)
    }

    /**
     * Launches the members of [spec] onto their screens, all but the front member at [alreadyUp],
     * whose window is in its tile already. Relaunching that one would bring no transition, and a
     * launch that brings none holds the next member back for all of [TRANSITION_TIMEOUT_MS].
     *
     * The rear screen's member goes first. Whichever display took the last launch is the one with
     * focus, and the keys go to the focused window, including those of a barcode scanner, which
     * types like a keyboard. Launched last, the rear member would take every scan away from the
     * apps on the main display until the user touched one of them.
     *
     * Only a member that is not running yet is put where the group says. An app that already has a
     * task is brought to the front in it as it is, at the size and place it was left: launch bounds
     * are only laid onto a task as it is created, and a windowing mode that matches the display's
     * own, full screen, is read as no preference and leaves the task in the mode it has. A task
     * that is full screen does switch to the tiles' mode, still covering the whole display. Measured
     * on a C9D (Android 14): Chrome left in the left third by one group stayed there when a group of
     * halves opened it, when a group opened it alone, and when a group sent it to the rear screen,
     * where it kept its 640px. Nothing short of closing the app, from Recents or by a restart,
     * changes that: resizing another app's task takes MANAGE_ACTIVITY_TASKS, which only the system
     * is granted.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun launchGroup(
        context: Context,
        spec: AppGroupSpec,
        launcher: Launcher?,
        source: View?,
        alreadyUp: Int = -1,
    ) {
        val locks = spec.front.map { AppGroupLayout.lockOf(context, it) }
        val tiles = AppGroupLayout.tile(AppGroupLayout.usableArea(context), spec.weights, locks)
        // The activity that starts a group finishes immediately, so the launches that follow it
        // have to run on a context that outlives it.
        val appContext = context.applicationContext

        // A member still to come from the last group would land on top of this one.
        current?.cancel()
        val cards = launcher?.let { AppGroupPlaceholders.show(it, source, spec.front, tiles) }
        if (alreadyUp >= 0) cards?.remove(alreadyUp)
        val bounds = when {
            // Full screen, the way the app's own icon opens it.
            !spec.isTiled -> listOf(null)

            launchWindowingMode == WindowConfiguration.WINDOWING_MODE_FREEFORM -> {
                val display = context.requireSystemService<WindowManager>().maximumWindowMetrics.bounds
                tiles.map { pastDisplayEdges(it, display) }
            }

            else -> tiles
        }
        val front = spec.front.indices.filter { it != alreadyUp }.map { index ->
            MemberLaunch(
                member = spec.front[index],
                bounds = bounds[index],
                windowingMode = if (spec.isTiled) launchWindowingMode else null,
                card = index,
            )
        }
        val rear = spec.rear?.let { member -> rearLaunch(context, member) }
        val group = GroupLaunch(appContext, cards)
        current = group
        openGroup = if (spec.isTiled) spec.copy(rear = null) else null

        // A held back member goes out last, the rear one included: it is the start the others
        // must be kept off, which matters more than where the focus ends up.
        val (heldBack, together) = front.partition { isHeldBack(it.member) }
        val rearHeldBack = rear != null && isHeldBack(rear.member)
        group.launchInTurn(
            listOfNotNull(rear.takeUnless { rearHeldBack }) +
                together +
                heldBack +
                listOfNotNull(rear.takeIf { rearHeldBack }),
        )
    }

    /**
     * The launch of [member] onto the rear screen, which moves its task there if it is already
     * open, or null when the device has no rear screen to put it on, such as one whose HDMI screen
     * has been unplugged since the group was made. The rest of the group still opens.
     */
    private fun rearLaunch(context: Context, member: ComponentKey): MemberLaunch? {
        val display = RearDisplay.find(context)
        if (display == null) {
            Log.w(TAG, "No rear screen for ${member.componentName}")
            Toast.makeText(context, R.string.app_group_rear_unavailable, Toast.LENGTH_LONG).show()
            return null
        }
        return MemberLaunch(member = member, displayId = display.displayId)
    }

    /**
     * One member's launch: [bounds] and [windowingMode] where they are set, on [displayId] if it is
     * not the main display, and the index of the [card] standing in for it until its window is up.
     * With none of them, the app is launched the way its icon would launch it, back into its own
     * task wherever that is, or full screen.
     */
    private class MemberLaunch(
        val member: ComponentKey,
        val bounds: Rect? = null,
        val windowingMode: Int? = null,
        val displayId: Int? = null,
        val card: Int? = null,
    )

    /**
     * Called when the home screen is asked for, which is the user leaving whatever group is still
     * on its way. The members it has left to launch would otherwise land on the home screen one by
     * one, several seconds later in the case of a held-back one.
     */
    fun onHomeIntent() {
        current?.cancel()
        current = null
    }

    /** One group on its way out: the members it has still to launch and the cards standing in. */
    private class GroupLaunch(
        private val context: Context,
        private val cards: AppGroupPlaceholders.Cards?,
    ) {

        private var cancelled = false

        /** Stops the members still to come and takes down every card. */
        fun cancel() {
            cancelled = true
            cards?.removeAll()
        }

        /**
         * Launches the member at the head of [order], and the next one once WindowManager has
         * taken this launch through a transition of its own.
         *
         * A launch joins whichever transition is still gathering its windows, and a member that
         * joins one but has not drawn by the time it is sent is left out of it. It is then shown
         * with no transition at all, and a transition is what moves a new task's surface to its
         * bounds. Caught on a C9D: YouTube went out 150ms behind Loyverse, joined Loyverse's
         * transition, was shown 800ms later "without transition" and sat at the top left of the
         * display, behind Loyverse, while its task reported the right half. Launching every member
         * at once was seen doing the same, and a second between them never was.
         *
         * So the next member goes out once this launch's transition starts playing, which is the
         * point it stops taking in launches, and this member's card comes down once the transition
         * has finished and the window stands over it. A custom animation's start and finish
         * listeners are what report the two.
         */
        @RequiresApi(Build.VERSION_CODES.R)
        fun launchInTurn(order: List<MemberLaunch>) {
            if (cancelled || order.isEmpty()) return
            val launch = order.first()
            val rest = order.drop(1)
            val finished = OnceRunnable { launch.card?.let { cards?.remove(it) } }
            val started = OnceRunnable {
                MAIN_EXECUTOR.handler.postDelayed(finished, OPEN_ANIMATION_TIMEOUT_MS)
                if (rest.isEmpty()) return@OnceRunnable
                val gap = if (isHeldBack(rest.first().member)) HELD_BACK_DELAY_MS else 0L
                MAIN_EXECUTOR.handler.postDelayed({ launchInTurn(rest) }, gap)
            }
            val timeout = if (launch.displayId != null) REAR_TRANSITION_TIMEOUT_MS else TRANSITION_TIMEOUT_MS
            MAIN_EXECUTOR.handler.postDelayed(started, timeout)
            if (!launchMember(context, launch, started, finished)) {
                started.run()
                finished.run()
            }
        }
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

    private fun isHeldBack(member: ComponentKey): Boolean = member.componentName.packageName in HELD_BACK_PACKAGES

    /**
     * Launches [launch] and runs [onTransitionStarted] and [onTransitionFinished] on the main thread
     * as its transition starts and finishes playing. Returns false when it could not be launched at
     * all.
     *
     * The empty custom animation carries only the listeners: a task's opening animation stays the
     * system's own unless the options ask to override it, which these must not: only the recents
     * component may, and that is never this launcher, so T refuses the start with a
     * SecurityException (on a Telpo M10 every member came back as not installed). On T the compat
     * layer never reports the finish, so there the card comes down [OPEN_ANIMATION_TIMEOUT_MS]
     * after the start under a window that is already in place.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun launchMember(
        context: Context,
        launch: MemberLaunch,
        onTransitionStarted: Runnable?,
        onTransitionFinished: Runnable?,
    ): Boolean {
        val member = launch.member
        val options = LawnchairQuickstepCompat.activityOptionsCompat
            .makeCustomAnimation(
                context,
                0,
                0,
                MAIN_EXECUTOR.handler,
                onTransitionStarted,
                onTransitionFinished,
            )
            .apply {
                launch.bounds?.let { setLaunchBounds(it) }
                launch.displayId?.let { setLaunchDisplayId(it) }
            }
            .toBundle()
            .apply { launch.windowingMode?.let { putInt(KEY_LAUNCH_WINDOWING_MODE, it) } }
        return try {
            if (member.user == Process.myUserHandle()) {
                context.startActivity(AppInfo.makeLaunchIntent(member.componentName), options)
            } else {
                val launcherApps: LauncherApps = context.requireSystemService()
                launcherApps.startMainActivity(member.componentName, member.user, null, options)
            }
            true
        } catch (e: ActivityNotFoundException) {
            onMemberFailed(context, member, e)
            false
        } catch (e: SecurityException) {
            onMemberFailed(context, member, e)
            false
        }
    }

    private fun onMemberFailed(context: Context, member: ComponentKey, e: Exception) {
        Log.w(TAG, "Unable to launch ${member.componentName}", e)
        Toast.makeText(context, R.string.activity_not_found, Toast.LENGTH_SHORT).show()
    }

    /**
     * [tile] reaching a pixel past [display] on its left or right, wherever it meets that edge.
     *
     * A freeform launch is moved off its bounds whenever two of their sides land within four pixels
     * of the same two sides of a freeform task already on the display, a sixteenth of the display
     * at a time, and the tasks it checks include those of every group still in recents, whether
     * their windows are on screen or not. Measured on a C9D with a group of three left in recents:
     * a group of two opened over it came up with both windows pushed 120px towards the middle,
     * overlapping by 240px. The check is skipped for bounds that do not fit inside the display, so
     * a tile poking a pixel past it, where nothing of the window is lost, keeps its place.
     *
     * Only the sides, because a freeform window gets no insets for the system bars. One reaching up
     * under the status bar was moved back down below it whole, and ended 37px behind the navigation
     * bar with the bottom of the app cut off, and one reaching down behind the navigation bar would
     * lose its bottom the same way. So the middle member of a row, which meets neither side, is
     * still moved when the middle member of another group that size is left in recents: on the C9D
     * it went 120px right and 67px down.
     */
    private fun pastDisplayEdges(tile: Rect, display: Rect): Rect {
        return Rect(tile).apply {
            if (left <= display.left) left = display.left - 1
            if (right >= display.right) right = display.right + 1
        }
    }
}
