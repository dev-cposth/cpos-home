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

import android.content.pm.LauncherApps
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewTreeObserver
import android.widget.ImageView
import app.lawnchair.util.requireSystemService
import com.android.app.animation.Interpolators
import com.android.launcher3.Launcher
import com.android.launcher3.util.ComponentKey
import com.android.launcher3.views.BaseDragLayer
import kotlin.math.max
import kotlin.math.min

/**
 * Fills the tiles of an app group with a card each, the moment the group is tapped.
 *
 * The cards are drawn in the launcher's own window, which sits directly below the freeform windows
 * the group opens, so each card stays put until the window it stands in for lands on top of it and
 * hides it. That turns several seconds of waiting on cold starts into a layout that is on screen at
 * once and fills in app by app.
 *
 * Only worth doing from the launcher itself: started from anywhere else there is no window of ours
 * underneath to draw in.
 */
internal object AppGroupPlaceholders {

    /** How long a card takes to travel from the group icon to its tile. */
    private const val OPEN_DURATION_MS = 200L

    /** Delay between one card leaving the icon and the next, which is what fans the stack out. */
    private const val OPEN_STAGGER_MS = 35L

    /**
     * How long a card outlives the launch it stands in for, for as long as the group stays in
     * front. A card is hidden by the window that replaces it rather than by being removed, so this
     * only has to outlast a cold start; leaving the group takes the cards down on the spot.
     */
    private const val LIFETIME_MS = 6000L

    /** Largest an icon may be drawn, as a fraction of the shorter side of its tile. */
    private const val MAX_ICON_SCALE = 1 / 3f

    /**
     * Density the icons are asked for. A card is far larger than a home screen icon, so the icon
     * for the panel this device actually has would have to be blown up to fill it. Asking for the
     * densest one instead hands back artwork that is already big enough.
     */
    private const val ICON_DENSITY = DisplayMetrics.DENSITY_XXXHIGH

    fun show(
        launcher: Launcher,
        source: View?,
        members: List<ComponentKey>,
        tiles: List<Rect>,
        spacingMs: Long,
    ) {
        val dragLayer = launcher.dragLayer
        val origin = originOf(launcher, source, tiles)
        val cards = members.mapIndexed { index, member ->
            val tile = tiles[index]
            val card = createCard(launcher, member, tile)
            dragLayer.addView(card, layoutParamsFor(tile))
            animateOpen(card, tile, origin, index)
            // Removed per card, so that a card whose app opened early does not outstay the group.
            card.postDelayed({ dragLayer.removeView(card) }, index * spacingMs + LIFETIME_MS)
            card
        }
        removeOnReturnToLauncher(dragLayer, cards)
    }

    /**
     * Takes the remaining cards down the moment the launcher is back in front.
     *
     * A card only passes for the window it stands in for while that window is what the user is
     * looking at. Leaving a group early, before the windows are up, puts the home screen back on
     * top of them, and a card left behind would sit there as a blank square over the wallpaper
     * until its own time ran out.
     *
     * Window focus is the signal rather than the launcher's lifecycle, because freeform windows
     * leave the launcher visible behind them and it is not always stopped while a group is in use.
     */
    private fun removeOnReturnToLauncher(dragLayer: BaseDragLayer<*>, cards: List<View>) {
        var leftLauncher = false
        dragLayer.viewTreeObserver.addOnWindowFocusChangeListener(
            object : ViewTreeObserver.OnWindowFocusChangeListener {
                override fun onWindowFocusChanged(hasFocus: Boolean) {
                    if (!hasFocus) {
                        leftLauncher = true
                        return
                    }
                    if (!leftLauncher) return
                    cards.forEach { dragLayer.removeView(it) }
                    dragLayer.viewTreeObserver.removeOnWindowFocusChangeListener(this)
                }
            },
        )
    }

    /** Where the cards start out: the icon that was tapped, or the middle of the group if it is gone. */
    private fun originOf(launcher: Launcher, source: View?, tiles: List<Rect>): Rect {
        val origin = Rect()
        if (source != null) {
            launcher.dragLayer.getDescendantRectRelativeToSelf(source, origin)
        } else {
            tiles.forEach { origin.union(it) }
            origin.set(origin.centerX(), origin.centerY(), origin.centerX(), origin.centerY())
        }
        return origin
    }

    private fun createCard(launcher: Launcher, member: ComponentKey, tile: Rect): View {
        val icon = iconOf(launcher, member)
        val iconSize = iconSizeFor(launcher, icon, tile)
        return ImageView(launcher).apply {
            // Plain white, square and flat, because the card is standing in for an app window and
            // that is what an app window looks like before its app has drawn anything.
            setBackgroundColor(Color.WHITE)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageDrawable(icon)
            setPadding(
                (tile.width() - iconSize) / 2,
                (tile.height() - iconSize) / 2,
                (tile.width() - iconSize) / 2,
                (tile.height() - iconSize) / 2,
            )
            // Scenery: it must not take touches away from the home screen behind it, and there is
            // nothing here for a screen reader that the app itself will not announce.
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    /**
     * The member's own icon, taken from the app rather than from the icon cache: a cached icon
     * carries the shadow the launcher bakes into every home screen icon, which has no business on
     * a card that is standing in for a window.
     */
    private fun iconOf(launcher: Launcher, member: ComponentKey): Drawable? {
        val launcherApps: LauncherApps = launcher.requireSystemService()
        return launcherApps.getActivityList(member.componentName.packageName, member.user)
            .firstOrNull { it.componentName == member.componentName }
            ?.getIcon(ICON_DENSITY)
    }

    /** Never larger than the icon really is, so that a card shows it crisp instead of enlarged. */
    private fun iconSizeFor(launcher: Launcher, icon: Drawable?, tile: Rect): Int {
        val natural = icon?.intrinsicWidth?.takeIf { it > 0 } ?: launcher.deviceProfile.iconSizePx
        return min((min(tile.width(), tile.height()) * MAX_ICON_SCALE).toInt(), natural)
    }

    private fun layoutParamsFor(tile: Rect): BaseDragLayer.LayoutParams {
        return BaseDragLayer.LayoutParams(tile.width(), tile.height()).apply {
            customPosition = true
            x = tile.left
            y = tile.top
        }
    }

    /**
     * Sends the card from [origin] to its tile. The card is laid out at the tile and moved back to
     * the icon to start with, so the animation is a transform and never a second layout pass.
     */
    private fun animateOpen(card: View, tile: Rect, origin: Rect, index: Int) {
        val scale = max(
            origin.width().toFloat() / tile.width(),
            origin.height().toFloat() / tile.height(),
        )
        card.alpha = 0f
        card.scaleX = scale
        card.scaleY = scale
        card.translationX = origin.exactCenterX() - tile.exactCenterX()
        card.translationY = origin.exactCenterY() - tile.exactCenterY()
        card.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationX(0f)
            .translationY(0f)
            .setStartDelay(index * OPEN_STAGGER_MS)
            .setDuration(OPEN_DURATION_MS)
            .setInterpolator(Interpolators.EMPHASIZED_DECELERATE)
            .start()
    }
}
