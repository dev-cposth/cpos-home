/*
 * Copyright 2021, Lawnchair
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

package app.lawnchair.util

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Handler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.android.launcher3.AppFilter
import com.android.launcher3.LauncherAppState
import com.android.launcher3.Utilities
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.pm.UserCache
import com.android.launcher3.util.ComponentKey
import com.android.launcher3.util.Executors.MODEL_EXECUTOR
import java.util.Comparator.comparing
import java.util.Locale

@Composable
fun appsState(
    filter: AppFilter = AppFilter(LocalContext.current),
    comparator: Comparator<App> = appComparator,
): State<List<App>> {
    val context = LocalContext.current
    val appsState = remember { mutableStateOf(emptyList<App>()) }
    DisposableEffect(Unit) {
        Utilities.postAsyncCallback(Handler(MODEL_EXECUTOR.looper)) {
            val launcherApps = context.getSystemService(LauncherApps::class.java)

            if (launcherApps != null) {
                appsState.value = UserCache.INSTANCE.get(context).userProfiles.asSequence()
                    .flatMap { launcherApps.getActivityList(null, it) }
                    .filter { filter.shouldShowApp(it.componentName) }
                    .map { App(context, it) }
                    .sortedWith(comparator)
                    .toList()
            }
        }
        onDispose { }
    }
    return appsState
}

/** Built off the main thread, so every field is resolved up front and never changes afterwards. */
@Immutable
class App(context: Context, private val info: LauncherActivityInfo) {

    // Reading the label goes through the package manager and its resources, which is far too
    // expensive to repeat on every composition of a list row.
    val label: String
    val icon: Bitmap
    val key = ComponentKey(info.componentName, info.user)

    /** True for apps that declare `resizeableActivity="false"` and so need force resizable on. */
    val isNonResizeable: Boolean

    /** The `screenOrientation` the launcher activity declares, such as portrait for a locked app. */
    val screenOrientation: Int = launcherActivityOrientation(context, info)

    init {
        val appInfo = AppInfo(context, info, info.user)
        LauncherAppState.getInstance(context).iconCache.getTitleAndIcon(appInfo, false)
        label = info.label.toString()
        icon = appInfo.bitmap.icon
        isNonResizeable = appInfo.isNonResizeable
    }

    fun toAppInfo(context: Context): AppInfo {
        return AppInfo(context, info, info.user)
    }
}

val appComparator: Comparator<App> = comparing { it.label.lowercase(Locale.getDefault()) }

/**
 * The `screenOrientation` [info]'s activity declares in its manifest. The activity info only comes
 * with a launcher activity from S on; before that it is read from the package manager, which only
 * answers for the current user, and anything it cannot find counts as unspecified.
 */
fun launcherActivityOrientation(context: Context, info: LauncherActivityInfo): Int {
    if (Utilities.ATLEAST_S) return info.activityInfo.screenOrientation
    return try {
        context.packageManager.getActivityInfo(info.componentName, 0).screenOrientation
    } catch (e: PackageManager.NameNotFoundException) {
        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
}
