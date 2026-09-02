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

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.android.launcher3.pm.UserCache
import com.android.launcher3.util.ComponentKey
import com.android.launcher3.util.window.WindowManagerProxy.MIN_TABLET_WIDTH

/**
 * An app group opens a few apps next to each other as freeform windows.
 *
 * The whole group is encoded in the intent of the workspace shortcut that launches it, so the icon
 * on the home screen is the only copy of the group: removing the icon removes the group. The intent
 * is persisted through [Intent.toUri], which only keeps primitive extras, hence the single string.
 */
object AppGroup {

    const val MIN_MEMBERS = 2

    private const val MAX_MEMBERS_ON_LARGE_SCREEN = 3

    private const val EXTRA_MEMBERS = "app_group_members"

    /** Neither separator can occur in a flattened component name or in a decimal serial number. */
    private const val MEMBER_SEPARATOR = ";"
    private const val USER_SEPARATOR = "|"

    /**
     * The largest group [context]'s display has room for.
     *
     * A freeform task is never laid out below `config_defaultMinimalSizeOfResizeableTask`, 220dp
     * on our devices, however small the bounds it is launched with: a shorter task still reports
     * 220dp to the app, so the app draws past the edge of its own window and the overflow ends up
     * hidden behind the next member. Members split the longer side of the screen, which on a phone
     * is its height, and a third member there lands close enough to that floor to be worth
     * avoiding, so phones are held to two.
     */
    fun maxMembers(context: Context): Int {
        val isTablet = context.resources.configuration.smallestScreenWidthDp >= MIN_TABLET_WIDTH
        return if (isTablet) MAX_MEMBERS_ON_LARGE_SCREEN else MIN_MEMBERS
    }

    fun createIntent(context: Context, members: List<ComponentKey>): Intent {
        val userCache = UserCache.INSTANCE.get(context)
        val encoded = members.joinToString(MEMBER_SEPARATOR) { member ->
            member.componentName.flattenToString() +
                USER_SEPARATOR +
                userCache.getSerialNumberForUser(member.user)
        }
        return Intent(context, AppGroupLaunchActivity::class.java)
            .putExtra(EXTRA_MEMBERS, encoded)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun isAppGroupIntent(intent: Intent): Boolean = intent.hasExtra(EXTRA_MEMBERS)

    /** Returns the members of the group, dropping any entry that can no longer be resolved. */
    fun getMembers(context: Context, intent: Intent): List<ComponentKey> {
        val encoded = intent.getStringExtra(EXTRA_MEMBERS) ?: return emptyList()
        val userCache = UserCache.INSTANCE.get(context)
        return encoded.split(MEMBER_SEPARATOR).mapNotNull { member ->
            val separator = member.lastIndexOf(USER_SEPARATOR)
            if (separator < 0) return@mapNotNull null
            val component = ComponentName.unflattenFromString(member.substring(0, separator))
                ?: return@mapNotNull null
            val serial = member.substring(separator + 1).toLongOrNull() ?: return@mapNotNull null
            val user = userCache.getUserForSerialNumber(serial) ?: return@mapNotNull null
            ComponentKey(component, user)
        }
    }
}
