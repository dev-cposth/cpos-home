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
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.android.launcher3.LauncherAppState
import com.android.launcher3.R
import com.android.launcher3.icons.BitmapInfo

/**
 * Draws the icon of an app group: one rounded pane per member, laid out the way the windows will
 * be, with the app icon centred in each. The proportions follow the app pair icon of Launcher3 so
 * that a group does not look out of place next to the rest of the home screen.
 */
object AppGroupIconRenderer {

    private const val OUTER_PADDING_SCALE = 1 / 30f
    private const val CENTER_CHANNEL_SCALE = 1 / 30f
    private const val CORNER_RADIUS_SCALE = 1 / 12f
    private const val MEMBER_ICON_SCALE = 0.82f

    fun render(context: Context, memberIcons: List<Bitmap>): BitmapInfo {
        val size = LauncherAppState.getIDP(context).iconBitmapSize
        val backgroundColor = getPaneColor(context)

        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = backgroundColor }
        val iconPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

        val padding = size * OUTER_PADDING_SCALE
        val channel = size * CENTER_CHANNEL_SCALE
        val radius = size * CORNER_RADIUS_SCALE
        val paneArea = size - padding * 2
        val paneHeight = paneArea
        val paneWidth = (paneArea - channel * (memberIcons.size - 1)) / memberIcons.size
        val iconSize = minOf(paneWidth, paneHeight) * MEMBER_ICON_SCALE

        memberIcons.forEachIndexed { index, icon ->
            val left = padding + index * (paneWidth + channel)
            val pane = RectF(left, padding, left + paneWidth, padding + paneHeight)
            canvas.drawRoundRect(pane, radius, radius, paint)
            canvas.drawBitmap(
                icon,
                Rect(0, 0, icon.width, icon.height),
                RectF(
                    pane.centerX() - iconSize / 2,
                    pane.centerY() - iconSize / 2,
                    pane.centerX() + iconSize / 2,
                    pane.centerY() + iconSize / 2,
                ),
                iconPaint,
            )
        }

        return BitmapInfo.of(bitmap, backgroundColor)
    }

    private fun getPaneColor(context: Context): Int {
        val attributes = context.theme.obtainStyledAttributes(R.styleable.FolderIconPreview)
        try {
            return attributes.getColor(R.styleable.FolderIconPreview_folderPreviewColor, 0)
        } finally {
            attributes.recycle()
        }
    }
}
