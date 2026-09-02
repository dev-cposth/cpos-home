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
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings
import com.android.launcher3.R
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.WorkspaceItemInfo

/**
 * Puts a new app group on the home screen.
 *
 * A group is stored as a plain workspace shortcut pointing at [AppGroupLaunchActivity], which keeps
 * it a first class home screen item: it can be moved, dropped in a folder and removed like any
 * other icon, and removing it is what deletes the group.
 */
object AppGroupCreator {

    private const val MEMBER_SEPARATOR = ", "

    /** [name] may be left empty, in which case the icon carries no label. */
    fun create(context: Context, members: List<App>, name: String) {
        val label = name.trim()
        val info = WorkspaceItemInfo().apply {
            itemType = LauncherSettings.Favorites.ITEM_TYPE_SHORTCUT
            user = Process.myUserHandle()
            title = label
            // Screen readers still need something to announce when the group is unnamed.
            contentDescription = label.ifBlank { members.joinToString(MEMBER_SEPARATOR) { it.label } }
            intent = AppGroup.createIntent(context, members.map { it.key })
            bitmap = AppGroupIconRenderer.render(context, members.map { it.icon })
        }

        LauncherAppState.getInstance(context).model.addAndBindAddedWorkspaceItems(
            listOf(Pair.create(info as ItemInfo, null)),
        )

        warnAboutSystemSettings(context, members)
    }

    /**
     * Freeform and force resizable are read by the system while booting, so a group created on a
     * device where they were never turned on only starts working after a restart.
     */
    private fun warnAboutSystemSettings(context: Context, members: List<App>) {
        val needsFreeform = !FreeformSupport.isFreeformEnabled(context)
        val needsForceResizable = !FreeformSupport.isForceResizableEnabled(context) &&
            members.any { it.isNonResizeable }
        if (!needsFreeform && !needsForceResizable) return

        val message = if (FreeformSupport.enableMissingSettings(context)) {
            R.string.app_group_restart_required
        } else {
            R.string.app_group_setup_required
        }
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }
}
