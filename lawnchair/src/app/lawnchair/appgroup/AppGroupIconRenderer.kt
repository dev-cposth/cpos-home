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
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import com.android.launcher3.LauncherAppState
import com.android.launcher3.Utilities
import com.android.launcher3.graphics.IconShape
import com.android.launcher3.icons.BitmapInfo
import com.android.launcher3.icons.LauncherIcons
import com.android.launcher3.icons.ShadowGenerator
import kotlin.math.max

/**
 * Draws the icon of an app group: one rounded pane per member on the main display, laid out and
 * sized the way the windows will be, each pane filled edge to edge with that member's own icon.
 * A member on the rear screen sits over the corner as a smaller pane of its own, cut out of the
 * ones beneath, the way a second screen is shown next to the first.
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

    /** Side of the rear screen's pane, as a fraction of the icon. */
    private const val REAR_PANE_SCALE = 0.46f

    /**
     * Gap cut around the rear screen's pane, as a multiple of the channel between the others. A
     * little wider, so that the pane reads as lying on top of them rather than as one more tile.
     */
    private const val REAR_GAP_SCALE = 1.6f

    /**
     * [locks] are the orientations the front members' apps are locked to, which narrow or shorten
     * their windows (see [AppGroupLayout.tile]); the panes follow, so the icon shows the group the
     * way it opens rather than the split as it was picked.
     */
    internal fun render(
        context: Context,
        frontIcons: List<Bitmap>,
        weights: List<Int>,
        locks: List<AppGroupLayout.Lock>,
        rearIcon: Bitmap?,
    ): BitmapInfo {
        val size = LauncherAppState.getIDP(context).iconBitmapSize
        val marginFraction = marginFraction(context)
        val margin = size * marginFraction

        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val area = RectF(margin, margin, size - margin, size - margin)
        val screen = screenArea(context)
        if (AppGroupLayout.isRow(screen)) {
            drawRow(canvas, area, screen, weights, locks, frontIcons, marginFraction)
        } else {
            drawPanes(
                canvas = canvas,
                area = area,
                row = false,
                // Members stacked on a portrait screen always share it evenly; see AppGroupLayout.
                weights = weights.map { 1 },
                memberIcons = frontIcons,
                memberMarginFraction = marginFraction,
            )
        }
        if (rearIcon != null) {
            drawRearPane(canvas, area, rearIcon, marginFraction)
        }

        return LauncherIcons.obtain(context).use { icons ->
            icons.shadowGenerator.recreateIcon(Bitmap.createBitmap(bitmap), canvas)
            icons.createIconBitmap(bitmap)
        }
    }

    /** The part of the display the windows are tiled in, from its origin. */
    private fun screenArea(context: Context): Rect {
        if (Utilities.ATLEAST_R) {
            val usable = AppGroupLayout.usableArea(context)
            return Rect(0, 0, usable.width(), usable.height())
        }
        val configuration = context.resources.configuration
        return Rect(0, 0, configuration.screenWidthDp, configuration.screenHeightDp)
    }

    /**
     * The members of a row, each pane where its window lands on [screen], scaled into [area], with
     * the channel taken out of the sides where two panes meet.
     */
    private fun drawRow(
        canvas: Canvas,
        area: RectF,
        screen: Rect,
        weights: List<Int>,
        locks: List<AppGroupLayout.Lock>,
        memberIcons: List<Bitmap>,
        memberMarginFraction: Float,
    ) {
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val channel = area.width() * CENTER_CHANNEL_SCALE
        val radius = area.width() * CORNER_RADIUS_SCALE
        val scaleX = area.width() / screen.width()
        val scaleY = area.height() / screen.height()
        AppGroupLayout.tile(screen, weights, locks).forEachIndexed { index, tile ->
            val pane = RectF(
                area.left + tile.left * scaleX + if (tile.left > screen.left) channel / 2 else 0f,
                area.top + tile.top * scaleY,
                area.left + tile.right * scaleX - if (tile.right < screen.right) channel / 2 else 0f,
                area.top + tile.bottom * scaleY,
            )
            drawPane(canvas, paint, pane, radius, memberIcons[index], memberMarginFraction)
        }
    }

    private fun drawPanes(
        canvas: Canvas,
        area: RectF,
        row: Boolean,
        weights: List<Int>,
        memberIcons: List<Bitmap>,
        memberMarginFraction: Float,
    ) {
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val channel = area.width() * CENTER_CHANNEL_SCALE
        val radius = area.width() * CORNER_RADIUS_SCALE
        val total = weights.sum().toFloat()
        val length = if (row) area.width() else area.height()
        val available = length - channel * (memberIcons.size - 1)
        var start = if (row) area.left else area.top

        memberIcons.forEachIndexed { index, icon ->
            val extent = available * weights[index] / total
            val pane = if (row) {
                RectF(start, area.top, start + extent, area.bottom)
            } else {
                RectF(area.left, start, area.right, start + extent)
            }
            start += extent + channel
            drawPane(canvas, paint, pane, radius, icon, memberMarginFraction)
        }
    }

    /** The rear screen's member over the bottom right corner, with a gap cut through to the panes. */
    private fun drawRearPane(canvas: Canvas, area: RectF, icon: Bitmap, memberMarginFraction: Float) {
        val side = area.width() * REAR_PANE_SCALE
        val radius = area.width() * CORNER_RADIUS_SCALE
        val gap = area.width() * CENTER_CHANNEL_SCALE * REAR_GAP_SCALE
        val pane = RectF(area.right - side, area.bottom - side, area.right, area.bottom)

        val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        val cutout = RectF(pane).apply { inset(-gap, -gap) }
        canvas.drawRoundRect(cutout, radius + gap, radius + gap, clear)

        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        drawPane(canvas, paint, pane, radius, icon, memberMarginFraction)
    }

    private fun drawPane(
        canvas: Canvas,
        paint: Paint,
        pane: RectF,
        radius: Float,
        icon: Bitmap,
        memberMarginFraction: Float,
    ) {
        // Drawn through a shader rather than clipped, so that the rounded corners come out anti
        // aliased instead of stepped.
        val shaderMatrix = Matrix()
        shaderMatrix.setRectToRect(
            fillSource(icon, pane, memberMarginFraction),
            pane,
            Matrix.ScaleToFit.FILL,
        )
        paint.shader = BitmapShader(icon, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            .apply { setLocalMatrix(shaderMatrix) }
        canvas.drawRoundRect(pane, radius, radius, paint)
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
