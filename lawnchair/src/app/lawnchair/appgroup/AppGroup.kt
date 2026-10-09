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
import android.os.Build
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

    private const val MAX_MEMBERS_ON_FOUR_MEMBER_DEVICE = 4

    /**
     * The device families that are offered groups of four, matched by prefix against both
     * [Build.DEVICE] and [Build.MODEL] the same way as the M10 in [AppGroupLauncher]: the C9D
     * reports `C9D` for both, the CX `cx` and `CX-2`. A CX on the newer board runs Rockchip's
     * stock identity instead, `rk3576_u` for both, which no other device in the fleet reports:
     * the C9D carries the same chip under its own name.
     *
     * Measured on a C9D at 1920x1080 and 220dpi, four members came up side by side 480px, or
     * 349dp, wide each, and all four took touches. The CX runs at the same size and density, its
     * 1080x1920 panel turned on its side. Both are only ever used in landscape, where the members
     * share one row; a portrait screen would stack four of them and bury each under the next.
     *
     * The M10 is left at three. At 1280x800 four members would be 320px wide each, and it opens
     * them in freeform, where the two in the middle of a row meet neither side of the display and
     * can still be pushed off their tiles by a group left in recents; see [AppGroupLauncher].
     */
    private val FOUR_MEMBER_DEVICES = listOf("C9", "CX", "rk3576_u")

    private const val EXTRA_MEMBERS = "app_group_members"

    /** Neither separator can occur in a flattened component name or in a decimal serial number. */
    private const val MEMBER_SEPARATOR = ";"
    private const val USER_SEPARATOR = "|"

    /**
     * The largest group [context]'s display has room for.
     *
     * A member is never laid out shorter than it is wide, so on a phone, where the members are
     * stacked at the full width of the screen, every one of them is at least a square. Two of
     * those already have to overlap on a screen less than twice as tall as it is wide, and a
     * third would leave each member buried under the next, so phones are held to two. Tablets are
     * held to three, other than the ones in [FOUR_MEMBER_DEVICES].
     */
    fun maxMembers(context: Context): Int {
        val isTablet = context.resources.configuration.smallestScreenWidthDp >= MIN_TABLET_WIDTH
        return when {
            !isTablet -> MIN_MEMBERS
            isFourMemberDevice -> MAX_MEMBERS_ON_FOUR_MEMBER_DEVICE
            else -> MAX_MEMBERS_ON_LARGE_SCREEN
        }
    }

    private val isFourMemberDevice: Boolean
        get() = FOUR_MEMBER_DEVICES.any { prefix ->
            Build.DEVICE.startsWith(prefix) || Build.MODEL.startsWith(prefix)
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
