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

package app.lawnchair.recents

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Puts the Recents button back to work after the device's own launcher has wedged it.
 *
 * The Recents screen is not ours. SystemUI hands it to whichever launcher the system image names
 * in `config_recentsComponentName`, which on every device this ships to is the stock Launcher3
 * that came with the ROM, and that launcher keeps a queue of at most three pending overview
 * commands. A command that opens Recents defers its own completion until the transition it started
 * reports back; when that report goes missing the command sits at the head of the queue for the
 * life of the process, the queue fills after two more presses, and from then on every press of the
 * Recents button is dropped without a log line, a dialog or any other sign. Pressing the button
 * quickly a handful of times is enough to get there, and it is reproducible: 25 presses over a
 * fullscreen app wedged it every time on a C9D.
 *
 * We only meet the bug at all because we are the home app. With the stock launcher as home its
 * Recents lives inside the launcher activity itself, and the wedge is in the separate fallback
 * activity it uses when some other app holds the home role, which is why the fault disappears if
 * CPOS Home is uninstalled and looks, wrongly, like ours.
 *
 * What we can reach is the reset the launcher already performs on itself: its home activity clears
 * the pending queue in `onNewIntent`, that activity is exported, and the queue is one object shared
 * with the service SystemUI talks to, so starting the activity a second time empties the queue from
 * outside the process. No permission, no system image, no signature: just an activity start.
 *
 * The cost is that the other launcher is briefly on the screen. Nothing about the fallback path
 * tells us the queue has jammed, so this is offered as something the user asks for once the button
 * has stopped answering rather than something that runs on its own.
 */
object RecentsRepair {

    private const val TAG = "RecentsRepair"

    /** The service SystemUI binds to hand a launcher the Recents screen. */
    private const val ACTION_QUICKSTEP_SERVICE = "android.intent.action.QUICKSTEP_SERVICE"

    /**
     * How long the other launcher is given to come up before the repair goes ahead anyway.
     *
     * `onNewIntent` only reaches an activity that has been resumed. An intent delivered before
     * that is held by the system and handed over on the next resume, which never arrives if we
     * have taken the screen back in the meantime: measured on a C9D, the second start returned
     * `START_DELIVERED_TO_TOP` 27ms after the first, the activity was built 246ms later, and the
     * queue was still full because we were already home again by then. So the second start waits
     * for the other launcher to be in front rather than for a guess at how long that takes, which
     * on a launcher that has to cold start is longer still. This is only the point at which a
     * launcher that never comes up stops holding the repair, and the screen, hostage.
     */
    private const val COME_UP_TIMEOUT_MS = 5000L

    /**
     * How long the other launcher is left in front after it has come up.
     *
     * Only has to cover `onNewIntent` clearing a list on the main thread, and every millisecond
     * of it is another launcher on the screen.
     */
    private const val SETTLE_MS = 150L

    /**
     * The home activity of the launcher that holds the Recents screen, or null where no other
     * launcher does.
     *
     * Resolved rather than named, because the class differs across the ROMs this runs on
     * (`com.android.launcher3.uioverrides.QuickstepLauncher` on AOSP builds, other names on
     * vendor ones). A launcher that provides Recents is one that publishes
     * [ACTION_QUICKSTEP_SERVICE], which is the contract SystemUI itself binds against, and it is
     * the surest mark of the launcher we need. **The query always returns us as well**, since our
     * own quickstep manifest declares that service too, so our package is dropped first. Only a
     * launcher from the system image can hold the role, which rules out any other app that
     * declares the same service.
     */
    fun findRepairTarget(context: Context): ComponentName? {
        val pm = context.packageManager
        val provider = pm.queryIntentServices(Intent(ACTION_QUICKSTEP_SERVICE), 0)
            .map { it.serviceInfo }
            .firstOrNull {
                it.packageName != context.packageName &&
                    it.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0
            }
            ?: return null

        val home = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .setPackage(provider.packageName),
            0,
        )
            .map { it.activityInfo }
            .firstOrNull { it.exported && it.enabled }
            ?: return null

        return ComponentName(home.packageName, home.name)
    }

    /**
     * Clears the stuck queue and comes back here. Returns false where there is no launcher to
     * repair, in which case nothing has been started and the screen has not moved.
     *
     * The first start creates the activity or brings it forward, the second is the one that
     * reaches `onNewIntent`. Both are needed: which of the two does the work depends on whether
     * the activity already existed, and an activity that was only just created has not seen an
     * `onNewIntent` yet.
     */
    fun repair(context: Context): Boolean {
        val target = findRepairTarget(context) ?: run {
            Log.w(TAG, "no other launcher provides Recents, nothing to repair")
            return false
        }

        // Excluded from recents so the repair does not leave a card of another launcher behind,
        // and without an animation so the trip is as short as it can be made.
        val wake = Intent()
            .setComponent(target)
            .setFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS,
            )
        val back = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .setPackage(context.packageName)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)

        // Our own activity stopping is what says the other launcher is in front, and it is a
        // better answer than the usage events an app group waits on: those reported the launcher
        // up 77ms into a start that took 142ms to build the activity, and the second start landed
        // before there was anything resumed to hand an intent to. This is the system telling us
        // about our own lifecycle rather than us reading someone else's.
        onceOurLauncherStops(context) {
            // The start that reaches onNewIntent, now that there is a resumed activity to reach.
            context.startActivity(wake)
            // Well inside the few seconds an app that was just in the foreground is allowed to
            // start an activity from the background.
            Handler(Looper.getMainLooper()).postDelayed({ context.startActivity(back) }, SETTLE_MS)
            Log.i(TAG, "cleared the pending overview commands of $target")
        }
        context.startActivity(wake)
        return true
    }

    /**
     * Runs [onStopped] once, on the main thread, the first time one of our own activities is
     * stopped, or after [COME_UP_TIMEOUT_MS], whichever comes first.
     *
     * An activity is stopped once whatever replaced it is up, which is exactly the moment the
     * other launcher can be handed an intent.
     */
    private fun onceOurLauncherStops(context: Context, onStopped: () -> Unit) {
        val app = context.applicationContext as Application
        val handler = Handler(Looper.getMainLooper())
        var done = false

        lateinit var callbacks: Application.ActivityLifecycleCallbacks
        val finish = Runnable {
            if (done) return@Runnable
            done = true
            app.unregisterActivityLifecycleCallbacks(callbacks)
            onStopped()
        }
        callbacks = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStopped(activity: Activity) = finish.run()
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        }

        app.registerActivityLifecycleCallbacks(callbacks)
        handler.postDelayed(finish, COME_UP_TIMEOUT_MS)
    }
}
