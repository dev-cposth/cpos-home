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
import com.android.launcher3.LauncherSettings
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.pm.UserCache
import com.android.launcher3.util.ComponentKey
import com.android.launcher3.util.window.WindowManagerProxy.MIN_TABLET_WIDTH

/**
 * What an app group opens: [front] side by side on the main display, each [weights] parts of its
 * width, and [rear] alone on the customer-facing screen on the back of the device, if there is one.
 *
 * A group with a single member in front opens that one full screen, which is only worth a group of
 * its own with something on the rear screen to go with it.
 */
data class AppGroupSpec(
    val front: List<ComponentKey>,
    val weights: List<Int> = List(front.size) { 1 },
    val rear: ComponentKey? = null,
) {

    init {
        require(weights.size == front.size) { "${weights.size} weights for ${front.size} members" }
    }

    val members: List<ComponentKey> get() = front + listOfNotNull(rear)

    /** Whether the front members share the main display as tiles rather than one of them filling it. */
    val isTiled: Boolean get() = front.size > 1

    val isValid: Boolean get() = front.isNotEmpty() && members.size >= AppGroup.MIN_MEMBERS
}

/**
 * An app group opens a few apps next to each other as tiled windows, and optionally one more on
 * the rear screen.
 *
 * The whole group is encoded in the intent of the workspace shortcut that launches it, so the icon
 * on the home screen is the only copy of the group: removing the icon removes the group. The intent
 * is persisted through [Intent.toUri], which only keeps primitive extras, hence the strings.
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

    /** The members on the main display, in order. The only extra of the groups made before 15.0.33. */
    private const val EXTRA_MEMBERS = "app_group_members"

    /**
     * How many parts of the width each member in [EXTRA_MEMBERS] takes, such as `1,2` for a third
     * and two thirds. Missing on the groups made before 15.0.33, which are split evenly.
     */
    private const val EXTRA_WEIGHTS = "app_group_weights"

    /** The member on the rear screen, encoded like one of [EXTRA_MEMBERS]. */
    private const val EXTRA_REAR = "app_group_rear"

    /** Neither separator can occur in a flattened component name or in a decimal serial number. */
    private const val MEMBER_SEPARATOR = ";"
    private const val USER_SEPARATOR = "|"
    private const val WEIGHT_SEPARATOR = ","

    /**
     * The largest number of members [context]'s main display has room for side by side. A member
     * on the rear screen comes on top of these.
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

    fun createIntent(context: Context, spec: AppGroupSpec): Intent {
        val userCache = UserCache.INSTANCE.get(context)
        fun encode(member: ComponentKey) = member.componentName.flattenToString() +
            USER_SEPARATOR +
            userCache.getSerialNumberForUser(member.user)

        return Intent(context, AppGroupLaunchActivity::class.java)
            .putExtra(EXTRA_MEMBERS, spec.front.joinToString(MEMBER_SEPARATOR, transform = ::encode))
            .putExtra(EXTRA_WEIGHTS, spec.weights.joinToString(WEIGHT_SEPARATOR))
            .apply { spec.rear?.let { putExtra(EXTRA_REAR, encode(it)) } }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun isAppGroupIntent(intent: Intent): Boolean = intent.hasExtra(EXTRA_MEMBERS)

    /** Whether [info] is the home screen icon of a group. */
    fun isAppGroup(info: ItemInfo?): Boolean {
        if (info?.itemType != LauncherSettings.Favorites.ITEM_TYPE_SHORTCUT) return false
        return info.intent?.let(::isAppGroupIntent) == true
    }

    /**
     * Returns the group carried by [intent], dropping any member that can no longer be resolved
     * along with its weight. Weights that are missing or do not match the members split the main
     * display evenly, which is what every group made before they existed does.
     */
    fun getSpec(context: Context, intent: Intent): AppGroupSpec {
        val userCache = UserCache.INSTANCE.get(context)
        fun decode(member: String): ComponentKey? {
            val separator = member.lastIndexOf(USER_SEPARATOR)
            if (separator < 0) return null
            val component = ComponentName.unflattenFromString(member.substring(0, separator))
                ?: return null
            val serial = member.substring(separator + 1).toLongOrNull() ?: return null
            val user = userCache.getUserForSerialNumber(serial) ?: return null
            return ComponentKey(component, user)
        }

        val encoded = intent.getStringExtra(EXTRA_MEMBERS)?.split(MEMBER_SEPARATOR).orEmpty()
        val weights = intent.getStringExtra(EXTRA_WEIGHTS)
            ?.split(WEIGHT_SEPARATOR)
            ?.map { it.toIntOrNull()?.takeIf { weight -> weight > 0 } }
            ?.takeIf { it.size == encoded.size && null !in it }
        val front = encoded.mapIndexedNotNull { index, member ->
            decode(member)?.let { it to (weights?.get(index) ?: 1) }
        }
        val rear = intent.getStringExtra(EXTRA_REAR)?.let(::decode)
        return AppGroupSpec(front.map { it.first }, front.map { it.second }, rear)
    }
}
