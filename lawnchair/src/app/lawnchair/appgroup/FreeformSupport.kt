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

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.annotation.ChecksSdkIntAtLeast
import com.android.launcher3.Utilities

/**
 * What an app group needs of the device it is opened on: a system that shows a window filling less
 * than the display, and the two system settings below.
 *
 * `enable_freeform_support` is what lets a display like this one hold a window that fills less
 * than the whole of it, which is what an app group is made of, and `force_resizable_activities`
 * keeps apps that declare `resizeableActivity="false"` (Shopee Partner is one) from being
 * letterboxed with a restart button instead of filling their window.
 *
 * ActivityTaskManagerService reads both once while booting, so writing them only takes effect after
 * a restart. We can write them ourselves when WRITE_SECURE_SETTINGS has been granted over adb,
 * which the CPOS setup tool does.
 */
object FreeformSupport {

    private const val TAG = "FreeformSupport"

    /**
     * Whether this device puts a window that fills less than the display on the screen at all,
     * which is what an app group is made of.
     *
     * WindowManager hands every task it does not draw itself to a listener in the system's window
     * manager shell, and a task whose windowing mode no listener has been registered for is left
     * with none: it is built, laid out, drawn and even focused, and its layer is never shown. The
     * shell registers a freeform listener where the device declares
     * [PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT], and one for the multi-window mode the
     * groups are otherwise tiled in from T on, so a device with neither has nowhere to put them.
     * Measured on an M1K (Android 12, no freeform feature), where both modes came back
     * `listener=null` from the shell and `flags=0x00000001`, eLayerHidden, from SurfaceFlinger,
     * while `dumpsys window` reported every window visible, drawn and focused. It is not something
     * `enable_freeform_support` settles: the setting is what lets the display hold such a task,
     * and on that device it was on the whole time.
     *
     * That is also how to settle a device this has not been run on: open a group and read the
     * shell's own account of it, which names the listener each task was given.
     *
     *     adb shell "dumpsys activity service com.android.systemui/.SystemUIService" \
     *         | sed -n '/[0-9]* Tasks$/,/Launch Cookies/p'
     */
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.R)
    fun isSupportedOnDevice(context: Context): Boolean {
        // Freeform needs the launch bounds API, which is only honoured from R on, and the window
        // metrics we size the windows with.
        if (!Utilities.ATLEAST_R) return false
        return Utilities.ATLEAST_T || hasFreeformFeature(context)
    }

    private fun hasFreeformFeature(context: Context): Boolean = context.packageManager
        .hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)

    fun isFreeformEnabled(context: Context): Boolean {
        return hasFreeformFeature(context) ||
            isGlobalEnabled(context, Settings.Global.DEVELOPMENT_ENABLE_FREEFORM_WINDOWS_SUPPORT)
    }

    fun isForceResizableEnabled(context: Context): Boolean {
        return isGlobalEnabled(context, Settings.Global.DEVELOPMENT_FORCE_RESIZABLE_ACTIVITIES)
    }

    /**
     * Turns on whichever of the two settings is still off. Returns true when something was changed,
     * which means the device has to be restarted before it takes effect.
     */
    fun enableMissingSettings(context: Context): Boolean {
        var changed = false
        if (!isFreeformEnabled(context)) {
            changed = putGlobal(context, Settings.Global.DEVELOPMENT_ENABLE_FREEFORM_WINDOWS_SUPPORT)
        }
        if (!isForceResizableEnabled(context)) {
            changed = putGlobal(context, Settings.Global.DEVELOPMENT_FORCE_RESIZABLE_ACTIVITIES) || changed
        }
        return changed
    }

    fun canWriteSettings(context: Context): Boolean {
        val permission = context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
        return permission == PackageManager.PERMISSION_GRANTED
    }

    private fun isGlobalEnabled(context: Context, key: String): Boolean {
        return Settings.Global.getInt(context.contentResolver, key, 0) != 0
    }

    private fun putGlobal(context: Context, key: String): Boolean {
        if (!canWriteSettings(context)) return false
        return try {
            Settings.Global.putInt(context.contentResolver, key, 1)
        } catch (e: SecurityException) {
            Log.w(TAG, "Unable to write $key", e)
            false
        }
    }
}
