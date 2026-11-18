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
import android.graphics.Rect
import android.os.Build
import android.view.WindowInsets
import android.view.WindowManager
import androidx.annotation.RequiresApi
import app.lawnchair.util.requireSystemService
import kotlin.math.max

/**
 * Where the members of a group are placed. The windows on screen, the panes inside the group icon
 * and the preview the group is put together in all come from here, so each of them shows the
 * arrangement the group will open in.
 *
 * Members share a single row or column, split along whichever side of the area is longer. On a
 * landscape screen that gives every member a tall window, which is the shape the POS apps ask for:
 * several of them are locked to portrait and the system reshapes any window that is wider than it
 * is tall. That is also why a group is never split into a grid, where the members sharing a
 * column would each come out wider than they are tall.
 */
internal object AppGroupLayout {

    /**
     * The narrowest a member may be laid out, the system's own smallest size for a resizable task
     * (`default_minimal_size_resizable_task`). A narrower window is widened back to it and ends up
     * over its neighbour, so a layout that needs one is not offered.
     */
    private const val MIN_TILE_WIDTH_DP = 220

    /**
     * Every split a group can be made in, as the parts of the width each member takes: halves,
     * thirds, quarters and the ways they combine. A single member fills the display, which only
     * a group with a member on the rear screen has use for.
     */
    private val PRESETS: List<List<Int>> = listOf(
        listOf(1),
        listOf(1, 1),
        listOf(1, 2),
        listOf(2, 1),
        listOf(1, 3),
        listOf(3, 1),
        listOf(1, 1, 1),
        listOf(2, 1, 1),
        listOf(1, 2, 1),
        listOf(1, 1, 2),
        listOf(1, 1, 1, 1),
    )

    /** Whether the members of a group on [area] are laid out next to each other. */
    fun isRow(area: Rect): Boolean = area.width() >= area.height()

    /**
     * Whether the members of a group on [context]'s display are laid out next to each other, so
     * that a caller with nothing but a context, such as the icon renderer, arranges itself the same
     * way the windows will.
     *
     * The screen size in the configuration is already the display without its system bars, which
     * is the same area the windows are tiled in, and it follows the display around as it rotates.
     */
    fun isRow(context: Context): Boolean {
        val configuration = context.resources.configuration
        return configuration.screenWidthDp >= configuration.screenHeightDp
    }

    /**
     * The splits [context]'s display can open a group in. [canTile] is whether it can show more
     * than one window at all, and [hasRear] whether the group can have a member on the rear screen,
     * without which a single member is no group.
     *
     * Members stacked above each other on a portrait screen are always split evenly, see [stack],
     * so only the even splits are offered there.
     */
    fun presets(context: Context, canTile: Boolean, hasRear: Boolean): List<List<Int>> {
        val configuration = context.resources.configuration
        val maxFront = if (canTile) AppGroup.maxMembers(context) else 1
        val row = isRow(context)
        return PRESETS.filter { weights ->
            when {
                weights.size == 1 -> hasRear
                weights.size > maxFront -> false
                !row -> weights.distinct().size == 1
                else -> configuration.screenWidthDp * weights.min() / weights.sum() >= MIN_TILE_WIDTH_DP
            }
        }
    }

    /** Cuts [area] into one rectangle per member, each [weights] parts of it. */
    fun tile(area: Rect, weights: List<Int>): List<Rect> {
        return if (isRow(area)) row(area, weights) else stack(area, weights.size)
    }

    /** Members next to each other, each the full height of [area] and its own share of the width. */
    private fun row(area: Rect, weights: List<Int>): List<Rect> {
        val total = weights.sum()
        val edges = weights.runningFold(0) { sum, weight -> sum + weight }.map { parts ->
            // The last one lands exactly on the far edge, whatever the rounding.
            if (parts == total) area.right else area.left + area.width() * parts / total
        }
        return weights.indices.map { index ->
            Rect(edges[index], area.top, edges[index + 1], area.bottom)
        }
    }

    /**
     * Members above each other, each the full width of [area] and never shorter than it is wide.
     *
     * A window that comes out wider than it is tall is transposed and re-centred on the way in when
     * the activity asks for portrait, which Wongnai Merchant and Shopee Partner both do, and it
     * then straddles the middle of the screen instead of filling its half. Measured at 720px wide:
     * a 711px tall window came back rotated, 720px was taken as given, so square is the shortest a
     * member may be.
     *
     * A screen less than twice as tall as it is wide has no room for that, so the members overlap
     * by however much they are short. The first still starts at the top of [area] and the last
     * still ends at its bottom, so the group covers the same space either way. With that little
     * room an uneven split would only bury the smaller members further, so stacked members always
     * share the height evenly.
     */
    private fun stack(area: Rect, count: Int): List<Rect> {
        val height = max(area.height() / count, area.width()).coerceAtMost(area.height())
        if (height * count <= area.height()) {
            return (0 until count).map { index ->
                Rect(
                    area.left,
                    edge(area.top, area.height(), count, index),
                    area.right,
                    edge(area.top, area.height(), count, index + 1),
                )
            }
        }
        val slack = area.height() - height
        return (0 until count).map { index ->
            val top = area.top + slack * index / (count - 1)
            Rect(area.left, top, area.right, top + height)
        }
    }

    /** Division line [index] of [divisions], with the last one landing exactly on the far edge. */
    private fun edge(start: Int, length: Int, divisions: Int, index: Int): Int {
        return start + if (index == divisions) length else index * (length / divisions)
    }

    /** The part of the display that is not covered by the status bar, navigation bar or cutout. */
    @RequiresApi(Build.VERSION_CODES.R)
    fun usableArea(context: Context): Rect {
        val windowManager: WindowManager = context.requireSystemService()
        val metrics = windowManager.maximumWindowMetrics
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        return Rect(metrics.bounds).apply {
            set(left + insets.left, top + insets.top, right - insets.right, bottom - insets.bottom)
        }
    }
}
