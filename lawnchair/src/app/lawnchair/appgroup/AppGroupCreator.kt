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

import android.content.Context
import android.os.Process
import android.util.Pair
import android.widget.Toast
import app.lawnchair.util.App
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings
import com.android.launcher3.R
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.WorkspaceItemInfo

/**
 * Puts a new app group on the home screen, or changes one that is already there.
 *
 * A group is stored as a plain workspace shortcut pointing at [AppGroupLaunchActivity], which keeps
 * it a first class home screen item: it can be moved, dropped in a folder and removed like any
 * other icon, and removing it is what deletes the group.
 */
object AppGroupCreator {

    private const val MEMBER_SEPARATOR = ", "

    /**
     * The apps of a group as they were picked, in the order of [AppGroupSpec.front], with the
     * rear screen's member apart. They carry the labels and icons the shortcut is made of.
     */
    class Members(val front: List<App>, val weights: List<Int>, val rear: App?) {

        val spec: AppGroupSpec
            get() = AppGroupSpec(front.map { it.key }, weights, rear?.key)

        val all: List<App> get() = front + listOfNotNull(rear)
    }

    /** [name] may be left empty, in which case the icon carries no label. */
    fun create(context: Context, members: Members, name: String) {
        val info = WorkspaceItemInfo().apply {
            itemType = LauncherSettings.Favorites.ITEM_TYPE_SHORTCUT
            user = Process.myUserHandle()
            fill(context, members, name)
        }

        LauncherAppState.getInstance(context).model.addAndBindAddedWorkspaceItems(
            listOf(Pair.create(info as ItemInfo, null)),
        )

        warnAboutSystemSettings(context, members)
    }

    /**
     * Changes the group behind [info], the icon it is on, in place: the icon keeps its spot on the
     * home screen or in its folder and only its picture, label and members change.
     *
     * A new split or new places only reach the apps that are not running yet: one that is already
     * open stays at the size it was left at until it is closed, see AppGroupLauncher.launchGroup.
     * The user is told so when the change is one the windows would show.
     */
    fun update(launcher: Launcher, info: WorkspaceItemInfo, members: Members, name: String) {
        val before = info.intent?.let { AppGroup.getSpec(launcher, it) }
        info.fill(launcher, members, name)
        launcher.modelWriter.updateItemInDatabase(info)
        launcher.bindWorkspaceItemsChanged(listOf(info))

        if (!warnAboutSystemSettings(launcher, members) && before != members.spec) {
            Toast.makeText(launcher, R.string.app_group_close_to_apply, Toast.LENGTH_LONG).show()
        }
    }

    private fun WorkspaceItemInfo.fill(context: Context, members: Members, name: String) {
        val label = name.trim()
        title = label
        // Screen readers still need something to announce when the group is unnamed.
        contentDescription = label.ifBlank { members.all.joinToString(MEMBER_SEPARATOR) { it.label } }
        intent = AppGroup.createIntent(context, members.spec)
        bitmap = AppGroupIconRenderer.render(
            context,
            members.front.map { it.icon },
            members.weights,
            members.front.map { AppGroupLayout.Lock.of(it.screenOrientation) },
            members.rear?.icon,
        )
    }

    /**
     * Freeform and force resizable are read by the system while booting, so a group created on a
     * device where they were never turned on only starts working after a restart. A group with a
     * single member on the main display opens it full screen and needs neither. Returns whether
     * the user was told.
     */
    private fun warnAboutSystemSettings(context: Context, members: Members): Boolean {
        if (members.front.size < 2) return false
        val needsFreeform = !FreeformSupport.isFreeformEnabled(context)
        val needsForceResizable = !FreeformSupport.isForceResizableEnabled(context) &&
            members.front.any { it.isNonResizeable }
        if (!needsFreeform && !needsForceResizable) return false

        val message = if (FreeformSupport.enableMissingSettings(context)) {
            R.string.app_group_restart_required
        } else {
            R.string.app_group_setup_required
        }
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        return true
    }
}
