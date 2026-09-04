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
import android.provider.Settings
import android.util.Log
import com.android.launcher3.Utilities

/**
 * The two system settings an app group needs.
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
     * Freeform needs the launch bounds API, which is only honoured from R on, and the window
     * metrics we size the windows with.
     */
    val isSupportedOnDevice: Boolean get() = Utilities.ATLEAST_R

    fun isFreeformEnabled(context: Context): Boolean {
        val hasFeature = context.packageManager
            .hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT)
        return hasFeature ||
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
