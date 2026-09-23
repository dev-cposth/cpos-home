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

package app.lawnchair.reardisplay

import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.util.Log
import android.view.Display
import android.widget.Toast
import app.lawnchair.util.requireSystemService
import com.android.launcher3.R
import com.android.launcher3.model.data.ItemInfo

/**
 * Moves an app onto the customer-facing screen on the back of a POS device, and back again.
 *
 * Both ways are the same launch: an app's launcher intent sent with
 * [ActivityOptions.setLaunchDisplayId]. When the app already has a task on the other display,
 * ActivityStarter reparents that task to the display asked for rather than starting a second copy,
 * so the app keeps whatever it had on the screen. That is also what brings an app back: the
 * launcher sends every icon tap to the display the icon was on, so tapping the app's icon on the
 * main screen pulls its task off the rear screen, which is the way out when the rear screen cannot
 * be touched and the app asks for something to be confirmed.
 *
 * A normal app may launch onto any display that is not private, so this needs no permission. What
 * it does need is [PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS]: without it
 * ActivityTaskManagerService quietly sends every launch to the main display, and the option would
 * only open the app where it already is.
 */
object RearDisplay {

    private const val TAG = "RearDisplay"

    /**
     * The display apps are moved to, or null when there is none to move them to.
     *
     * Private displays belong to the app that made them and turn away launches from anyone else,
     * so only public ones count. A POS device has one, its rear screen; the first is taken if a
     * device ever reports more.
     */
    fun find(context: Context): Display? {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS)) {
            return null
        }
        return context.requireSystemService<DisplayManager>().displays.firstOrNull {
            it.displayId != Display.DEFAULT_DISPLAY && it.flags and Display.FLAG_PRIVATE == 0
        }
    }

    /** Opens the app behind [item] on the rear screen, moving it there if it is already open. */
    fun open(context: Context, item: ItemInfo) {
        val display = find(context)
        val component = item.targetComponent
        if (display == null || component == null) return
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(display.displayId)
        try {
            context.requireSystemService<LauncherApps>()
                .startMainActivity(component, item.user, null, options.toBundle())
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, R.string.activity_not_found, Toast.LENGTH_SHORT).show()
        } catch (e: SecurityException) {
            Log.e(TAG, "Unable to open $component on display ${display.displayId}", e)
            Toast.makeText(context, R.string.activity_not_found, Toast.LENGTH_SHORT).show()
        }
    }
}
