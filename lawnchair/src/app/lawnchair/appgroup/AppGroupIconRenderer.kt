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
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import com.android.launcher3.LauncherAppState
import com.android.launcher3.graphics.IconShape
import com.android.launcher3.icons.BitmapInfo
import com.android.launcher3.icons.LauncherIcons
import com.android.launcher3.icons.ShadowGenerator
import kotlin.math.max

/**
 * Draws the icon of an app group: one rounded pane per member, laid out the way the windows will
 * be, each pane filled edge to edge with that member's own icon.
 *
 * The panes are given the same margin and shadow that the icon factory gives every other icon, so
 * a group sits at the same size as its neighbours on the home screen. Their corners are ours
 * rather than the icon mask of the launcher, which keeps the shape of a group readable as a group.
 */
object AppGroupIconRenderer {

    /** Gap between the panes, as a fraction of the icon. */
    private const val CENTER_CHANNEL_SCALE = 1 / 30f

    /** Corner radius of a pane, as a fraction of the icon. */
    private const val CORNER_RADIUS_SCALE = 1 / 12f

    fun render(context: Context, memberIcons: List<Bitmap>): BitmapInfo {
        val size = LauncherAppState.getIDP(context).iconBitmapSize
        val marginFraction = marginFraction(context)
        val margin = size * marginFraction

        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawPanes(
            canvas = canvas,
            area = RectF(margin, margin, size - margin, size - margin),
            memberIcons = memberIcons,
            memberMarginFraction = marginFraction,
        )

        return LauncherIcons.obtain(context).use { icons ->
            icons.shadowGenerator.recreateIcon(Bitmap.createBitmap(bitmap), canvas)
            icons.createIconBitmap(bitmap)
        }
    }

    private fun drawPanes(
        canvas: Canvas,
        area: RectF,
        memberIcons: List<Bitmap>,
        memberMarginFraction: Float,
    ) {
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val shaderMatrix = Matrix()
        val channel = area.width() * CENTER_CHANNEL_SCALE
        val radius = area.width() * CORNER_RADIUS_SCALE
        val (columns, rows) = AppGroupLayout.grid(
            Rect(0, 0, area.width().toInt(), area.height().toInt()),
            memberIcons.size,
        )
        val paneWidth = (area.width() - channel * (columns - 1)) / columns
        val paneHeight = (area.height() - channel * (rows - 1)) / rows

        memberIcons.forEachIndexed { index, icon ->
            val left = area.left + (index % columns) * (paneWidth + channel)
            val top = area.top + (index / columns) * (paneHeight + channel)
            val pane = RectF(left, top, left + paneWidth, top + paneHeight)

            // Drawn through a shader rather than clipped, so that the rounded corners come out
            // anti aliased instead of stepped.
            shaderMatrix.setRectToRect(
                fillSource(icon, pane, memberMarginFraction),
                pane,
                Matrix.ScaleToFit.FILL,
            )
            paint.shader = BitmapShader(icon, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                .apply { setLocalMatrix(shaderMatrix) }
            canvas.drawRoundRect(pane, radius, radius, paint)
        }
    }

    /**
     * The part of [icon] to draw so that it fills [pane] without being stretched: the artwork
     * inside the margin of the icon, cropped on whichever axis is longer than the pane. Member
     * icons are square while the panes are usually tall, so filling a pane crops the sides of that
     * icon, which is what keeps it as large as the split allows.
     */
    private fun fillSource(icon: Bitmap, pane: RectF, marginFraction: Float): RectF {
        val margin = icon.width * marginFraction
        val source = RectF(margin, margin, icon.width - margin, icon.height - margin)
        val paneRatio = pane.width() / pane.height()
        if (source.width() / source.height() > paneRatio) {
            source.inset((source.width() - source.height() * paneRatio) / 2, 0f)
        } else {
            source.inset(0f, (source.height() - source.width() / paneRatio) / 2)
        }
        return source
    }

    /**
     * How much of each side of an icon bitmap the icon factory leaves empty around the artwork,
     * as a fraction. Keeping the same margin is what makes a group the size of its neighbours, and
     * cropping it away from a member icon is what lets that member fill its pane.
     */
    private fun marginFraction(context: Context): Float {
        val scale = IconShape.INSTANCE.get(context).normalizationScale
        return max(ShadowGenerator.BLUR_FACTOR, (1 - scale) / 2)
    }
}
