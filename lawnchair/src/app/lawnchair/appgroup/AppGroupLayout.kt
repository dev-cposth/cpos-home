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
import kotlin.math.max

/**
 * Where the members of a group are placed. Both the windows on screen and the panes inside the
 * group icon come from here, so the icon always shows the arrangement the group will open in.
 *
 * Members share a single row or column, split along whichever side of the area is longer. On a
 * landscape screen that gives every member a tall window, which is the shape the POS apps ask for:
 * several of them are locked to portrait and the system reshapes any window that is wider than it
 * is tall.
 */
internal object AppGroupLayout {

    /** How many columns and rows the members are laid out in. Cells are filled row by row. */
    fun grid(area: Rect, count: Int): Pair<Int, Int> {
        return if (area.width() >= area.height()) count to 1 else 1 to count
    }

    /**
     * The grid the members will open in on [context]'s display, so that a caller with nothing but
     * a context, such as the icon renderer, arranges itself the same way the windows will.
     *
     * The screen size in the configuration is already the display without its system bars, which
     * is the same area the windows are tiled in, and it follows the display around as it rotates.
     */
    fun grid(context: Context, count: Int): Pair<Int, Int> {
        val configuration = context.resources.configuration
        return grid(Rect(0, 0, configuration.screenWidthDp, configuration.screenHeightDp), count)
    }

    /** Cuts [area] into one rectangle per member, one for each cell of [grid]. */
    fun tile(area: Rect, count: Int): List<Rect> {
        val (columns, _) = grid(area, count)
        return if (columns == 1) stack(area, count) else row(area, count)
    }

    /** Members next to each other, each the full height of [area]. */
    private fun row(area: Rect, count: Int): List<Rect> {
        return (0 until count).map { index ->
            Rect(
                edge(area.left, area.width(), count, index),
                area.top,
                edge(area.left, area.width(), count, index + 1),
                area.bottom,
            )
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
     * still ends at its bottom, so the group covers the same space either way.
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
}
